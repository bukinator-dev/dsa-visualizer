package dev.dsavisualizer;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.xdebugger.frame.*;
import com.intellij.xdebugger.frame.presentation.XValuePresentation;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Feeds the reader values shaped like what PyCharm, GoLand and RustRover put in their Variables trees. */
public class XValueFrameReaderTest extends BasePlatformTestCase {

    public void testPythonFrame() {
        XStackFrame frame = frame(
                "nums", plain("list", "[5, 1, 4, 2]", true,
                        "0", plain("int", "5"), "1", plain("int", "1"), "2", plain("int", "4"), "3", plain("int", "2"),
                        "__len__", plain("int", "4")),
                "left", plain("int", "0"),
                "right", plain("int", "3"),
                "flag", plain("bool", "True"),
                "s", plain("str", "'abba'"),
                "words", plain("list: 2", "['ab', 'c']", true, "0", plain("str", "'ab'"), "1", plain("str", "'c'")),
                "grid", plain("list", "[[1, 2], [3, 4]]", true,
                        "0", plain("list", "[1, 2]", true), "1", plain("list", "[3, 4]", true)),
                "seen", plain("dict", "{1: 2}", true, "1", plain("int", "2")),
                "self", plain("Solution", "<Solution object>", true,
                        "memo", plain("list", "[0, 0]", true, "0", plain("int", "0"), "1", plain("int", "0")),
                        "left", plain("int", "99")));
        FrameSnapshot snap = XValueFrameReader.read(frame, 1000);
        assertEquals(Integer.valueOf(0), snap.ints.get("left"));
        assertEquals(Integer.valueOf(3), snap.ints.get("right"));
        assertFalse(snap.ints.containsKey("flag"));
        assertEquals(List.of("5", "1", "4", "2"), snap.arrays.get("nums").values());
        assertEquals(4, snap.arrays.get("nums").length());
        assertEquals(List.of("a", "b", "b", "a"), snap.arrays.get("s").values());
        assertTrue(snap.arrays.get("s").isString());
        assertEquals(List.of("\"ab\"", "c"), snap.arrays.get("words").values());
        assertEquals(List.of("[1, 2]", "[3, 4]"), snap.arrays.get("grid").values());
        assertFalse(snap.arrays.containsKey("seen"));
        assertEquals(List.of("0", "0"), snap.arrays.get("memo").values()); // self.memo
    }

    public void testPythonListWithoutChildren() {
        FrameSnapshot snap = XValueFrameReader.read(frame("a", plain("list", "[3, 'x', [1, 2]]", false)), 1000);
        assertEquals(List.of("3", "x", "[1, 2]"), snap.arrays.get("a").values());
    }

    public void testGoFrame() {
        XStackFrame frame = frame(
                "nums", plain("[]int", "len:5, cap:8", true,
                        "0", plain("int", "1"), "1", plain("int", "3"), "2", plain("int", "5"), "3", plain("int", "7"), "4", plain("int", "9")),
                "arr", plain("[3]int", "[1,2,3]", true, "0", plain("int", "1"), "1", plain("int", "2"), "2", plain("int", "3")),
                "word", string("string", "gopher"),
                "lo", plain("int", "0"),
                "hi", plain("int", "4"),
                "m", plain("map[int]int", "len:1", true, "1", plain("int", "1")));
        FrameSnapshot snap = XValueFrameReader.read(frame, 1000);
        assertEquals(List.of("1", "3", "5", "7", "9"), snap.arrays.get("nums").values());
        assertEquals(5, snap.arrays.get("nums").length());
        assertEquals(3, snap.arrays.get("arr").length());
        assertEquals("gopher".length(), snap.arrays.get("word").length());
        assertTrue(snap.arrays.get("word").isString());
        assertEquals(Integer.valueOf(4), snap.ints.get("hi"));
        assertFalse(snap.arrays.containsKey("m"));
    }

    public void testRustFrame() {
        XStackFrame frame = frame(
                "v", plain("alloc::vec::Vec<i32, alloc::alloc::Global>", "size=3", true,
                        "[0]", plain("i32", "10"), "[1]", plain("i32", "20"), "[2]", plain("i32", "30")),
                "chars", plain("alloc::vec::Vec<char, alloc::alloc::Global>", "size=2", true,
                        "[0]", plain("char", "'r'"), "[1]", plain("char", "'s'")),
                "a", plain("[i32; 4]", "{...}", true,
                        "[0]", plain("i32", "1"), "[1]", plain("i32", "2"), "[2]", plain("i32", "3"), "[3]", plain("i32", "4")),
                "s", plain("&str", "\"hey\""),
                "owned", plain("alloc::string::String", "\"rust\""),
                "j", plain("usize", "1"),
                "c", plain("char", "'x'"),
                "neg", plain("i64", "-7"));
        FrameSnapshot snap = XValueFrameReader.read(frame, 1000);
        assertEquals(List.of("10", "20", "30"), snap.arrays.get("v").values());
        assertEquals(List.of("r", "s"), snap.arrays.get("chars").values());
        assertEquals(4, snap.arrays.get("a").length());
        assertEquals(List.of("h", "e", "y"), snap.arrays.get("s").values());
        assertEquals(List.of("r", "u", "s", "t"), snap.arrays.get("owned").values());
        assertEquals(Integer.valueOf(1), snap.ints.get("j"));
        assertEquals(Integer.valueOf(-7), snap.ints.get("neg"));
        assertFalse(snap.ints.containsKey("c"));
    }

    public void testLongListIsCutWithLength() {
        Object[] kids = new Object[200];
        for (int i = 0; i < 100; i++) {
            kids[2 * i] = String.valueOf(i);
            kids[2 * i + 1] = plain("int", String.valueOf(i));
        }
        FrameSnapshot snap = XValueFrameReader.read(frame("big", plain("[]int", "len:100, cap:100", true, kids)), 1000);
        assertEquals(XValueFrameReader.MAX_CELLS, snap.arrays.get("big").values().size());
        assertEquals(100, snap.arrays.get("big").length());
    }

    public void testSlowDebuggerTimesOut() {
        XValue silent = new XValue() {
            @Override
            public void computePresentation(@NotNull XValueNode node, @NotNull XValuePlace place) {} // never answers
        };
        long start = System.currentTimeMillis();
        FrameSnapshot snap = XValueFrameReader.read(frame("x", silent, "i", plain("int", "2")), 200);
        assertTrue(System.currentTimeMillis() - start < 2000);
        assertEquals(Integer.valueOf(2), snap.ints.get("i"));
    }

    // ---------------------------------------------------------------- fakes

    private static XStackFrame frame(Object... namesAndValues) {
        return new XStackFrame() {
            @Override
            public void computeChildren(@NotNull XCompositeNode node) {
                node.addChildren(list(namesAndValues), true);
            }
        };
    }

    private static XValueChildrenList list(Object... namesAndValues) {
        XValueChildrenList list = new XValueChildrenList();
        for (int i = 0; i < namesAndValues.length; i += 2) list.add((String) namesAndValues[i], (XValue) namesAndValues[i + 1]);
        return list;
    }

    private static XValue plain(String type, String value) {
        return plain(type, value, false);
    }

    private static XValue plain(String type, String value, boolean hasChildren, Object... children) {
        return new XValue() {
            @Override
            public void computePresentation(@NotNull XValueNode node, @NotNull XValuePlace place) {
                // answer on another thread, like real debuggers do
                new Thread(() -> node.setPresentation(null, type, value, hasChildren)).start();
            }

            @Override
            public void computeChildren(@NotNull XCompositeNode node) {
                // like PyCharm: children may arrive in more than one batch
                int half = children.length / 4 * 2;
                Object[] first = java.util.Arrays.copyOfRange(children, 0, half);
                Object[] rest = java.util.Arrays.copyOfRange(children, half, children.length);
                node.addChildren(list(first), false);
                new Thread(() -> node.addChildren(list(rest), true)).start();
            }
        };
    }

    private static XValue string(String type, String raw) {
        return new XValue() {
            @Override
            public void computePresentation(@NotNull XValueNode node, @NotNull XValuePlace place) {
                node.setPresentation(null, new XValuePresentation() {
                    @Override public String getType() { return type; }
                    @Override public void renderValue(@NotNull XValueTextRenderer renderer) { renderer.renderStringValue(raw); }
                }, false);
            }
        };
    }
}
