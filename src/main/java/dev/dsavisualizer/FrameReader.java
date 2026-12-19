package dev.dsavisualizer;

import com.intellij.debugger.engine.evaluation.EvaluateException;
import com.intellij.debugger.jdi.LocalVariableProxyImpl;
import com.intellij.debugger.jdi.StackFrameProxyImpl;
import com.sun.jdi.*;

import java.util.*;

/**
 * Reads locals (and fields of {@code this}) from a paused JVM frame. Must run on the debugger manager thread.
 * Only reads fields: it never invokes methods in the target VM, so it is safe while recording without suspending.
 */
final class FrameReader {
    static final int MAX_CELLS = 40;
    static final int MAX_GRID = 20;
    static final int MAX_NODES = 200;
    static final int MAX_ENTRIES = 40;

    private FrameReader() {}

    static FrameSnapshot read(StackFrameProxyImpl proxy) throws EvaluateException {
        FrameSnapshot snap = new FrameSnapshot();
        for (LocalVariableProxyImpl var : proxy.visibleVariables()) {
            accept(snap, var.name(), var.typeName(), proxy.getValue(var), true);
        }
        Method method = proxy.location().method();
        snap.methodKey = method.name() + method.signature() + "#" + proxy.threadProxy().frameCount();
        addFields(snap, proxy.thisObject());
        return snap;
    }

    /** Reads a raw JDI frame (thread must be suspended). */
    static FrameSnapshot read(StackFrame frame, int depth) throws AbsentInformationException {
        FrameSnapshot snap = new FrameSnapshot();
        List<LocalVariable> vars = frame.visibleVariables();
        Map<LocalVariable, Value> values = frame.getValues(vars);
        for (LocalVariable v : vars) accept(snap, v.name(), v.typeName(), values.get(v), true);
        Method method = frame.location().method();
        snap.methodKey = method.name() + method.signature() + "#" + depth;
        addFields(snap, frame.thisObject());
        return snap;
    }

    /** Method names of the frames whose class is one of {@code classNames} (or nested in one), innermost first. */
    static List<String> callStack(ThreadReference thread, Collection<String> classNames) {
        List<String> stack = new ArrayList<>();
        try {
            for (StackFrame f : thread.frames()) {
                String type = f.location().declaringType().name();
                for (String c : classNames) {
                    if (type.equals(c) || type.startsWith(c + "$")) {
                        stack.add(f.location().method().name());
                        break;
                    }
                }
                if (stack.size() >= 30) break;
            }
        } catch (IncompatibleThreadStateException | RuntimeException ignored) {
            // thread resumed meanwhile; no stack for this step
        }
        return stack;
    }

    private static void addFields(FrameSnapshot snap, ObjectReference self) {
        if (self == null) return;
        for (Field f : self.referenceType().allFields()) {
            if (f.isStatic() || f.isSynthetic()) continue;
            try {
                accept(snap, f.name(), f.typeName(), self.getValue(f), false);
            } catch (RuntimeException ignored) {
                // unreadable field, skip it
            }
        }
    }

    private static void accept(FrameSnapshot snap, String name, String declaredType, Value value, boolean local) {
        if (!local && snap.has(name)) return; // locals shadow fields
        Value plain = unbox(value);
        if (value == null) {
            snap.scalars.put(name, "null");
            if (looksLikeNodeType(declaredType)) snap.refs.put(name, FrameSnapshot.NULL);
            return;
        }
        if (plain instanceof PrimitiveValue) {
            snap.scalars.put(name, format(plain));
            Integer asInt = asInt(plain);
            if (asInt != null && !(plain instanceof CharValue) && !(plain instanceof BooleanValue)) snap.ints.put(name, asInt);
            return;
        }
        if (value instanceof StringReference str) {
            String s = str.value();
            List<String> cells = new ArrayList<>();
            for (int i = 0; i < Math.min(s.length(), MAX_CELLS); i++) cells.add(String.valueOf(s.charAt(i)));
            snap.arrays.put(name, new FrameSnapshot.ArrayData(name, cells, s.length(), true));
            snap.scalars.put(name, "\"" + abbreviate(s, 40) + "\"");
            return;
        }
        if (value instanceof ArrayReference arr) {
            if (arr.referenceType().name().endsWith("[][]")) readGrid(snap, name, arr);
            else snap.arrays.put(name, new FrameSnapshot.ArrayData(name, cells(arr, 0, arr.length()), arr.length(), false));
            snap.scalars.put(name, shortType(arr.referenceType().name()).replace("[]", "") + "[" + arr.length() + "]");
            return;
        }
        if (!(value instanceof ObjectReference obj)) return;
        String type = obj.referenceType().name();
        snap.scalars.put(name, shortType(type));
        if (readCollection(snap, name, declaredType, obj, type)) return;
        if (isUserType(type) && isNodeType(obj.referenceType())) {
            snap.refs.put(name, readGraph(snap, obj));
        }
    }

    // ---------------------------------------------------------------- collections (read through their fields)

    private static boolean readCollection(FrameSnapshot snap, String name, String declaredType, ObjectReference obj, String type) {
        switch (type) {
            case "java.util.ArrayList", "java.util.Vector", "java.util.Stack", "java.util.Arrays$ArrayList",
                 "java.util.ImmutableCollections$ListN", "java.util.ImmutableCollections$List12" -> {
                List<String> values = listValues(obj, type);
                if (values == null) return false;
                putSequence(snap, name, values, kind(declaredType, type.equals("java.util.Stack") ? "stack" : "list"));
                return true;
            }
            case "java.util.LinkedList" -> {
                List<String> values = new ArrayList<>();
                ObjectReference node = asObject(field(obj, "first"));
                int guard = 0;
                while (node != null && guard++ < 10_000) {
                    if (values.size() < MAX_CELLS) values.add(format(field(node, "item")));
                    node = asObject(field(node, "next"));
                }
                Integer size = asInt(field(obj, "size"));
                putSequence(snap, name, values, size != null ? size : values.size(), kind(declaredType, "list"));
                return true;
            }
            case "java.util.ArrayDeque" -> {
                ArrayReference elements = asArray(field(obj, "elements"));
                Integer head = asInt(field(obj, "head")), tail = asInt(field(obj, "tail"));
                if (elements == null || head == null || tail == null) return false;
                int cap = elements.length();
                int size = cap == 0 ? 0 : ((tail - head) % cap + cap) % cap;
                List<String> values = new ArrayList<>();
                for (int i = 0; i < Math.min(size, MAX_CELLS); i++) values.add(format(elements.getValue((head + i) % cap)));
                putSequence(snap, name, values, size, kind(declaredType, "deque"));
                return true;
            }
            case "java.util.PriorityQueue", "java.util.concurrent.PriorityBlockingQueue" -> {
                ArrayReference queue = asArray(field(obj, "queue"));
                Integer size = asInt(field(obj, "size"));
                if (queue == null || size == null) return false;
                putSequence(snap, name, cells(queue, 0, size), size, "heap");
                return true;
            }
            case "java.util.HashMap", "java.util.LinkedHashMap" -> {
                snap.maps.put(name, readHashMap(name, obj, type, false));
                return true;
            }
            case "java.util.HashSet", "java.util.LinkedHashSet" -> {
                ObjectReference map = asObject(field(obj, "map"));
                if (map == null) return false;
                snap.maps.put(name, readHashMap(name, map, map.referenceType().name(), true));
                return true;
            }
            case "java.util.TreeMap" -> {
                snap.maps.put(name, readTreeMap(name, obj, false));
                return true;
            }
            case "java.util.TreeSet" -> {
                ObjectReference map = asObject(field(obj, "m"));
                if (map == null || !map.referenceType().name().equals("java.util.TreeMap")) return false;
                snap.maps.put(name, readTreeMap(name, map, true));
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    /** The declared type decides how a sequence is shown (a LinkedList held in a Queue variable is a queue). */
    private static String kind(String declaredType, String fallback) {
        String d = declaredType == null ? "" : declaredType;
        if (d.endsWith("Stack")) return "stack";
        if (d.equals("java.util.Queue") || d.endsWith("BlockingQueue")) return "queue";
        if (d.endsWith("Deque")) return "deque";
        return fallback;
    }

    private static void putSequence(FrameSnapshot snap, String name, List<String> values, String kind) {
        putSequence(snap, name, values, values.size(), kind);
    }

    private static void putSequence(FrameSnapshot snap, String name, List<String> values, int length, String kind) {
        List<String> shown = values.size() > MAX_CELLS ? values.subList(0, MAX_CELLS) : values;
        snap.arrays.put(name, new FrameSnapshot.ArrayData(name, new ArrayList<>(shown), length, false));
        snap.arrayKinds.put(name, kind);
        snap.scalars.put(name, snap.scalars.getOrDefault(name, kind) + " (size " + length + ")");
    }

    private static List<String> listValues(ObjectReference obj, String type) {
        ArrayReference elements;
        int size;
        switch (type) {
            case "java.util.Arrays$ArrayList" -> {
                elements = asArray(field(obj, "a"));
                size = elements == null ? 0 : elements.length();
            }
            case "java.util.ImmutableCollections$ListN" -> {
                elements = asArray(field(obj, "elements"));
                Integer s = asInt(field(obj, "size"));
                size = s != null ? s : elements == null ? 0 : elements.length();
            }
            case "java.util.ImmutableCollections$List12" -> {
                List<String> out = new ArrayList<>();
                out.add(format(field(obj, "e0")));
                Value e1 = field(obj, "e1");
                if (e1 instanceof ObjectReference o && !o.referenceType().name().equals("java.lang.Object")) out.add(format(e1));
                return out;
            }
            default -> {
                elements = asArray(field(obj, "elementData"));
                Integer s = asInt(field(obj, type.equals("java.util.ArrayList") ? "size" : "elementCount"));
                size = s != null ? s : elements == null ? 0 : elements.length();
            }
        }
        if (elements == null) return null;
        return cells(elements, 0, Math.min(size, elements.length()));
    }

    private static FrameSnapshot.MapData readHashMap(String name, ObjectReference map, String type, boolean set) {
        List<FrameSnapshot.MapData.Entry> entries = new ArrayList<>();
        Integer size = asInt(field(map, "size"));
        if (type.equals("java.util.LinkedHashMap")) {
            ObjectReference e = asObject(field(map, "head"));
            while (e != null && entries.size() < MAX_ENTRIES) {
                entries.add(entry(e, "key", "value", set));
                e = asObject(field(e, "after"));
            }
        } else {
            ArrayReference table = asArray(field(map, "table"));
            if (table != null) {
                outer:
                for (Value bucket : table.getValues()) {
                    ObjectReference e = asObject(bucket);
                    while (e != null) {
                        if (entries.size() >= MAX_ENTRIES) break outer;
                        entries.add(entry(e, "key", "value", set));
                        e = asObject(field(e, "next"));
                    }
                }
            }
        }
        String kind = set ? (type.equals("java.util.LinkedHashMap") ? "LinkedHashSet" : "HashSet")
                : shortType(type);
        return new FrameSnapshot.MapData(name, kind, entries, size != null ? size : entries.size());
    }

    private static FrameSnapshot.MapData readTreeMap(String name, ObjectReference map, boolean set) {
        List<FrameSnapshot.MapData.Entry> entries = new ArrayList<>();
        inOrder(asObject(field(map, "root")), entries, set, 0);
        Integer size = asInt(field(map, "size"));
        return new FrameSnapshot.MapData(name, set ? "TreeSet" : "TreeMap", entries, size != null ? size : entries.size());
    }

    private static void inOrder(ObjectReference e, List<FrameSnapshot.MapData.Entry> out, boolean set, int depth) {
        if (e == null || out.size() >= MAX_ENTRIES || depth > 64) return;
        inOrder(asObject(field(e, "left")), out, set, depth + 1);
        if (out.size() < MAX_ENTRIES) out.add(entry(e, "key", "value", set));
        inOrder(asObject(field(e, "right")), out, set, depth + 1);
    }

    private static FrameSnapshot.MapData.Entry entry(ObjectReference e, String key, String value, boolean set) {
        return new FrameSnapshot.MapData.Entry(format(field(e, key)), set ? null : format(field(e, value)));
    }

    // ---------------------------------------------------------------- 2D arrays

    private static void readGrid(FrameSnapshot snap, String name, ArrayReference arr) {
        int rows = arr.length();
        int cols = 0;
        List<List<String>> out = new ArrayList<>();
        for (int r = 0; r < rows; r++) {
            Value row = arr.getValue(r);
            if (row instanceof ArrayReference rowArr) {
                cols = Math.max(cols, rowArr.length());
                if (r < MAX_GRID) out.add(cells(rowArr, 0, Math.min(rowArr.length(), MAX_GRID)));
            } else if (r < MAX_GRID) {
                out.add(List.of());
            }
        }
        snap.grids.put(name, new FrameSnapshot.GridData(name, out, rows, cols));
    }

    // ---------------------------------------------------------------- linked nodes (lists, trees)

    private static final List<String> VALUE_FIELDS = List.of("val", "value", "data", "key", "item", "v", "x", "num", "label", "name");

    /** Reads every node reachable from {@code root} (up to {@link #MAX_NODES} in total) into {@code snap.nodes}. */
    private static long readGraph(FrameSnapshot snap, ObjectReference root) {
        ArrayDeque<ObjectReference> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty() && snap.nodes.size() < MAX_NODES) {
            ObjectReference obj = queue.poll();
            if (snap.nodes.containsKey(obj.uniqueID())) continue;
            ReferenceType type = obj.referenceType();
            Map<String, Long> links = new LinkedHashMap<>();
            for (Field f : type.allFields()) {
                if (f.isStatic() || f.isSynthetic()) continue;
                Value v;
                try {
                    v = obj.getValue(f);
                } catch (RuntimeException e) {
                    continue;
                }
                if (isSelfTyped(f, type)) {
                    ObjectReference target = asObject(v);
                    links.put(f.name(), target == null ? FrameSnapshot.NULL : target.uniqueID());
                    if (target != null && isUserType(target.referenceType().name())) queue.add(target);
                } else if (v instanceof ObjectReference list && isListType(list.referenceType().name())) {
                    List<ObjectReference> children = listObjects(list);
                    if (children == null || children.isEmpty() || !children.stream().allMatch(c -> c == null || c.referenceType().equals(type)))
                        continue;
                    for (int i = 0; i < children.size(); i++) {
                        ObjectReference c = children.get(i);
                        links.put(f.name() + "[" + i + "]", c == null ? FrameSnapshot.NULL : c.uniqueID());
                        if (c != null) queue.add(c);
                    }
                }
            }
            snap.nodes.put(obj.uniqueID(), new FrameSnapshot.Node(obj.uniqueID(), shortType(type.name()), nodeValue(obj, type), links));
        }
        return root.uniqueID();
    }

    private static String nodeValue(ObjectReference obj, ReferenceType type) {
        for (String name : VALUE_FIELDS) {
            Field f = type.fieldByName(name);
            if (f != null && !f.isStatic() && !isSelfTyped(f, type)) {
                Value v = obj.getValue(f);
                if (isSimple(v)) return format(v);
            }
        }
        for (Field f : type.allFields()) {
            if (f.isStatic() || f.isSynthetic() || isSelfTyped(f, type)) continue;
            Value v = obj.getValue(f);
            if (isSimple(v)) return format(v);
        }
        return "";
    }

    private static boolean isSimple(Value v) {
        Value p = unbox(v);
        return p instanceof PrimitiveValue || v instanceof StringReference;
    }

    /** A user class with a field of its own type (next/prev/left/right) or a list of children. */
    private static boolean isNodeType(ReferenceType type) {
        for (Field f : type.allFields()) {
            if (f.isStatic()) continue;
            if (isSelfTyped(f, type)) return true;
            String n = f.name().toLowerCase(Locale.ROOT);
            if (isListType(f.typeName()) && (n.contains("child") || n.contains("kid") || n.contains("neighbo") || n.contains("adj")))
                return true;
        }
        return false;
    }

    private static boolean isSelfTyped(Field f, ReferenceType type) {
        String t = f.typeName();
        return t.equals(type.name()) || (type instanceof ClassType ct && ct.superclass() != null && t.equals(ct.superclass().name())
                && isUserType(t));
    }

    /** Declared type of a null variable: a user class whose name suggests a node. */
    private static boolean looksLikeNodeType(String declaredType) {
        if (declaredType == null || !isUserType(declaredType)) return false;
        String s = shortType(declaredType).toLowerCase(Locale.ROOT);
        return s.contains("node") || s.contains("tree") || s.contains("list");
    }

    private static boolean isUserType(String type) {
        return !(type.startsWith("java.") || type.startsWith("javax.") || type.startsWith("kotlin.") || type.startsWith("jdk.")
                || type.startsWith("sun.") || type.startsWith("com.sun.") || type.contains("[") || !type.contains(".") && isPrimitiveName(type));
    }

    private static boolean isPrimitiveName(String t) {
        return Set.of("int", "long", "short", "byte", "char", "boolean", "double", "float").contains(t);
    }

    private static boolean isListType(String type) {
        return type.equals("java.util.List") || type.equals("java.util.ArrayList") || type.equals("java.util.LinkedList")
                || type.equals("java.util.Collection");
    }

    private static List<ObjectReference> listObjects(ObjectReference list) {
        String type = list.referenceType().name();
        List<ObjectReference> out = new ArrayList<>();
        if (type.equals("java.util.LinkedList")) {
            ObjectReference node = asObject(field(list, "first"));
            while (node != null && out.size() < MAX_NODES) {
                out.add(asObject(field(node, "item")));
                node = asObject(field(node, "next"));
            }
            return out;
        }
        ArrayReference elements = asArray(field(list, "elementData"));
        Integer size = asInt(field(list, "size"));
        if (elements == null || size == null) return null;
        for (int i = 0; i < Math.min(size, Math.min(elements.length(), MAX_NODES)); i++) out.add(asObject(elements.getValue(i)));
        return out;
    }

    // ---------------------------------------------------------------- helpers

    private static List<String> cells(ArrayReference arr, int from, int to) {
        List<String> cells = new ArrayList<>();
        int end = Math.min(to, Math.min(arr.length(), from + MAX_CELLS));
        if (end > from) for (Value element : arr.getValues(from, end - from)) cells.add(format(element));
        return cells;
    }

    private static Value field(ObjectReference obj, String name) {
        if (obj == null) return null;
        Field f = obj.referenceType().fieldByName(name);
        if (f == null) return null;
        try {
            return obj.getValue(f);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static ObjectReference asObject(Value v) {
        return v instanceof ObjectReference o ? o : null;
    }

    private static ArrayReference asArray(Value v) {
        return v instanceof ArrayReference a ? a : null;
    }

    private static Integer asInt(Value v) {
        v = unbox(v);
        if (v instanceof IntegerValue x) return x.value();
        if (v instanceof ShortValue x) return (int) x.value();
        if (v instanceof ByteValue x) return (int) x.value();
        if (v instanceof LongValue x && x.value() >= Integer.MIN_VALUE && x.value() <= Integer.MAX_VALUE) return (int) x.value();
        return null;
    }

    /** Integer/Long/Character/... -> their primitive value; anything else unchanged. */
    private static Value unbox(Value v) {
        if (!(v instanceof ObjectReference obj) || v instanceof StringReference || v instanceof ArrayReference) return v;
        String type = obj.referenceType().name();
        if (!type.startsWith("java.lang.")) return v;
        switch (type) {
            case "java.lang.Integer", "java.lang.Long", "java.lang.Short", "java.lang.Byte",
                 "java.lang.Character", "java.lang.Boolean", "java.lang.Double", "java.lang.Float" -> {
                Field f = obj.referenceType().fieldByName("value");
                return f != null ? obj.getValue(f) : v;
            }
            default -> {
                return v;
            }
        }
    }

    static String format(Value v) {
        if (v == null) return "null";
        v = unbox(v);
        if (v instanceof IntegerValue x) return String.valueOf(x.value());
        if (v instanceof LongValue x) return String.valueOf(x.value());
        if (v instanceof ShortValue x) return String.valueOf(x.value());
        if (v instanceof ByteValue x) return String.valueOf(x.value());
        if (v instanceof CharValue x) return String.valueOf(x.value());
        if (v instanceof BooleanValue x) return x.value() ? "T" : "F";
        if (v instanceof DoubleValue x) return trimFloat(x.value());
        if (v instanceof FloatValue x) return trimFloat(x.value());
        if (v instanceof StringReference x) return "\"" + abbreviate(x.value(), 12) + "\"";
        if (v instanceof ArrayReference x) return "[" + x.length() + "]";
        if (v instanceof ObjectReference o && isUserType(o.referenceType().name())) {
            Value inner = field(o, "val") != null ? field(o, "val") : field(o, "value");
            if (isSimple(inner)) return format(inner);
        }
        return shortType(v.type().name());
    }

    private static String shortType(String type) {
        String s = type.substring(type.lastIndexOf('.') + 1);
        return s.substring(s.lastIndexOf('$') + 1);
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static String trimFloat(double d) {
        return d == Math.rint(d) && Math.abs(d) < 1e9 ? String.valueOf((long) d) : String.format("%.2f", d);
    }
}
