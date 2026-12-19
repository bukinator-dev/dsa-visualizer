package dev.dsavisualizer;

import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorCustomElementRenderer;
import com.intellij.openapi.editor.Inlay;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.ui.JBColor;
import org.jetbrains.annotations.NotNull;

import java.awt.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Draws, under a line of code:
 * <pre>
 *  arr  [1][1][0][1][0]
 *        0  1  2  3  4
 *        ↑        ↑
 *        │        └ rightPointer = 3 (was 2)
 *        └ leftPointer = 0
 * </pre>
 */
final class ArrowsRenderer implements EditorCustomElementRenderer {
    private static final Color CELL_BORDER = new JBColor(new Color(0x9AA0A6), new Color(0x6B6F75));
    private static final Color CELL_FILL = new JBColor(new Color(0xF7F8FA), new Color(0x2B2D30));
    private static final Color WINDOW_FILL = new JBColor(new Color(0x334C8BF5, true), new Color(0x334C8BF5, true));
    private static final Color CHANGED = new JBColor(new Color(0xD97706), new Color(0xF59E0B));
    private static final Color MUTED = new JBColor(new Color(0x8A8F98), new Color(0x8A8F98));

    private ArrayView view;

    ArrowsRenderer(ArrayView view) {
        this.view = view;
    }

    void setView(ArrayView view) {
        this.view = view;
    }

    /** Geometry shared by size calculation and painting. */
    private record Layout(Font font, Font small, FontMetrics fm, int lineH, int cellW, int cellH,
                          int labelW, int cellsX, boolean beforeSlot, int slots,
                          List<Placed> labels, int rows, int width, int height) {}

    private record Placed(ArrayView.Pointer p, int cx, int row, String text, int textW) {}

    private Layout layout(Editor editor) {
        Font font = editor.getColorsScheme().getFont(EditorFontType.PLAIN);
        Font bold = editor.getColorsScheme().getFont(EditorFontType.BOLD);
        Font small = font.deriveFont(font.getSize2D() * 0.8f);
        FontMetrics fm = editor.getContentComponent().getFontMetrics(font);
        FontMetrics fmBold = editor.getContentComponent().getFontMetrics(bold);
        int lineH = editor.getLineHeight();

        int cellW = fm.stringWidth("00");
        for (String v : view.values()) cellW = Math.max(cellW, fm.stringWidth(v));
        cellW = Math.max(cellW, fm.stringWidth(String.valueOf(view.values().size())));
        cellW += 12;
        int cellH = lineH + 4;

        int labelW = fm.stringWidth(view.name()) + 12;
        boolean beforeSlot = view.pointers().stream().anyMatch(p -> p.index() < 0);
        int cellsX = view.xStart() + labelW + (beforeSlot ? cellW : 0);
        int shown = view.values().size();
        boolean afterSlot = view.pointers().stream().anyMatch(p -> p.index() >= shown) || view.length() > shown;
        int slots = shown + (afterSlot ? 1 : 0);

        // Place labels right-to-left so a label never sits on top of another pointer's arrow line.
        List<ArrayView.Pointer> sorted = new ArrayList<>(view.pointers());
        sorted.sort(Comparator.comparingInt(ArrayView.Pointer::index).reversed()
                .thenComparing(ArrayView.Pointer::name));
        List<List<int[]>> rowsUsed = new ArrayList<>();
        List<Placed> placed = new ArrayList<>();
        int maxRight = cellsX + slots * cellW;
        for (ArrayView.Pointer p : sorted) {
            int cx = cellsX + Math.max(-1, Math.min(p.index(), slots - 1)) * cellW + cellW / 2;
            String text = p.name() + " = " + p.index()
                    + (p.previousIndex() != null && p.previousIndex() != p.index() ? "  (was " + p.previousIndex() + ")" : "");
            int textW = fmBold.stringWidth(text);
            int from = cx, to = cx + 10 + textW + 8;
            int row = 0;
            while (true) {
                if (row == rowsUsed.size()) rowsUsed.add(new ArrayList<>());
                boolean free = true;
                for (int[] r : rowsUsed.get(row)) if (from < r[1] && r[0] < to) { free = false; break; }
                if (free) break;
                row++;
            }
            rowsUsed.get(row).add(new int[]{from, to});
            placed.add(new Placed(p, cx, row, text, textW));
            maxRight = Math.max(maxRight, to);
        }
        int rows = rowsUsed.size();
        int height = 4 + cellH + lineH + (rows > 0 ? lineH / 2 + rows * lineH : 0) + 4;
        return new Layout(font, small, fm, lineH, cellW, cellH, labelW, cellsX, beforeSlot, slots,
                placed, rows, maxRight + 8, height);
    }

    @Override
    public int calcWidthInPixels(@NotNull Inlay inlay) {
        return Math.max(1, layout(inlay.getEditor()).width());
    }

    @Override
    public int calcHeightInPixels(@NotNull Inlay inlay) {
        return layout(inlay.getEditor()).height();
    }

    @Override
    public void paint(@NotNull Inlay inlay, @NotNull Graphics g0, @NotNull Rectangle r, @NotNull TextAttributes attrs) {
        Editor editor = inlay.getEditor();
        Layout l = layout(editor);
        Graphics2D g = (Graphics2D) g0.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int top = r.y + 4;
            int ascent = l.fm().getAscent();
            int textDy = (l.cellH() - l.fm().getHeight()) / 2 + ascent;
            Color fg = editor.getColorsScheme().getDefaultForeground();

            // Name of the array.
            g.setFont(l.font());
            g.setColor(MUTED);
            g.drawString(view.name(), view.xStart(), top + textDy);

            // Window between the outermost pointers.
            int shown = view.values().size();
            if (view.pointers().size() >= 2 && shown > 0) {
                int lo = view.pointers().stream().mapToInt(ArrayView.Pointer::index).min().orElse(0);
                int hi = view.pointers().stream().mapToInt(ArrayView.Pointer::index).max().orElse(0);
                lo = Math.max(lo, 0);
                hi = Math.min(hi, shown - 1);
                if (lo <= hi) {
                    g.setColor(WINDOW_FILL);
                    g.fillRect(l.cellsX() + lo * l.cellW(), top - 2, (hi - lo + 1) * l.cellW(), l.cellH() + 4);
                }
            }

            // Optional empty slot for index -1.
            if (l.beforeSlot()) {
                g.setColor(MUTED);
                g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{3f, 3f}, 0f));
                g.drawRect(l.cellsX() - l.cellW(), top, l.cellW(), l.cellH());
                g.setStroke(new BasicStroke(1f));
                g.setFont(l.small());
                drawCentered(g, "-1", l.cellsX() - l.cellW() / 2, top + l.cellH() + l.lineH() - 4);
            }

            // Cells.
            for (int i = 0; i < shown; i++) {
                int x = l.cellsX() + i * l.cellW();
                boolean changed = view.changedCells().contains(i);
                g.setColor(CELL_FILL);
                g.fillRect(x + 1, top + 1, l.cellW() - 1, l.cellH() - 1);
                g.setColor(changed ? CHANGED : CELL_BORDER);
                g.setStroke(new BasicStroke(changed ? 2f : 1f));
                g.drawRect(x, top, l.cellW(), l.cellH());
                g.setStroke(new BasicStroke(1f));
                g.setFont(l.font());
                g.setColor(changed ? CHANGED : fg);
                drawCentered(g, view.values().get(i), x + l.cellW() / 2, top + textDy);
                g.setFont(l.small());
                g.setColor(MUTED);
                drawCentered(g, String.valueOf(i), x + l.cellW() / 2, top + l.cellH() + l.lineH() - 4);
            }
            if (view.length() > shown) {
                g.setFont(l.font());
                g.setColor(MUTED);
                drawCentered(g, "…", l.cellsX() + shown * l.cellW() + l.cellW() / 2, top + textDy);
            } else if (l.slots() > shown) {
                g.setColor(MUTED);
                g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{3f, 3f}, 0f));
                g.drawRect(l.cellsX() + shown * l.cellW(), top, l.cellW(), l.cellH());
                g.setStroke(new BasicStroke(1f));
                g.setFont(l.small());
                drawCentered(g, String.valueOf(shown), l.cellsX() + shown * l.cellW() + l.cellW() / 2,
                        top + l.cellH() + l.lineH() - 4);
            }

            // Arrows and labels.
            int arrowTop = top + l.cellH() + l.lineH() - 2;   // just under the index numbers
            int rowsTop = arrowTop + l.lineH() / 2;
            Font bold = editor.getColorsScheme().getFont(EditorFontType.BOLD);
            for (Placed p : l.labels()) {
                int rowMid = rowsTop + p.row() * l.lineH() + l.lineH() / 2;
                g.setColor(p.p().color());
                g.setStroke(new BasicStroke(1.6f));
                g.drawLine(p.cx(), arrowTop + 2, p.cx(), rowMid);
                g.drawLine(p.cx(), rowMid, p.cx() + 7, rowMid);
                Polygon head = new Polygon();
                head.addPoint(p.cx(), arrowTop - 3);
                head.addPoint(p.cx() - 4, arrowTop + 4);
                head.addPoint(p.cx() + 4, arrowTop + 4);
                g.fillPolygon(head);
                g.setFont(bold);
                g.drawString(p.text(), p.cx() + 10, rowMid - l.fm().getHeight() / 2 + ascent);
            }
        } finally {
            g.dispose();
        }
    }

    private static void drawCentered(Graphics2D g, String s, int cx, int baseline) {
        g.drawString(s, cx - g.getFontMetrics().stringWidth(s) / 2, baseline);
    }
}
