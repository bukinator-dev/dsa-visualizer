package dev.dsavisualizer;

import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.ui.JBColor;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;
import java.util.*;
import java.util.List;
import java.util.function.Function;

/**
 * The left side of the replay panel: every data structure of the current step, drawn large.
 * Arrays/strings/lists with pointer arrows, stacks (vertical), queues and deques (head/tail), heaps (array + tree),
 * 2D grids, linked lists (boxes and arrows, cycles), trees (tidy layout) and maps/sets (tables).
 * Changes since the previous step of the same call are drawn in orange.
 */
final class StructuresCanvas extends JComponent {
    private static final Color BORDER = new JBColor(new Color(0x9AA0A6), new Color(0x6B6F75));
    private static final Color FILL = new JBColor(new Color(0xF7F8FA), new Color(0x2B2D30));
    private static final Color CHANGED = new JBColor(new Color(0xD97706), new Color(0xF59E0B));
    private static final Color CHANGED_FILL = new JBColor(new Color(0x33D97706, true), new Color(0x40F59E0B, true));
    private static final Color ADDED_FILL = new JBColor(new Color(0x331A7F37, true), new Color(0x403FB950, true));
    private static final Color MUTED = new JBColor(new Color(0x8A8F98), new Color(0x8A8F98));
    private static final Color EDGE = new JBColor(new Color(0x6E7781), new Color(0x8B949E));

    /** What to draw: set by {@link #show}. {@code pointers} has a key for every array/list to draw. */
    private FrameSnapshot snap;
    private FrameSnapshot previous;
    private Map<String, List<ArrayView.Pointer>> pointers = Map.of();
    private Function<String, Color> colors = n -> JBColor.BLUE;
    /** Subscript variables per array/grid name from the code analysis; empty when unknown. */
    private Map<String, Set<String>> indexVars = Map.of();
    private String emptyText = "";

    StructuresCanvas() {
        setOpaque(true);
        setEmpty("Run with Arrows on a test or main method (right-click in the editor, or Ctrl+Alt+Shift+R).\n"
                + "Its arrays, lists, stacks, queues, grids, linked lists, trees and maps appear here, step by step.");
    }

    void setEmpty(String text) {
        snap = null;
        emptyText = text;
        revalidate();
        repaint();
    }

    void show(FrameSnapshot snap, @Nullable FrameSnapshot previous, Map<String, List<ArrayView.Pointer>> pointers,
              Function<String, Color> colors, Map<String, Set<String>> indexVars) {
        this.indexVars = indexVars;
        this.snap = snap;
        this.previous = previous;
        this.pointers = pointers;
        this.colors = colors;
        revalidate();
        repaint();
    }

    // ------------------------------------------------------------------------------------------ painting

    private Font mono;
    private Font monoSmall;
    private Font label;
    private int cellH;
    private int pad;

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setColor(UIUtil.getPanelBackground());
            g.fillRect(0, 0, getWidth(), getHeight());
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Dimension size = draw(g);
            Dimension pref = getPreferredSize();
            if (pref.width != size.width || pref.height != size.height) {
                setPreferredSize(size);
                revalidate();
            }
        } finally {
            g.dispose();
        }
    }

    /** Draws everything top to bottom; returns the size used. */
    private Dimension draw(Graphics2D g) {
        Font editor = EditorColorsManager.getInstance().getGlobalScheme().getFont(EditorFontType.PLAIN);
        mono = editor.deriveFont(editor.getSize2D() * 1.1f);
        monoSmall = editor.deriveFont(editor.getSize2D() * 0.85f);
        label = UIUtil.getLabelFont().deriveFont(Font.BOLD);
        cellH = g.getFontMetrics(mono).getHeight() + JBUI.scale(10);
        pad = JBUI.scale(12);

        if (snap == null) return drawEmpty(g);

        int x = pad, y = pad, maxX = 0;
        boolean any = false;
        for (FrameSnapshot.ArrayData data : snap.arrays.values()) {
            String kind = snap.arrayKinds.get(data.name());
            List<ArrayView.Pointer> ps = pointers.getOrDefault(data.name(), List.of());
            if (!pointers.containsKey(data.name())) continue; // only the sequences the current method uses
            if (data.name().equals("args") && data.length() == 0) continue; // main(String[] args)
            Rectangle r = "stack".equals(kind) ? drawStack(g, x, y, data) : drawSequence(g, x, y, data, kind, ps);
            y = r.y + r.height + pad * 2;
            maxX = Math.max(maxX, r.x + r.width);
            any = true;
        }
        for (FrameSnapshot.GridData grid : snap.grids.values()) {
            Rectangle r = drawGrid(g, x, y, grid);
            y = r.y + r.height + pad * 2;
            maxX = Math.max(maxX, r.x + r.width);
            any = true;
        }
        for (Structure s : structures()) {
            Rectangle r = s.tree ? drawTree(g, x, y, s) : drawLinkedList(g, x, y, s);
            y = r.y + r.height + pad * 2;
            maxX = Math.max(maxX, r.x + r.width);
            any = true;
        }
        for (FrameSnapshot.MapData map : snap.maps.values()) {
            Rectangle r = drawMap(g, x, y, map);
            y = r.y + r.height + pad * 2;
            maxX = Math.max(maxX, r.x + r.width);
            any = true;
        }
        if (!any) {
            g.setColor(MUTED);
            g.setFont(UIUtil.getLabelFont());
            g.drawString("No arrays, lists, grids, linked nodes or maps in this frame. Its variables are listed on the right.", x, y + 14);
            return new Dimension(JBUI.scale(600), y + JBUI.scale(40));
        }
        return new Dimension(maxX + pad, y);
    }

    private Dimension drawEmpty(Graphics2D g) {
        g.setColor(MUTED);
        g.setFont(UIUtil.getLabelFont().deriveFont(UIUtil.getLabelFont().getSize2D() * 1.1f));
        FontMetrics fm = g.getFontMetrics();
        int y = pad * 2 + fm.getAscent();
        int w = 0;
        for (String line : emptyText.split("\n")) {
            g.drawString(line, pad * 2, y);
            w = Math.max(w, fm.stringWidth(line));
            y += fm.getHeight() + 4;
        }
        // a small preview so it is clear what will appear
        int x0 = pad * 2;
        y += pad;
        String[] demo = {"1", "1", "0", "1", "0"};
        int cw = g.getFontMetrics(mono).stringWidth("00") + JBUI.scale(14);
        for (int i = 0; i < demo.length; i++) {
            g.setColor(FILL);
            g.fillRoundRect(x0 + i * cw, y, cw - 3, cellH, 6, 6);
            g.setColor(BORDER);
            g.drawRoundRect(x0 + i * cw, y, cw - 3, cellH, 6, 6);
            g.setFont(mono);
            centered(g, demo[i], x0 + i * cw + (cw - 3) / 2, y + cellH / 2);
        }
        Color blue = colors.apply("left"), green = colors.apply("right");
        arrowUp(g, x0 + cw / 2, y + cellH + 30, y + cellH + 4, blue, "left = 0");
        arrowUp(g, x0 + 3 * cw + cw / 2, y + cellH + 30, y + cellH + 4, green, "right = 3");
        return new Dimension(Math.max(w + pad * 4, JBUI.scale(400)), y + cellH + 60);
    }

    // ------------------------------------------------------------------------------------------ sequences

    private Rectangle drawSequence(Graphics2D g, int x, int y, FrameSnapshot.ArrayData data, @Nullable String kind,
                                   List<ArrayView.Pointer> ps) {
        String title = data.name() + "   " + describe(data, kind);
        int top = header(g, x, y, title);
        FontMetrics fm = g.getFontMetrics(mono);
        int cw = fm.stringWidth("00");
        for (String v : data.values()) cw = Math.max(cw, fm.stringWidth(v));
        cw += JBUI.scale(16);
        Set<Integer> changed = ArrowsPresenter.changedCells(data, previous);
        FrameSnapshot.ArrayData before = previous != null ? previous.arrays.get(data.name()) : null;
        int n = data.values().size();
        int cx0 = x + JBUI.scale(4);
        for (int i = 0; i < n; i++) {
            int cx = cx0 + i * cw;
            boolean ch = changed.contains(i) || (before != null && i >= before.values().size());
            g.setColor(ch ? CHANGED_FILL : FILL);
            g.fillRoundRect(cx, top, cw - 3, cellH, 6, 6);
            g.setColor(ch ? CHANGED : BORDER);
            g.setStroke(new BasicStroke(ch ? 2f : 1f));
            g.drawRoundRect(cx, top, cw - 3, cellH, 6, 6);
            g.setStroke(new BasicStroke(1f));
            g.setColor(UIUtil.getLabelForeground());
            g.setFont(mono);
            centered(g, data.values().get(i), cx + (cw - 3) / 2, top + cellH / 2);
            g.setColor(MUTED);
            g.setFont(monoSmall);
            centered(g, String.valueOf(i), cx + (cw - 3) / 2, top + cellH + JBUI.scale(9));
        }
        int right = cx0 + n * cw;
        if (data.length() > n) {
            g.setColor(MUTED);
            g.setFont(monoSmall);
            g.drawString("… " + (data.length() - n) + " more", right + 4, top + cellH / 2 + 4);
            right += JBUI.scale(70);
        }
        int bottom = top + cellH + JBUI.scale(16);
        if (n == 0) {
            g.setColor(MUTED);
            g.setFont(monoSmall);
            g.drawString("(empty)", cx0, top + cellH / 2 + 4);
        }
        if (("queue".equals(kind) || "deque".equals(kind)) && n > 0) {
            Color c = MUTED;
            arrowUp(g, cx0 + (cw - 3) / 2, bottom + JBUI.scale(22), bottom, c, "head");
            if (n > 1) arrowUp(g, cx0 + (n - 1) * cw + (cw - 3) / 2, bottom + JBUI.scale(22), bottom, c, "tail");
            bottom += JBUI.scale(34);
        }
        // pointer arrows, one row each so labels never overlap
        List<ArrayView.Pointer> sorted = new ArrayList<>(ps);
        sorted.sort(Comparator.comparingInt(ArrayView.Pointer::index));
        int row = 0;
        for (ArrayView.Pointer p : sorted) {
            int idx = Math.max(-1, Math.min(p.index(), n));
            int px = cx0 + idx * cw + (cw - 3) / 2;
            int tail = bottom + JBUI.scale(18) + row * JBUI.scale(20);
            String text = p.name() + " = " + p.index() + (p.previousIndex() != null && !p.previousIndex().equals(p.index())
                    ? "  (was " + p.previousIndex() + ")" : "");
            arrowUp(g, px, tail, bottom, p.color(), text);
            right = Math.max(right, px + g.getFontMetrics(label).stringWidth(text) + JBUI.scale(20));
            row++;
        }
        if (!sorted.isEmpty()) bottom += JBUI.scale(26) + (row - 1) * JBUI.scale(20);
        if ("heap".equals(kind) && n > 1) {
            Rectangle tree = drawHeapTree(g, x, bottom + pad, data, changed);
            bottom = tree.y + tree.height;
            right = Math.max(right, tree.x + tree.width);
        }
        return new Rectangle(x, y, Math.max(right - x, g.getFontMetrics(label).stringWidth(title)), bottom - y);
    }

    private Rectangle drawStack(Graphics2D g, int x, int y, FrameSnapshot.ArrayData data) {
        int top = header(g, x, y, data.name() + "   " + describe(data, "stack"));
        FontMetrics fm = g.getFontMetrics(mono);
        int cw = fm.stringWidth("0000");
        for (String v : data.values()) cw = Math.max(cw, fm.stringWidth(v));
        cw += JBUI.scale(24);
        Set<Integer> changed = ArrowsPresenter.changedCells(data, previous);
        FrameSnapshot.ArrayData before = previous != null ? previous.arrays.get(data.name()) : null;
        int n = data.values().size();
        int cx = x + JBUI.scale(4);
        // top of the stack (last element) is drawn first
        for (int k = 0; k < n; k++) {
            int i = n - 1 - k;
            int cy = top + k * (cellH - 1);
            boolean ch = changed.contains(i) || (before != null && i >= before.values().size());
            g.setColor(ch ? CHANGED_FILL : FILL);
            g.fillRect(cx, cy, cw, cellH - 1);
            g.setColor(ch ? CHANGED : BORDER);
            g.drawRect(cx, cy, cw, cellH - 1);
            g.setColor(UIUtil.getLabelForeground());
            g.setFont(mono);
            centered(g, data.values().get(i), cx + cw / 2, cy + cellH / 2);
        }
        if (n > 0) {
            g.setColor(MUTED);
            g.setFont(monoSmall);
            g.drawString("← top", cx + cw + 6, top + cellH / 2 + 4);
        } else {
            g.setColor(MUTED);
            g.setFont(monoSmall);
            g.drawString("(empty)", cx, top + cellH / 2 + 4);
        }
        int h = Math.max(1, n) * (cellH - 1);
        g.setColor(BORDER);
        g.drawLine(cx - 4, top + h + 2, cx + cw + 4, top + h + 2); // the bottom of the stack
        return new Rectangle(x, y, cw + JBUI.scale(70), top + h + 6 - y);
    }

    private Rectangle drawHeapTree(Graphics2D g, int x, int y, FrameSnapshot.ArrayData data, Set<Integer> changed) {
        int n = Math.min(data.values().size(), 31);
        int levels = 32 - Integer.numberOfLeadingZeros(n);
        int r = nodeRadius(g, data.values());
        int width = (1 << (levels - 1)) * (2 * r + JBUI.scale(8));
        int levelH = 2 * r + JBUI.scale(18);
        int[] px = new int[n], py = new int[n];
        for (int i = 0; i < n; i++) {
            int level = 31 - Integer.numberOfLeadingZeros(i + 1);
            int posInLevel = i + 1 - (1 << level);
            int slots = 1 << level;
            px[i] = x + (int) ((posInLevel + 0.5) * width / slots);
            py[i] = y + r + level * levelH;
        }
        g.setColor(EDGE);
        for (int i = 1; i < n; i++) g.drawLine(px[(i - 1) / 2], py[(i - 1) / 2], px[i], py[i]);
        for (int i = 0; i < n; i++) circle(g, px[i], py[i], r, data.values().get(i), changed.contains(i) ? CHANGED : null);
        g.setColor(MUTED);
        g.setFont(monoSmall);
        g.drawString("as a heap (tree)", x, y - 2);
        return new Rectangle(x, y, width, levels * levelH);
    }

    private String describe(FrameSnapshot.ArrayData data, @Nullable String kind) {
        String k = kind != null ? kind : data.isString() ? "string" : "array";
        return k + ", " + (data.isString() ? "length " : "size ") + data.length();
    }

    // ------------------------------------------------------------------------------------------ grids

    private Rectangle drawGrid(Graphics2D g, int x, int y, FrameSnapshot.GridData grid) {
        int top = header(g, x, y, grid.name() + "   grid " + grid.rowCount() + " × " + grid.colCount());
        FontMetrics fm = g.getFontMetrics(mono);
        int cw = fm.stringWidth("00");
        for (List<String> row : grid.rows()) for (String v : row) cw = Math.max(cw, fm.stringWidth(v));
        cw += JBUI.scale(12);
        int ch = cellH - JBUI.scale(2);
        int labelW = g.getFontMetrics(monoSmall).stringWidth("00") + JBUI.scale(10);
        int gx = x + labelW + JBUI.scale(40), gy = top + JBUI.scale(16);

        // which int pair indexes it: r/c, row/col, i/j, y/x
        int[] cell = gridPointer(grid);
        FrameSnapshot.GridData before = previous != null ? previous.grids.get(grid.name()) : null;
        int cols = 0;
        for (List<String> row : grid.rows()) cols = Math.max(cols, row.size());
        g.setFont(monoSmall);
        g.setColor(MUTED);
        for (int c = 0; c < cols; c++) centered(g, String.valueOf(c), gx + c * cw + cw / 2, gy - JBUI.scale(8));
        for (int r = 0; r < grid.rows().size(); r++) {
            List<String> row = grid.rows().get(r);
            g.setFont(monoSmall);
            g.setColor(MUTED);
            centered(g, String.valueOf(r), gx - labelW / 2, gy + r * ch + ch / 2);
            for (int c = 0; c < row.size(); c++) {
                int cx = gx + c * cw, cy = gy + r * ch;
                boolean changed = before != null && r < before.rows().size() && c < before.rows().get(r).size()
                        && !before.rows().get(r).get(c).equals(row.get(c));
                boolean pointed = cell != null && cell[0] == r && cell[1] == c;
                g.setColor(pointed ? withAlpha(colors.apply(cellPointerName()), 90) : changed ? CHANGED_FILL : FILL);
                g.fillRect(cx, cy, cw, ch);
                g.setColor(changed ? CHANGED : BORDER);
                g.drawRect(cx, cy, cw, ch);
                g.setColor(UIUtil.getLabelForeground());
                g.setFont(mono);
                centered(g, row.get(c), cx + cw / 2, cy + ch / 2);
            }
        }
        int width = labelW + JBUI.scale(40) + cols * cw;
        int height = gy + grid.rows().size() * ch - y;
        if (cell != null) {
            Color rc = colors.apply(rowVar), cc = colors.apply(colVar);
            int ay = gy + cell[0] * ch + ch / 2;
            arrowRight(g, x, gx - labelW - 2, ay, rc, rowVar + "=" + cell[0]);
            int ax = gx + cell[1] * cw + cw / 2;
            int belowGrid = gy + grid.rows().size() * ch;
            String colText = colVar + " = " + cell[1];
            arrowUp(g, ax, belowGrid + JBUI.scale(26), belowGrid + 2, cc, colText);
            width = Math.max(width, ax - x + JBUI.scale(10) + g.getFontMetrics(label).stringWidth(colText));
            height += JBUI.scale(34);
        }
        if (grid.rowCount() > grid.rows().size() || grid.colCount() > cols) {
            g.setColor(MUTED);
            g.setFont(monoSmall);
            g.drawString("showing " + grid.rows().size() + " × " + cols + " of " + grid.rowCount() + " × " + grid.colCount(),
                    gx, y + height + JBUI.scale(12));
            height += JBUI.scale(16);
        }
        return new Rectangle(x, y, width, height);
    }

    private String rowVar, colVar;

    private String cellPointerName() {
        return rowVar;
    }

    private static final String[][] GRID_PAIRS = {{"r", "c"}, {"row", "col"}, {"i", "j"}, {"y", "x"}, {"nr", "nc"}, {"x", "y"}};

    private int @Nullable [] gridPointer(FrameSnapshot.GridData grid) {
        Set<String> subscripts = indexVars.get(grid.name());
        if (!indexVars.isEmpty() && subscripts == null) return null; // the code never indexes this grid
        for (String[] pair : GRID_PAIRS) {
            if (subscripts != null && !subscripts.contains(pair[0]) && !subscripts.contains(pair[1])) continue;
            Integer r = snap.ints.get(pair[0]), c = snap.ints.get(pair[1]);
            if (r != null && c != null && r >= 0 && c >= 0 && r < grid.rowCount() && c < grid.colCount()) {
                rowVar = pair[0];
                colVar = pair[1];
                return new int[]{r, c};
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------ linked structures

    /** A connected group of nodes to draw from {@code root}, with the variables pointing into it. */
    private record Structure(long root, boolean tree, Map<Long, List<String>> labels) {}

    private List<Structure> structures() {
        List<Structure> out = new ArrayList<>();
        if (snap.nodes.isEmpty()) return out;
        Map<String, Set<Long>> reach = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : snap.refs.entrySet()) {
            if (e.getValue() != FrameSnapshot.NULL && snap.nodes.containsKey(e.getValue())) reach.put(e.getKey(), reachable(e.getValue()));
        }
        Set<Long> drawn = new HashSet<>();
        // roots first: variables whose node no other variable can reach (head, root, dummy...)
        List<String> order = new ArrayList<>(reach.keySet());
        order.sort(Comparator.comparingInt(v -> {
            long id = snap.refs.get(v);
            int reachedBy = 0;
            for (Map.Entry<String, Set<Long>> other : reach.entrySet())
                if (!other.getKey().equals(v) && snap.refs.get(other.getKey()) != id && other.getValue().contains(id)) reachedBy++;
            return reachedBy;
        }));
        for (String var : order) {
            long id = snap.refs.get(var);
            if (drawn.contains(id)) continue;
            Set<Long> group = reach.get(var);
            drawn.addAll(group);
            Map<Long, List<String>> labels = new LinkedHashMap<>();
            for (Map.Entry<String, Long> e : snap.refs.entrySet())
                if (group.contains(e.getValue())) labels.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey());
            out.add(new Structure(id, isTree(snap.nodes.get(id)), labels));
        }
        return out;
    }

    private Set<Long> reachable(long from) {
        Set<Long> seen = new LinkedHashSet<>();
        ArrayDeque<Long> q = new ArrayDeque<>(List.of(from));
        while (!q.isEmpty()) {
            long id = q.poll();
            FrameSnapshot.Node node = snap.nodes.get(id);
            if (node == null || !seen.add(id)) continue;
            for (long t : node.links().values()) if (t != FrameSnapshot.NULL) q.add(t);
        }
        return seen;
    }

    private static boolean isTree(FrameSnapshot.Node node) {
        Set<String> keys = node.links().keySet();
        if (keys.contains("left") || keys.contains("right")) return true;
        if (keys.stream().anyMatch(k -> k.contains("["))) return true;
        long selfLinks = keys.stream().filter(k -> !k.equals("prev") && !k.equals("previous")).count();
        return selfLinks >= 2 && !keys.contains("next");
    }

    private Rectangle drawLinkedList(Graphics2D g, int x, int y, Structure s) {
        FrameSnapshot.Node first = snap.nodes.get(s.root());
        String nextKey = first.links().containsKey("next") ? "next" : first.links().keySet().stream()
                .filter(k -> !k.startsWith("prev")).findFirst().orElse("next");
        boolean doubly = first.links().containsKey("prev") || first.links().containsKey("previous");
        List<Long> chain = new ArrayList<>();
        Map<Long, Integer> position = new HashMap<>();
        long cur = s.root();
        int cycleTo = -1;
        while (cur != FrameSnapshot.NULL && snap.nodes.containsKey(cur) && chain.size() < 60) {
            if (position.containsKey(cur)) {
                cycleTo = position.get(cur);
                break;
            }
            position.put(cur, chain.size());
            chain.add(cur);
            cur = snap.nodes.get(cur).links().getOrDefault(nextKey, FrameSnapshot.NULL);
        }
        boolean endsInNull = cur == FrameSnapshot.NULL;
        String title = first.type() + "   linked list" + (doubly ? " (doubly)" : "") + ", " + chain.size() + " node" + (chain.size() == 1 ? "" : "s")
                + (cycleTo >= 0 ? "   ⟲ cycle!" : "");
        int labelsH = labelRows(s, chain) * JBUI.scale(18) + JBUI.scale(18);
        int top = header(g, x, y, title) + labelsH;

        FontMetrics fm = g.getFontMetrics(mono);
        int valueW = fm.stringWidth("000");
        for (long id : chain) valueW = Math.max(valueW, fm.stringWidth(snap.nodes.get(id).value()));
        int boxW = valueW + JBUI.scale(30);
        int gap = JBUI.scale(34);
        int bx = x + JBUI.scale(4);
        for (int i = 0; i < chain.size(); i++) {
            long id = chain.get(i);
            FrameSnapshot.Node node = snap.nodes.get(id);
            int nx = bx + i * (boxW + gap);
            Color changed = changedNode(node);
            g.setColor(changed != null ? CHANGED_FILL : FILL);
            g.fillRoundRect(nx, top, boxW, cellH, 8, 8);
            g.setColor(changed != null ? changed : BORDER);
            g.setStroke(new BasicStroke(changed != null ? 2f : 1f));
            g.drawRoundRect(nx, top, boxW, cellH, 8, 8);
            g.setStroke(new BasicStroke(1f));
            g.drawLine(nx + boxW - JBUI.scale(14), top, nx + boxW - JBUI.scale(14), top + cellH);
            g.setColor(UIUtil.getLabelForeground());
            g.setFont(mono);
            centered(g, node.value(), nx + (boxW - JBUI.scale(14)) / 2, top + cellH / 2);
            g.fillOval(nx + boxW - JBUI.scale(9), top + cellH / 2 - 2, 4, 4);
            if (i + 1 < chain.size()) {
                arrow(g, nx + boxW - JBUI.scale(5), top + cellH / 2, nx + boxW + gap, top + cellH / 2, EDGE);
                if (doubly) arrow(g, nx + boxW + gap, top + cellH / 2 + 6, nx + boxW, top + cellH / 2 + 6, MUTED);
            }
            drawNodeLabels(g, s.labels().get(id), nx + boxW / 2 - JBUI.scale(7), top);
        }
        int right = bx + chain.size() * (boxW + gap);
        int bottom = top + cellH;
        if (endsInNull) {
            int nx = bx + chain.size() * (boxW + gap) - gap;
            if (!chain.isEmpty()) arrow(g, nx - JBUI.scale(5), top + cellH / 2, nx + JBUI.scale(26), top + cellH / 2, EDGE);
            g.setColor(MUTED);
            g.setFont(monoSmall);
            g.drawString("null", nx + JBUI.scale(30), top + cellH / 2 + 4);
            right += JBUI.scale(40);
        } else if (cycleTo >= 0) {
            int fromX = bx + (chain.size() - 1) * (boxW + gap) + boxW - JBUI.scale(7);
            int toX = bx + cycleTo * (boxW + gap) + boxW / 2;
            Path2D path = new Path2D.Double();
            int base = top + cellH;
            path.moveTo(fromX, base);
            path.curveTo(fromX, base + JBUI.scale(34), toX, base + JBUI.scale(34), toX, base + 3);
            g.setColor(CHANGED);
            g.setStroke(new BasicStroke(1.6f));
            g.draw(path);
            g.setStroke(new BasicStroke(1f));
            arrowHead(g, toX, base + 3, toX, base + JBUI.scale(20), CHANGED);
            bottom += JBUI.scale(36);
        } else if (chain.size() >= 60) {
            g.setColor(MUTED);
            g.drawString("…", right, top + cellH / 2 + 4);
        }
        return new Rectangle(x, y, right - x, bottom - y + JBUI.scale(6));
    }

    private int labelRows(Structure s, List<Long> nodes) {
        int max = 0;
        for (long id : nodes) max = Math.max(max, s.labels().getOrDefault(id, List.of()).size());
        return max;
    }

    /** Variable names stacked above a node, each with a short arrow down to it. */
    private void drawNodeLabels(Graphics2D g, @Nullable List<String> names, int cx, int nodeTop) {
        if (names == null) return;
        g.setFont(label);
        FontMetrics fm = g.getFontMetrics();
        for (int k = 0; k < names.size(); k++) {
            String n = names.get(k);
            Color c = colors.apply(n);
            int ty = nodeTop - JBUI.scale(14) - k * JBUI.scale(18);
            g.setColor(c);
            g.drawString(n, cx - fm.stringWidth(n) / 2, ty);
            if (k == 0) arrow(g, cx, ty + 3, cx, nodeTop - 1, c);
        }
    }

    private Rectangle drawTree(Graphics2D g, int x, int y, Structure s) {
        FrameSnapshot.Node root = snap.nodes.get(s.root());
        boolean binary = root.links().containsKey("left") || root.links().containsKey("right")
                || root.links().keySet().stream().noneMatch(k -> k.contains("["));
        // layout: binary trees in-order (x) by depth (y); n-ary trees: leaves in order, parents centred over children
        Map<Long, double[]> pos = new LinkedHashMap<>();
        double[] next = {0};
        int[] maxDepth = {0};
        Set<Long> visiting = new HashSet<>();
        layout(s.root(), 0, binary, pos, next, maxDepth, visiting);
        int count = pos.size();
        String title = root.type() + "   " + (binary ? "binary tree" : "tree") + ", " + count + " node" + (count == 1 ? "" : "s")
                + (count >= FrameReader.MAX_NODES ? " (first " + FrameReader.MAX_NODES + ")" : "");
        int top = header(g, x, y, title) + JBUI.scale(30);
        List<String> values = new ArrayList<>();
        for (long id : pos.keySet()) values.add(snap.nodes.get(id).value());
        int r = nodeRadius(g, values);
        int colW = 2 * r + JBUI.scale(10);
        int levelH = 2 * r + JBUI.scale(28);
        int ox = x + r + JBUI.scale(4);
        Map<Long, Point> at = new HashMap<>();
        pos.forEach((id, p) -> at.put(id, new Point(ox + (int) (p[0] * colW), top + r + (int) p[1] * levelH)));

        // edges, and faint stubs for null children of binary nodes
        for (Map.Entry<Long, Point> e : at.entrySet()) {
            FrameSnapshot.Node node = snap.nodes.get(e.getKey());
            Point p = e.getValue();
            int k = 0;
            for (Map.Entry<String, Long> link : node.links().entrySet()) {
                if (link.getKey().startsWith("parent") || link.getKey().startsWith("prev")) continue;
                Point c = link.getValue() == FrameSnapshot.NULL ? null : at.get(link.getValue());
                if (c != null) {
                    g.setColor(EDGE);
                    g.setStroke(new BasicStroke(1.4f));
                    g.drawLine(p.x, p.y, c.x, c.y);
                    g.setStroke(new BasicStroke(1f));
                } else if (binary && link.getValue() == FrameSnapshot.NULL) {
                    int dx = link.getKey().equals("left") || (k == 0 && !link.getKey().equals("right")) ? -1 : 1;
                    int ex = p.x + dx * colW / 2, ey = p.y + levelH / 2;
                    g.setColor(withAlpha(MUTED, 90));
                    g.drawLine(p.x + dx * r / 2, p.y + r, ex, ey);
                    g.fillOval(ex - 2, ey - 2, 4, 4);
                }
                k++;
            }
        }
        for (Map.Entry<Long, Point> e : at.entrySet()) {
            FrameSnapshot.Node node = snap.nodes.get(e.getKey());
            Point p = e.getValue();
            circle(g, p.x, p.y, r, node.value(), changedNode(node));
            List<String> names = s.labels().get(e.getKey());
            if (names != null) {
                g.setFont(label);
                FontMetrics fm = g.getFontMetrics();
                String text = String.join(", ", names);
                Color c = colors.apply(names.get(0));
                int tw = fm.stringWidth(text);
                int lx = p.x - tw / 2, ly = p.y - r - JBUI.scale(8);
                g.setColor(withAlpha(c, 40));
                g.fillRoundRect(lx - 4, ly - fm.getAscent(), tw + 8, fm.getHeight(), 8, 8);
                g.setColor(c);
                g.drawString(text, lx, ly - 2);
                g.setStroke(new BasicStroke(2f));
                g.drawOval(p.x - r - 2, p.y - r - 2, 2 * r + 4, 2 * r + 4);
                g.setStroke(new BasicStroke(1f));
            }
        }
        int width = (int) Math.ceil(next[0]) * colW + 2 * r + JBUI.scale(20);
        int height = top - y + (maxDepth[0] + 1) * levelH;
        return new Rectangle(x, y, Math.max(width, g.getFontMetrics(label).stringWidth(title)), height);
    }

    /** Assigns each node (column, depth). Returns the node's column. */
    private double layout(long id, int depth, boolean binary, Map<Long, double[]> pos, double[] next, int[] maxDepth, Set<Long> visiting) {
        FrameSnapshot.Node node = snap.nodes.get(id);
        if (node == null || pos.containsKey(id) || !visiting.add(id) || depth > 40) return next[0];
        maxDepth[0] = Math.max(maxDepth[0], depth);
        double col;
        if (binary) {
            long left = node.links().getOrDefault("left", firstLink(node, 0));
            long right = node.links().getOrDefault("right", firstLink(node, 1));
            if (left != FrameSnapshot.NULL && snap.nodes.containsKey(left)) layout(left, depth + 1, true, pos, next, maxDepth, visiting);
            col = next[0]++;
            pos.put(id, new double[]{col, depth});
            if (right != FrameSnapshot.NULL && snap.nodes.containsKey(right)) layout(right, depth + 1, true, pos, next, maxDepth, visiting);
        } else {
            List<Double> childCols = new ArrayList<>();
            pos.put(id, new double[]{0, depth}); // placeholder so cycles stop here
            for (Map.Entry<String, Long> link : node.links().entrySet()) {
                if (link.getValue() == FrameSnapshot.NULL || !snap.nodes.containsKey(link.getValue()) || pos.containsKey(link.getValue())) continue;
                childCols.add(layout(link.getValue(), depth + 1, false, pos, next, maxDepth, visiting));
            }
            col = childCols.isEmpty() ? next[0]++ : (childCols.get(0) + childCols.get(childCols.size() - 1)) / 2;
            pos.put(id, new double[]{col, depth});
        }
        visiting.remove(id);
        return col;
    }

    private static long firstLink(FrameSnapshot.Node node, int which) {
        int k = 0;
        for (Map.Entry<String, Long> e : node.links().entrySet()) {
            if (e.getKey().startsWith("parent") || e.getKey().startsWith("prev")) continue;
            if (k++ == which) return e.getValue();
        }
        return FrameSnapshot.NULL;
    }

    private @Nullable Color changedNode(FrameSnapshot.Node node) {
        if (previous == null) return null;
        FrameSnapshot.Node before = previous.nodes.get(node.id());
        if (before == null) return previous.nodes.isEmpty() ? null : CHANGED;   // a new node
        if (!before.value().equals(node.value()) || !before.links().equals(node.links())) return CHANGED;
        return null;
    }

    // ------------------------------------------------------------------------------------------ maps / sets

    private Rectangle drawMap(Graphics2D g, int x, int y, FrameSnapshot.MapData map) {
        boolean set = map.entries().stream().allMatch(e -> e.value() == null);
        int top = header(g, x, y, map.name() + "   " + map.kind() + ", size " + map.size());
        FontMetrics fm = g.getFontMetrics(mono);
        int kw = fm.stringWidth("key"), vw = fm.stringWidth("value");
        for (FrameSnapshot.MapData.Entry e : map.entries()) {
            kw = Math.max(kw, fm.stringWidth(e.key()));
            if (e.value() != null) vw = Math.max(vw, fm.stringWidth(e.value()));
        }
        kw += JBUI.scale(20);
        vw += JBUI.scale(20);
        Map<String, String> before = new HashMap<>();
        FrameSnapshot.MapData prev = previous != null ? previous.maps.get(map.name()) : null;
        if (prev != null) for (FrameSnapshot.MapData.Entry e : prev.entries()) before.put(e.key(), e.value());
        int rowH = cellH - JBUI.scale(4);
        int w = set ? kw : kw + vw + JBUI.scale(24);
        if (map.entries().isEmpty()) {
            g.setColor(MUTED);
            g.setFont(monoSmall);
            g.drawString("(empty)", x + 4, top + rowH / 2 + 4);
            return new Rectangle(x, y, JBUI.scale(120), top + rowH - y);
        }
        for (int i = 0; i < map.entries().size(); i++) {
            FrameSnapshot.MapData.Entry e = map.entries().get(i);
            int ry = top + i * rowH;
            boolean added = prev != null && !before.containsKey(e.key());
            boolean changed = prev != null && before.containsKey(e.key()) && !Objects.equals(before.get(e.key()), e.value());
            g.setColor(added ? ADDED_FILL : changed ? CHANGED_FILL : FILL);
            g.fillRect(x + 4, ry, w, rowH);
            g.setColor(BORDER);
            g.drawRect(x + 4, ry, w, rowH);
            g.setColor(UIUtil.getLabelForeground());
            g.setFont(mono);
            centered(g, e.key(), x + 4 + kw / 2, ry + rowH / 2);
            if (!set) {
                g.setColor(MUTED);
                centered(g, "→", x + 4 + kw + JBUI.scale(12), ry + rowH / 2);
                g.setColor(changed ? CHANGED : UIUtil.getLabelForeground());
                centered(g, e.value(), x + 4 + kw + JBUI.scale(24) + vw / 2, ry + rowH / 2);
                if (changed) {
                    g.setFont(monoSmall);
                    g.setColor(MUTED);
                    g.drawString("was " + before.get(e.key()), x + w + JBUI.scale(12), ry + rowH / 2 + 4);
                }
            }
        }
        int h = top + map.entries().size() * rowH - y;
        if (map.size() > map.entries().size()) {
            g.setColor(MUTED);
            g.setFont(monoSmall);
            g.drawString("… " + (map.size() - map.entries().size()) + " more", x + 4, y + h + JBUI.scale(14));
            h += JBUI.scale(18);
        }
        return new Rectangle(x, y, w + JBUI.scale(120), h);
    }

    // ------------------------------------------------------------------------------------------ primitives

    /** Section title; returns the y where the content starts. */
    private int header(Graphics2D g, int x, int y, String text) {
        g.setFont(label);
        g.setColor(UIUtil.getLabelForeground());
        FontMetrics fm = g.getFontMetrics();
        g.drawString(text, x, y + fm.getAscent());
        return y + fm.getHeight() + JBUI.scale(8);
    }

    private int nodeRadius(Graphics2D g, List<String> values) {
        FontMetrics fm = g.getFontMetrics(mono);
        int w = fm.stringWidth("00");
        for (String v : values) w = Math.max(w, fm.stringWidth(v));
        return Math.max(JBUI.scale(16), w / 2 + JBUI.scale(8));
    }

    private void circle(Graphics2D g, int cx, int cy, int r, String text, @Nullable Color highlight) {
        g.setColor(UIUtil.getPanelBackground()); // opaque base so edges never show through
        g.fillOval(cx - r, cy - r, 2 * r, 2 * r);
        g.setColor(highlight != null ? CHANGED_FILL : FILL);
        g.fillOval(cx - r, cy - r, 2 * r, 2 * r);
        g.setColor(highlight != null ? highlight : BORDER);
        g.setStroke(new BasicStroke(highlight != null ? 2f : 1.2f));
        g.drawOval(cx - r, cy - r, 2 * r, 2 * r);
        g.setStroke(new BasicStroke(1f));
        g.setColor(UIUtil.getLabelForeground());
        g.setFont(mono);
        centered(g, text, cx, cy);
    }

    private void centered(Graphics2D g, String s, int cx, int cy) {
        FontMetrics fm = g.getFontMetrics();
        g.drawString(s, cx - fm.stringWidth(s) / 2, cy + (fm.getAscent() - fm.getDescent()) / 2);
    }

    /** A vertical arrow from (x, tailY) up to (x, headY), with a label next to its tail. */
    private void arrowUp(Graphics2D g, int x, int tailY, int headY, Color c, String text) {
        arrow(g, x, tailY, x, headY + 2, c);
        g.setFont(label);
        g.setColor(c);
        g.drawString(text, x + JBUI.scale(6), tailY + g.getFontMetrics().getAscent() / 2);
    }

    private void arrowRight(Graphics2D g, int x0, int x1, int y, Color c, String text) {
        g.setFont(label);
        int tw = g.getFontMetrics().stringWidth(text);
        g.setColor(c);
        g.drawString(text, x0, y + g.getFontMetrics().getAscent() / 2 - 1);
        arrow(g, x0 + tw + 4, y, x1, y, c);
    }

    private void arrow(Graphics2D g, int x0, int y0, int x1, int y1, Color c) {
        g.setColor(c);
        g.setStroke(new BasicStroke(1.6f));
        g.drawLine(x0, y0, x1, y1);
        g.setStroke(new BasicStroke(1f));
        arrowHead(g, x1, y1, x0, y0, c);
    }

    private void arrowHead(Graphics2D g, int tipX, int tipY, int fromX, int fromY, Color c) {
        double angle = Math.atan2(tipY - fromY, tipX - fromX);
        int len = JBUI.scale(8);
        Polygon head = new Polygon();
        head.addPoint(tipX, tipY);
        head.addPoint((int) (tipX - len * Math.cos(angle - 0.45)), (int) (tipY - len * Math.sin(angle - 0.45)));
        head.addPoint((int) (tipX - len * Math.cos(angle + 0.45)), (int) (tipY - len * Math.sin(angle + 0.45)));
        g.setColor(c);
        g.fillPolygon(head);
    }

    private static Color withAlpha(Color c, int alpha) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), alpha);
    }
}
