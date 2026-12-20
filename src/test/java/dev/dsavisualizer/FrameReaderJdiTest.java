package dev.dsavisualizer;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.JBColor;
import com.sun.jdi.*;
import com.sun.jdi.connect.Connector;
import com.sun.jdi.connect.LaunchingConnector;
import com.sun.jdi.event.*;
import com.sun.jdi.request.BreakpointRequest;
import com.sun.jdi.request.ClassPrepareRequest;
import com.sun.jdi.request.EventRequestManager;

import javax.imageio.ImageIO;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.function.Predicate;

/**
 * Runs the programs in {@code samples/} under a real JDI connection, records every line like {@link Recorder} does,
 * checks what {@link FrameReader} read, and paints the replay canvas to {@code build/reports/dsa-canvas/*.png}.
 */
public class FrameReaderJdiTest extends BasePlatformTestCase {
    private static final Path SAMPLES = Path.of("samples/src/main/java");
    private static final Path OUT = Path.of("build/reports/dsa-canvas");

    record Step(String method, int line, FrameSnapshot snap) {}

    private static Path classes;

    private static synchronized Path compiledSamples() throws IOException {
        if (classes != null) return classes;
        classes = Files.createTempDirectory("dsa-samples");
        List<String> args = new ArrayList<>(List.of("-g", "-d", classes.toString()));
        try (var files = Files.walk(SAMPLES)) {
            files.filter(p -> p.toString().endsWith(".java")).forEach(p -> args.add(p.toString()));
        }
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        if (javac != null) {
            assertEquals(0, javac.run(null, null, null, args.toArray(String[]::new)));
            return classes;
        }
        // the IDE test runtime may be a JRE: use the JDK from JAVA_HOME instead
        String home = System.getenv("JAVA_HOME");
        assertNotNull("tests need a JDK (set JAVA_HOME)", home);
        List<String> cmd = new ArrayList<>();
        cmd.add(Path.of(home, "bin", "javac").toString());
        cmd.addAll(args);
        try {
            Process p = new ProcessBuilder(cmd).inheritIO().start();
            assertEquals(0, p.waitFor());
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
        return classes;
    }

    private static List<Step> record(String mainClass) throws Exception {
        LaunchingConnector connector = Bootstrap.virtualMachineManager().defaultConnector();
        Map<String, Connector.Argument> a = connector.defaultArguments();
        a.get("main").setValue(mainClass);
        a.get("options").setValue("-cp \"" + compiledSamples() + "\"");
        VirtualMachine vm = connector.launch(a);
        List<Step> steps = new ArrayList<>();
        try {
            EventRequestManager erm = vm.eventRequestManager();
            ClassPrepareRequest prepare = erm.createClassPrepareRequest();
            prepare.addClassFilter("samples.*");
            prepare.enable();
            // drain the debuggee's output so it never blocks
            Thread drain = new Thread(() -> {
                try {
                    vm.process().getInputStream().transferTo(java.io.OutputStream.nullOutputStream());
                } catch (IOException ignored) {
                }
            });
            drain.setDaemon(true);
            drain.start();
            vm.resume();
            while (true) {
                EventSet set = vm.eventQueue().remove(20_000);
                if (set == null) fail("debuggee timed out");
                boolean done = false;
                for (com.sun.jdi.event.Event e : set) {
                    if (e instanceof ClassPrepareEvent cpe) {
                        Map<String, Location> firstPerLine = new LinkedHashMap<>();
                        for (Location loc : cpe.referenceType().allLineLocations()) {
                            String key = loc.method().name() + loc.method().signature() + ":" + loc.lineNumber();
                            Location old = firstPerLine.get(key);
                            if (old == null || loc.codeIndex() < old.codeIndex()) firstPerLine.put(key, loc);
                        }
                        for (Location loc : firstPerLine.values()) {
                            BreakpointRequest bp = erm.createBreakpointRequest(loc);
                            bp.enable();
                        }
                    } else if (e instanceof BreakpointEvent be) {
                        ThreadReference t = be.thread();
                        FrameSnapshot snap = FrameReader.read(t.frame(0), t.frameCount());
                        snap.callStack.addAll(FrameReader.callStack(t, List.of(mainClass)));
                        steps.add(new Step(be.location().method().name(), be.location().lineNumber(), snap));
                        if (steps.size() > 20_000) fail("too many steps");
                    } else if (e instanceof VMDeathEvent || e instanceof VMDisconnectEvent) {
                        done = true;
                    }
                }
                if (done) break;
                set.resume();
            }
        } catch (VMDisconnectedException ignored) {
            // finished
        }
        return steps;
    }

    private static Step find(List<Step> steps, String method, Predicate<FrameSnapshot> p) {
        for (int i = steps.size() - 1; i >= 0; i--) {
            Step s = steps.get(i);
            if (s.method().equals(method) && p.test(s.snap())) return s;
        }
        throw new AssertionError("no step in " + method + " matches");
    }

    private static FrameSnapshot previous(List<Step> steps, Step step) {
        int i = steps.indexOf(step);
        for (int k = i - 1; k >= 0; k--)
            if (steps.get(k).snap().methodKey.equals(step.snap().methodKey)) return steps.get(k).snap();
        return null;
    }

    // ------------------------------------------------------------------------------------------ tests

    public void testLinkedLists() throws Exception {
        List<Step> steps = record("samples.LinkedLists");
        Step reverse = find(steps, "reverse", s -> s.refs.getOrDefault("prev", -1L) != -1 && s.refs.getOrDefault("curr", -1L) != -1);
        FrameSnapshot.Node curr = reverse.snap().nodes.get(reverse.snap().refs.get("curr"));
        assertTrue(curr.links().containsKey("next"));
        paint("linked-list-reverse", reverse, previous(steps, reverse));

        Step cycle = find(steps, "hasCycle", s -> s.refs.containsKey("slow") && s.refs.containsKey("fast")
                && s.refs.get("slow") != -1 && s.nodes.size() == 4);
        // -4 points back to 2: some node's next is an earlier node
        assertTrue(cycle.snap().nodes.values().stream().anyMatch(n -> n.value().equals("-4")
                && cycle.snap().nodes.get(n.links().get("next")).value().equals("2")));
        paint("linked-list-cycle", cycle, previous(steps, cycle));
    }

    public void testTrees() throws Exception {
        List<Step> steps = record("samples.Trees");
        Step built = find(steps, "main", s -> s.ints.containsKey("depth") && s.refs.getOrDefault("root", -1L) != -1);
        assertEquals(9, built.snap().nodes.size());
        paint("tree-bst", built, previous(steps, built));

        Step deep = steps.stream().filter(s -> s.method().equals("maxDepth"))
                .max(Comparator.comparingInt(s -> s.snap().callStack.size())).orElseThrow();
        assertTrue(deep.snap().callStack.stream().filter("maxDepth"::equals).count() >= 3);
        assertEquals("maxDepth", deep.snap().callStack.get(0));

        Step invert = find(steps, "invert", s -> s.refs.getOrDefault("node", -1L) != -1 && s.refs.containsKey("tmp"));
        paint("tree-invert", invert, previous(steps, invert));
    }

    public void testCollections() throws Exception {
        List<Step> steps = record("samples.Collections");
        Step stack = find(steps, "validParentheses", s -> s.arrays.containsKey("stack") && s.arrays.get("stack").length() >= 3);
        assertEquals("deque", stack.snap().arrayKinds.get("stack"));
        paint("stack", stack, previous(steps, stack));

        Step map = find(steps, "twoSum", s -> s.maps.containsKey("seen") && !s.maps.get("seen").entries().isEmpty());
        assertEquals("2", map.snap().maps.get("seen").entries().get(0).key());
        assertEquals("0", map.snap().maps.get("seen").entries().get(0).value());
        paint("hashmap", map, previous(steps, map));

        Step heap = find(steps, "kthLargest", s -> s.arrays.containsKey("heap") && s.arrays.get("heap").length() == 4);
        assertEquals("heap", heap.snap().arrayKinds.get("heap"));
        paint("heap", heap, previous(steps, heap));

        Step bfs = find(steps, "islands", s -> s.grids.containsKey("grid") && s.arrays.containsKey("queue")
                && s.ints.containsKey("nr") && s.ints.containsKey("r"));
        assertEquals("queue", bfs.snap().arrayKinds.get("queue"));
        assertEquals(3, bfs.snap().grids.get("grid").rowCount());
        assertEquals(4, bfs.snap().grids.get("grid").colCount());
        paint("grid-bfs", bfs, previous(steps, bfs));

        Step rotate = find(steps, "rotate", s -> s.grids.containsKey("matrix") && s.ints.containsKey("j"));
        paint("grid-rotate", rotate, previous(steps, rotate));
    }

    // ------------------------------------------------------------------------------------------ rendering

    private static final Color[] PALETTE = {new Color(0x1F6FEB), new Color(0x1A7F37), new Color(0xCF222E),
            new Color(0x8250DF), new Color(0xBC4C00), new Color(0x0E7C86)};

    private static void paint(String name, Step step, FrameSnapshot previous) throws IOException {
        Map<String, Color> colors = new HashMap<>();
        java.util.function.Function<String, Color> colorFor =
                n -> colors.computeIfAbsent(n, k -> new JBColor(PALETTE[colors.size() % PALETTE.length], PALETTE[colors.size() % PALETTE.length]));
        Map<String, List<ArrayView.Pointer>> pointers = new LinkedHashMap<>();
        FrameSnapshot snap = step.snap();
        for (FrameSnapshot.ArrayData data : snap.arrays.values()) {
            List<ArrayView.Pointer> ps = new ArrayList<>();
            for (Map.Entry<String, Integer> e : snap.ints.entrySet()) {
                if (!ArrowsPresenter.looksLikePointer(e.getKey()) || e.getValue() < -1 || e.getValue() > data.length()) continue;
                Integer before = previous != null ? previous.ints.get(e.getKey()) : null;
                ps.add(new ArrayView.Pointer(e.getKey(), e.getValue(), before, colorFor.apply(e.getKey())));
            }
            pointers.put(data.name(), ps);
        }
        StructuresCanvas canvas = new StructuresCanvas();
        canvas.show(snap, previous, pointers, colorFor, Map.of("grid", Set.of("r", "nr"), "matrix", Set.of("i", "j")));
        canvas.setSize(1600, 1200);
        BufferedImage probe = new BufferedImage(1600, 1200, BufferedImage.TYPE_INT_ARGB);
        Graphics2D pg = probe.createGraphics();
        canvas.paint(pg);  // computes the preferred size
        pg.dispose();
        Dimension size = canvas.getPreferredSize();
        canvas.setSize(Math.max(200, size.width), Math.max(100, size.height));
        BufferedImage img = new BufferedImage(canvas.getWidth(), canvas.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        canvas.paint(g);
        g.dispose();
        Files.createDirectories(OUT);
        File file = OUT.resolve(name + ".png").toFile();
        ImageIO.write(img, "png", file);
        assertTrue(file.length() > 0);
    }
}
