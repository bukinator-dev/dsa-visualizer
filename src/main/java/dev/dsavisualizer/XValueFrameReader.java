package dev.dsavisualizer;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.xdebugger.frame.*;
import com.intellij.xdebugger.frame.presentation.XValuePresentation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a paused frame through the debugger's own Variables tree (XValue), so it works for any language whose
 * debugger plugs into the IntelliJ XDebugger: Python (pydevd), Go (Delve), Rust/C++ (LLDB/GDB), JavaScript, ...
 * <p>
 * Every XValue call is asynchronous; this class blocks a background thread on each answer, with a timeout.
 * Never call it on the EDT.
 */
final class XValueFrameReader {
    private static final Logger LOG = Logger.getInstance(XValueFrameReader.class);
    static final int MAX_CELLS = 40;
    private static final int MAX_VARIABLES = 60;

    private static final Pattern INT = Pattern.compile("[-+]?\\d+");
    /** LLDB/GDB sometimes print "(int) 5" or "5 [0x5]"; Go prints "5"; Rust may add a type suffix like "5i32". */
    private static final Pattern INT_LOOSE = Pattern.compile("(?:\\([^)]*\\)\\s*)?([-+]?\\d+)(?:[iu](?:8|16|32|64|128|size))?(?:\\s*\\[0x[0-9a-fA-F]+])?");
    private static final Pattern NOT_INT_TYPE = Pattern.compile("(?i).*(bool|float|double|f32|f64|decimal|complex|str|char|rune|byte\\b).*");
    private static final Pattern INDEX_NAME = Pattern.compile("\\[?(\\d+)]?");
    private static final Pattern SEQUENCE_TYPE = Pattern.compile(
            "(?i).*(list|tuple|array|slice|vec|deque|\\[]|\\[\\d+]|\\[[^]]*;\\s*\\d+\\s*]|ndarray|bytearray|bytes|span|IntArray|CharArray).*");
    private static final Pattern NOT_SEQUENCE_TYPE = Pattern.compile("(?i).*(dict|map|set|hash|tree|iterator|generator|range\\b).*");
    private static final Pattern LENGTH = Pattern.compile("(?i)(?:len|size|length|count)\\s*[:=]\\s*(\\d+)");
    private static final Pattern PY_LENGTH = Pattern.compile("\\{\\s*\\w+\\s*:\\s*(\\d+)\\s*}"); // "{list: 5}"
    private static final Pattern TYPE_WITH_LENGTH = Pattern.compile("^\\s*\\w+\\s*:\\s*(\\d+)\\s*$"); // type "list: 5"
    private static final Pattern ARRAY_TYPE_LENGTH = Pattern.compile("\\[(\\d+)]"); // Go "[5]int", Rust "[i32; 5]"
    private static final Pattern RUST_ARRAY_TYPE_LENGTH = Pattern.compile(";\\s*(\\d+)\\s*]");
    private static final Pattern STRING_TYPE = Pattern.compile("(str|string|String|&str|&'static str|alloc::string::String|java.lang.String)");
    private static final Set<String> SELF_NAMES = Set.of("self", "this", "&self", "&mut self", "*self");

    private final long timeoutMs;
    private final long deadline;

    private XValueFrameReader(long timeoutMs) {
        this.timeoutMs = timeoutMs;
        this.deadline = System.currentTimeMillis() + timeoutMs * 4;
    }

    /** Reads ints, arrays/lists/slices and strings from the frame (and from self/this one level down). */
    static FrameSnapshot read(XStackFrame frame, long timeoutMs) {
        XValueFrameReader reader = new XValueFrameReader(timeoutMs);
        FrameSnapshot snap = new FrameSnapshot();
        List<Child> locals = reader.children(frame, MAX_VARIABLES);
        List<Child> selves = new ArrayList<>();
        for (Child c : locals) {
            if (reader.expired()) break;
            Presentation p = reader.presentation(c.value());
            if (p == null) continue;
            if (SELF_NAMES.contains(c.name()) && p.hasChildren) {
                selves.add(c);
                continue;
            }
            reader.accept(snap, c, p, true);
        }
        for (Child self : selves) { // fields of self/this, e.g. Python "self.nums"
            for (Child field : reader.children(self.value(), MAX_VARIABLES)) {
                if (reader.expired()) break;
                Presentation p = reader.presentation(field.value());
                if (p != null) reader.accept(snap, field, p, false);
            }
        }
        return snap;
    }

    private boolean expired() {
        return System.currentTimeMillis() > deadline;
    }

    private void accept(FrameSnapshot snap, Child c, Presentation p, boolean local) {
        String name = c.name();
        if (name.isEmpty() || !Character.isJavaIdentifierStart(name.charAt(0))) return; // groups, "Special Variables", ...
        if (!local && snap.has(name)) return; // locals shadow fields
        if (p.value != null) snap.scalars.put(name, p.value.length() > 60 ? p.value.substring(0, 59) + "…" : p.value);
        Integer asInt = asInt(p);
        if (asInt != null) {
            snap.ints.put(name, asInt);
            return;
        }
        String str = asString(p);
        if (str != null) {
            List<String> cells = new ArrayList<>();
            str.codePoints().limit(MAX_CELLS).forEach(cp -> cells.add(new String(Character.toChars(cp))));
            snap.arrays.put(name, new FrameSnapshot.ArrayData(name, cells, (int) str.codePoints().count(), true));
            return;
        }
        if (looksLikeSequence(p)) {
            FrameSnapshot.ArrayData data = p.hasChildren ? readSequence(name, c.value(), p) : null;
            if (data == null) data = parseListLiteral(name, p.value);
            if (data != null) snap.arrays.put(name, data);
        }
    }

    // ---------------------------------------------------------------- classification

    private static @Nullable Integer asInt(Presentation p) {
        if (p.isString || p.value == null) return null;
        if (p.type != null && NOT_INT_TYPE.matcher(p.type).matches()) return null;
        String v = p.value.trim();
        Matcher m = INT.matcher(v);
        if (!m.matches()) {
            m = INT_LOOSE.matcher(v);
            if (!m.matches()) return null;
            v = m.group(1);
        }
        try {
            long l = Long.parseLong(v.startsWith("+") ? v.substring(1) : v);
            return l >= Integer.MIN_VALUE && l <= Integer.MAX_VALUE ? (int) l : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static @Nullable String asString(Presentation p) {
        if (p.value == null) return null;
        if (p.isString && p.stringValue != null) return p.stringValue;
        String v = p.value.trim();
        boolean stringType = p.type == null || p.type.toLowerCase(Locale.ROOT).matches(".*(str|string).*");
        if (!stringType) return null;
        if (v.length() < 2) return p.type != null && STRING_TYPE.matcher(p.type).matches() ? v : null;
        char q = v.charAt(0);
        if ((q == '\'' || q == '"') && v.charAt(v.length() - 1) == q) return unescape(v.substring(1, v.length() - 1));
        if (p.type != null && STRING_TYPE.matcher(p.type).matches()) return v; // shown without quotes
        return null;
    }

    private static boolean looksLikeSequence(Presentation p) {
        String type = p.type != null ? p.type : "";
        String value = p.value != null ? p.value.trim() : "";
        if (NOT_SEQUENCE_TYPE.matcher(type).matches()) return false;
        if (!type.isEmpty() && SEQUENCE_TYPE.matcher(type).matches()) return true;
        if (value.startsWith("{") && value.contains(":") && !PY_LENGTH.matcher(value).lookingAt()) return false; // a dict
        return value.startsWith("[") || value.matches("(?i)^(vec!?|\\[]|size=|len[:=]).*") || PY_LENGTH.matcher(value).lookingAt();
    }

    private @Nullable FrameSnapshot.ArrayData readSequence(String name, XValue value, Presentation p) {
        List<Child> children = children(value, MAX_CELLS + 8);
        Integer length = lengthHint(p);
        SortedMap<Integer, Child> indexed = new TreeMap<>();
        for (Child c : children) {
            Matcher m = INDEX_NAME.matcher(c.name().trim());
            if (m.matches()) indexed.put(Integer.parseInt(m.group(1)), c);
            else if (length == null && c.name().matches("__len__|len|length|size")) {
                Presentation lp = presentation(c.value());
                Integer n = lp != null ? asInt(lp) : null;
                if (n != null) length = n;
            }
        }
        if (indexed.isEmpty()) return length != null && length == 0
                ? new FrameSnapshot.ArrayData(name, List.of(), 0, false) : null;
        List<String> cells = new ArrayList<>();
        int expected = 0;
        for (Map.Entry<Integer, Child> e : indexed.entrySet()) {
            if (e.getKey() != expected || cells.size() >= MAX_CELLS || expired()) break;
            Presentation cp = presentation(e.getValue().value());
            cells.add(cp == null ? "?" : cellText(cp));
            expected++;
        }
        int len = length != null ? Math.max(length, cells.size()) : Math.max(indexed.size(), cells.size());
        return new FrameSnapshot.ArrayData(name, cells, len, false);
    }

    private static @Nullable Integer lengthHint(Presentation p) {
        for (String s : new String[]{p.value, p.type}) {
            if (s == null) continue;
            Matcher m = LENGTH.matcher(s);
            if (m.find()) return Integer.parseInt(m.group(1));
            m = PY_LENGTH.matcher(s);
            if (m.find()) return Integer.parseInt(m.group(1));
        }
        if (p.type != null) {
            Matcher m = TYPE_WITH_LENGTH.matcher(p.type);
            if (m.find()) return Integer.parseInt(m.group(1));
            m = RUST_ARRAY_TYPE_LENGTH.matcher(p.type);
            if (m.find()) return Integer.parseInt(m.group(1));
            m = ARRAY_TYPE_LENGTH.matcher(p.type);
            if (m.find()) return Integer.parseInt(m.group(1));
        }
        return null;
    }

    /** "[1, 2, 3]" (possibly after a "{list: 3} " prefix) when the debugger gives no children. */
    private static @Nullable FrameSnapshot.ArrayData parseListLiteral(String name, @Nullable String value) {
        if (value == null) return null;
        String v = value.trim();
        int open = v.indexOf('[');
        if (open < 0 || !v.endsWith("]")) return null;
        String body = v.substring(open + 1, v.length() - 1).trim();
        if (body.endsWith("...") || body.endsWith("…")) return null; // truncated
        List<String> cells = new ArrayList<>();
        if (!body.isEmpty()) {
            int depth = 0, start = 0;
            char quote = 0;
            for (int i = 0; i <= body.length(); i++) {
                char c = i < body.length() ? body.charAt(i) : ',';
                if (quote != 0) { if (c == quote) quote = 0; continue; }
                if (c == '\'' || c == '"') quote = c;
                else if (c == '[' || c == '(' || c == '{') depth++;
                else if (c == ']' || c == ')' || c == '}') depth--;
                else if (c == ',' && depth == 0) {
                    cells.add(stripCharQuotes(body.substring(start, i).trim()));
                    start = i + 1;
                }
            }
        }
        int len = cells.size();
        return new FrameSnapshot.ArrayData(name, cells.size() > MAX_CELLS ? cells.subList(0, MAX_CELLS) : cells, len, false);
    }

    private static String cellText(Presentation p) {
        if (p.isString && p.stringValue != null) return p.stringValue.length() == 1 ? p.stringValue : "\"" + p.stringValue + "\"";
        String v = p.value == null ? "?" : p.value.trim();
        Integer i = asInt(p);
        if (i != null) return String.valueOf(i);
        if (v.equals("True") || v.equals("true")) return "T";
        if (v.equals("False") || v.equals("false")) return "F";
        Matcher m = PY_LENGTH.matcher(v); // nested list: "{list: 3} [1, 2, 3]" -> "[1, 2, 3]"
        if (m.lookingAt()) v = v.substring(m.end()).trim();
        return stripCharQuotes(v);
    }

    private static String stripCharQuotes(String v) {
        if (v.length() >= 3 && (v.charAt(0) == '\'' || v.charAt(0) == '"') && v.charAt(v.length() - 1) == v.charAt(0)) {
            String inner = unescape(v.substring(1, v.length() - 1));
            if (inner.codePointCount(0, inner.length()) == 1) return inner;
            return "\"" + inner + "\""; // 'ab' -> "ab", like other languages' strings
        }
        return v;
    }

    private static String unescape(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                sb.append(switch (n) { case 'n' -> '\n'; case 't' -> '\t'; case 'r' -> '\r'; case '0' -> '\0'; default -> n; });
            } else sb.append(c);
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- async XValue plumbing

    record Child(String name, XValue value) {}

    static final class Presentation {
        String type;
        String value;
        boolean hasChildren;
        boolean isString;
        String stringValue;
    }

    private List<Child> children(XValueContainer container, int max) {
        CompletableFuture<List<Child>> future = new CompletableFuture<>();
        List<Child> collected = Collections.synchronizedList(new ArrayList<>());
        try {
            container.computeChildren(new XCompositeNode() {
                @Override
                public void addChildren(@NotNull XValueChildrenList children, boolean last) {
                    for (int i = 0; i < children.size() && collected.size() < max; i++)
                        collected.add(new Child(children.getName(i), children.getValue(i)));
                    if (last || collected.size() >= max) future.complete(collected);
                }

                @Override public void tooManyChildren(int remaining) { future.complete(collected); }
                @Override public void tooManyChildren(int remaining, @Nullable Runnable addNextChildren) { future.complete(collected); }
                @Override public void setAlreadySorted(boolean alreadySorted) {}
                @Override public void setErrorMessage(@NotNull String errorMessage) { future.complete(collected); }
                @Override public void setErrorMessage(@NotNull String errorMessage, @Nullable XDebuggerTreeNodeHyperlink link) { future.complete(collected); }
                @Override public void setMessage(@NotNull String message, @Nullable Icon icon, @NotNull SimpleTextAttributes attributes,
                                                 @Nullable XDebuggerTreeNodeHyperlink link) {}
                @Override public boolean isObsolete() { return future.isDone(); }
            });
            return new ArrayList<>(future.get(timeoutMs, TimeUnit.MILLISECONDS));
        } catch (Exception e) {
            LOG.debug("computeChildren did not answer", e);
            synchronized (collected) {
                return new ArrayList<>(collected);
            }
        }
    }

    private @Nullable Presentation presentation(XValue value) {
        CompletableFuture<Presentation> future = new CompletableFuture<>();
        try {
            value.computePresentation(new XValueNode() {
                @Override
                public void setPresentation(@Nullable Icon icon, @Nullable String type, @NotNull String text, boolean hasChildren) {
                    Presentation p = new Presentation();
                    p.type = type;
                    p.value = text;
                    p.hasChildren = hasChildren;
                    complete(p);
                }

                @Override
                public void setPresentation(@Nullable Icon icon, @NotNull XValuePresentation presentation, boolean hasChildren) {
                    Presentation p = new Presentation();
                    p.type = presentation.getType();
                    p.hasChildren = hasChildren;
                    StringBuilder text = new StringBuilder();
                    StringBuilder str = new StringBuilder();
                    boolean[] onlyString = {true, false};
                    presentation.renderValue(new XValuePresentation.XValueTextRenderer() {
                        @Override public void renderValue(@NotNull String v) { text.append(v); other(v); }
                        @Override public void renderStringValue(@NotNull String v) { string(v); }
                        @Override public void renderNumericValue(@NotNull String v) { text.append(v); other(v); }
                        @Override public void renderKeywordValue(@NotNull String v) { text.append(v); other(v); }
                        @Override public void renderValue(@NotNull String v, @NotNull TextAttributesKey key) { text.append(v); other(v); }
                        @Override public void renderStringValue(@NotNull String v, @Nullable String special, int maxLength) { string(v); }
                        @Override public void renderComment(@NotNull String v) {}
                        @Override public void renderSpecialSymbol(@NotNull String v) { text.append(v); other(v); }
                        @Override public void renderError(@NotNull String v) { text.append(v); other(v); }

                        private void string(String v) {
                            text.append('"').append(v).append('"');
                            str.append(v);
                            onlyString[1] = true;
                        }

                        private void other(String v) {
                            if (!v.isBlank()) onlyString[0] = false;
                        }
                    });
                    p.value = text.toString();
                    if (onlyString[0] && onlyString[1]) {
                        p.isString = true;
                        p.stringValue = str.toString();
                    }
                    complete(p);
                }

                private void complete(Presentation p) {
                    // Some debuggers first show a placeholder ("Collecting data…") and then the real value.
                    String v = p.value == null ? "" : p.value;
                    if (v.startsWith("Collecting data") || v.startsWith("Loading") || v.equals("…") || v.equals("...")) return;
                    future.complete(p);
                }

                @Override public void setFullValueEvaluator(@NotNull XFullValueEvaluator evaluator) {}
                @Override public boolean isObsolete() { return future.isDone(); }
            }, XValuePlace.TREE);
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            LOG.debug("computePresentation did not answer", e);
            return null;
        }
    }
}
