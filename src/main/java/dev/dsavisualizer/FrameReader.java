package dev.dsavisualizer;

import com.intellij.debugger.engine.evaluation.EvaluateException;
import com.intellij.debugger.jdi.LocalVariableProxyImpl;
import com.intellij.debugger.jdi.StackFrameProxyImpl;
import com.sun.jdi.*;

import java.util.ArrayList;
import java.util.List;

/** Reads locals (and fields of {@code this}) from a paused JVM frame. Must run on the debugger manager thread. */
final class FrameReader {
    static final int MAX_CELLS = 40;

    private FrameReader() {}

    static FrameSnapshot read(StackFrameProxyImpl proxy) throws EvaluateException {
        FrameSnapshot snap = new FrameSnapshot();
        for (LocalVariableProxyImpl var : proxy.visibleVariables()) {
            accept(snap, var.name(), proxy.getValue(var), true);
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
        java.util.Map<LocalVariable, Value> values = frame.getValues(vars);
        for (LocalVariable v : vars) accept(snap, v.name(), values.get(v), true);
        Method method = frame.location().method();
        snap.methodKey = method.name() + method.signature() + "#" + depth;
        addFields(snap, frame.thisObject());
        return snap;
    }

    private static void addFields(FrameSnapshot snap, ObjectReference self) {
        if (self != null) {
            for (Field f : self.referenceType().allFields()) {
                if (f.isStatic() || f.isSynthetic()) continue;
                try {
                    accept(snap, f.name(), self.getValue(f), false);
                } catch (RuntimeException ignored) {
                    // unreadable field, skip it
                }
            }
        }
    }

    private static void accept(FrameSnapshot snap, String name, Value value, boolean local) {
        if (!local && (snap.ints.containsKey(name) || snap.arrays.containsKey(name))) return; // locals shadow fields
        if (value instanceof IntegerValue v) snap.ints.put(name, v.value());
        else if (value instanceof ShortValue v) snap.ints.put(name, (int) v.value());
        else if (value instanceof ByteValue v) snap.ints.put(name, (int) v.value());
        else if (value instanceof LongValue v && v.value() >= Integer.MIN_VALUE && v.value() <= Integer.MAX_VALUE)
            snap.ints.put(name, (int) v.value());
        else if (value instanceof ArrayReference arr) {
            int len = arr.length();
            List<String> cells = new ArrayList<>();
            if (len > 0) {
                for (Value element : arr.getValues(0, Math.min(len, MAX_CELLS))) cells.add(format(element));
            }
            snap.arrays.put(name, new FrameSnapshot.ArrayData(name, cells, len, false));
        } else if (value instanceof ObjectReference obj && listElements(obj) instanceof ArrayReference elements) {
            // ArrayList / Arrays.asList / Kotlin listOf, read through their fields (no method calls in the target VM)
            int len = listSize(obj, elements);
            List<String> cells = new ArrayList<>();
            if (len > 0) {
                for (Value element : elements.getValues(0, Math.min(len, MAX_CELLS))) cells.add(format(element));
            }
            snap.arrays.put(name, new FrameSnapshot.ArrayData(name, cells, len, false));
        } else if (unbox(value) instanceof IntegerValue v) {
            snap.ints.put(name, v.value()); // Integer, e.g. Kotlin Int? or a generic T
        } else if (value instanceof StringReference str) {
            String s = str.value();
            List<String> cells = new ArrayList<>();
            for (int i = 0; i < Math.min(s.length(), MAX_CELLS); i++) cells.add(String.valueOf(s.charAt(i)));
            snap.arrays.put(name, new FrameSnapshot.ArrayData(name, cells, s.length(), true));
        }
    }

    private static final java.util.Set<String> LISTS = java.util.Set.of(
            "java.util.ArrayList", "java.util.Arrays$ArrayList", "java.util.Vector", "java.util.Stack");

    /** The backing array of a known List implementation, or null. */
    private static Value listElements(ObjectReference obj) {
        String type = obj.referenceType().name();
        if (!LISTS.contains(type)) return null;
        Field f = obj.referenceType().fieldByName(type.equals("java.util.Arrays$ArrayList") ? "a" : "elementData");
        return f != null ? obj.getValue(f) : null;
    }

    private static int listSize(ObjectReference obj, ArrayReference elements) {
        String type = obj.referenceType().name();
        Field f = obj.referenceType().fieldByName(type.equals("java.util.ArrayList") ? "size" : "elementCount");
        if (f != null && obj.getValue(f) instanceof IntegerValue size) return size.value();
        return elements.length();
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

    private static String format(Value v) {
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
        if (v instanceof StringReference x) return "\"" + x.value() + "\"";
        if (v instanceof ArrayReference x) return "[" + x.length() + "]";
        String type = v.type().name();
        return type.substring(type.lastIndexOf('.') + 1);
    }

    private static String trimFloat(double d) {
        return d == Math.rint(d) && Math.abs(d) < 1e9 ? String.valueOf((long) d) : String.format("%.2f", d);
    }
}
