package dev.dsavisualizer;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.openapi.editor.markup.HighlighterLayer;
import com.intellij.openapi.editor.markup.RangeHighlighter;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.ui.ColoredTableCellRenderer;
import com.intellij.ui.JBColor;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import com.intellij.xdebugger.ui.DebuggerColors;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.*;
import java.util.List;

/**
 * The "DSA Visualizer" tool window: scrub through a recorded run.
 * <pre>
 *  [⏮ ◀ Back ▶ Play Step ▶ ⏭ Clear]  Step 12 / 50 · line 27 · dfs()
 *  [==========o==========================================]
 *  27:  while (right < nums.length) {
 *  ┌ structures (arrays, grids, lists, trees, maps) ┐┌ variables ┐
 *  │                                                ││ call stack│
 * </pre>
 */
final class ReplayPanel extends JPanel implements Disposable {
    private static final Color CHANGED = new JBColor(new Color(0xD97706), new Color(0xF59E0B));

    private final Project project;
    private final ArrowsPresenter presenter;
    private final JSlider slider = new JSlider(0, 0, 0);
    private final JBLabel status = new JBLabel("No recording yet");
    private final JBLabel codeLine = new JBLabel(" ");
    private final JButton playButton = new JButton("▶ Play");
    private final javax.swing.Timer timer;
    private final StructuresCanvas canvas = new StructuresCanvas();
    private final VariablesModel variables = new VariablesModel();
    private final DefaultListModel<String> stackModel = new DefaultListModel<>();
    private final JBLabel stackTitle = new JBLabel("Call stack");

    private Recording trace;
    private int[] previousInSameCall = new int[0];
    private RangeHighlighter currentLine;
    private Editor currentEditor;

    ReplayPanel(Project project) {
        super(new BorderLayout());
        this.project = project;
        this.presenter = new ArrowsPresenter(project);

        JButton first = new JButton("⏮");
        JButton prev = new JButton("◀ Back");
        JButton next = new JButton("Step ▶");
        JButton last = new JButton("⏭");
        JButton clear = new JButton("Clear");
        first.setToolTipText("First step");
        last.setToolTipText("Last step");
        clear.setToolTipText("Remove the arrows and highlight from the editor");

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        for (JButton b : new JButton[]{first, prev, playButton, next, last, clear}) buttons.add(b);
        buttons.add(Box.createHorizontalStrut(JBUI.scale(8)));
        buttons.add(status);

        timer = new javax.swing.Timer(450, e -> {
            if (trace == null || slider.getValue() >= slider.getMaximum()) stopPlaying();
            else slider.setValue(slider.getValue() + 1);
        });

        first.addActionListener(e -> slider.setValue(0));
        last.addActionListener(e -> slider.setValue(slider.getMaximum()));
        prev.addActionListener(e -> slider.setValue(slider.getValue() - 1));
        next.addActionListener(e -> slider.setValue(slider.getValue() + 1));
        playButton.addActionListener(e -> {
            if (timer.isRunning()) stopPlaying();
            else if (trace != null) {
                if (slider.getValue() >= slider.getMaximum()) slider.setValue(0);
                timer.start();
                playButton.setText("⏸ Pause");
            }
        });
        clear.addActionListener(e -> clearEditor());
        slider.addChangeListener(e -> showStep(slider.getValue()));
        slider.setToolTipText("Drag, or click here and use the arrow keys");

        Font mono = EditorColorsManager.getInstance().getGlobalScheme().getFont(EditorFontType.PLAIN);
        codeLine.setFont(mono);
        codeLine.setBorder(JBUI.Borders.empty(0, 8, 4, 8));

        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        for (JComponent c : new JComponent[]{buttons, slider, codeLine}) {
            c.setAlignmentX(LEFT_ALIGNMENT);
            north.add(c);
        }
        north.setBorder(JBUI.Borders.empty(6, 8, 0, 8));

        // right: variables (changed ones in orange, "was …") over the call stack
        JBTable table = new JBTable(variables);
        table.setShowGrid(false);
        table.setStriped(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(JBUI.scale(90));
        table.getColumnModel().getColumn(1).setPreferredWidth(JBUI.scale(160));
        table.setDefaultRenderer(Object.class, new ColoredTableCellRenderer() {
            @Override
            protected void customizeCellRenderer(JTable t, Object value, boolean selected, boolean hasFocus, int row, int column) {
                VariablesModel.Row r = variables.rows.get(row);
                if (column == 0) {
                    append(r.name(), r.changed() ? new SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, CHANGED)
                            : SimpleTextAttributes.REGULAR_ATTRIBUTES);
                } else {
                    append(r.value(), r.changed() ? new SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, CHANGED)
                            : SimpleTextAttributes.REGULAR_ATTRIBUTES);
                    if (r.was() != null) append("   was " + r.was(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
                }
            }
        });
        JPanel varsPanel = titled("Variables", new JBScrollPane(table));

        JBList<String> stackList = new JBList<>(stackModel);
        stackList.setEmptyText("No call stack recorded");
        JPanel stackPanel = new JPanel(new BorderLayout());
        stackTitle.setFont(stackTitle.getFont().deriveFont(Font.BOLD));
        stackTitle.setBorder(JBUI.Borders.empty(4, 6));
        stackPanel.add(stackTitle, BorderLayout.NORTH);
        stackPanel.add(new JBScrollPane(stackList), BorderLayout.CENTER);

        JBSplitter right = new JBSplitter(true, "dsa.visualizer.right", 0.65f);
        right.setFirstComponent(varsPanel);
        right.setSecondComponent(stackPanel);

        JBScrollPane canvasScroll = new JBScrollPane(canvas);
        canvasScroll.getVerticalScrollBar().setUnitIncrement(JBUI.scale(16));
        canvasScroll.getHorizontalScrollBar().setUnitIncrement(JBUI.scale(16));
        JBSplitter main = new JBSplitter(false, "dsa.visualizer.main", 0.7f);
        main.setFirstComponent(canvasScroll);
        main.setSecondComponent(right);

        add(north, BorderLayout.NORTH);
        add(main, BorderLayout.CENTER);
        setControlsEnabled(false, first, prev, next, last, clear);
        this.controls = new JButton[]{first, prev, next, last, clear};
    }

    private final JButton[] controls;

    private void setControlsEnabled(boolean on, JButton... buttons) {
        for (JButton b : buttons) b.setEnabled(on);
        playButton.setEnabled(on);
        slider.setEnabled(on);
    }

    private static JPanel titled(String title, JComponent content) {
        JPanel p = new JPanel(new BorderLayout());
        JBLabel l = new JBLabel(title);
        l.setFont(l.getFont().deriveFont(Font.BOLD));
        l.setBorder(JBUI.Borders.empty(4, 6));
        p.add(l, BorderLayout.NORTH);
        p.add(content, BorderLayout.CENTER);
        return p;
    }

    void load(Recording recorder) {
        stopPlaying();
        clearEditor();
        trace = recorder;
        List<Recording.Step> steps = recorder.steps;
        previousInSameCall = new int[steps.size()];
        Map<String, Integer> lastSeen = new HashMap<>();
        for (int i = 0; i < steps.size(); i++) {
            String key = steps.get(i).snapshot().methodKey;
            previousInSameCall[i] = lastSeen.getOrDefault(key, -1);
            lastSeen.put(key, i);
        }
        setControlsEnabled(!steps.isEmpty(), controls);
        slider.setMaximum(Math.max(0, steps.size() - 1));
        slider.setValue(0);
        showStep(0);
        slider.requestFocusInWindow();
    }

    private void showStep(int index) {
        if (trace == null || trace.steps.isEmpty()) return;
        index = Math.max(0, Math.min(index, trace.steps.size() - 1));
        Recording.Step step = trace.steps.get(index);
        int prevIndex = previousInSameCall[index];
        FrameSnapshot previous = prevIndex >= 0 ? trace.steps.get(prevIndex).snapshot() : null;

        String method = step.snapshot().methodKey;
        method = method.contains("(") ? method.substring(0, method.indexOf('(')) : method;
        status.setText("Step " + (index + 1) + " / " + trace.steps.size() + "   ·   line " + (step.line() + 1)
                + "   ·   " + method + "()" + (trace.hitLimit ? "   ·   stopped recording at " + trace.maxSteps + " steps" : ""));
        updateVariables(step.snapshot(), previous);
        updateStack(step.snapshot(), method);

        // Never move the caret or scroll: reuse the open editor, or open the file once where it was last viewed.
        Editor editor = EditorFinder.find(project, trace.file);
        if (editor == null) {
            FileEditorManager.getInstance(project).openFile(trace.file, false);
            editor = EditorFinder.find(project, trace.file);
        }
        if (editor == null) {
            canvas.show(step.snapshot(), previous, allSequences(step.snapshot()), presenter::colorFor, Map.of());
            return;
        }
        Document doc = editor.getDocument();
        if (step.line() < 0 || step.line() >= doc.getLineCount()) return;

        if (currentLine != null && currentLine.isValid()) currentLine.dispose();
        currentLine = editor.getMarkupModel().addLineHighlighter(
                DebuggerColors.EXECUTIONPOINT_ATTRIBUTES, step.line(), HighlighterLayer.SELECTION - 1);
        currentLine.setErrorStripeMarkColor(JBColor.BLUE); // find the line in the scrollbar if it's off-screen
        currentLine.setThinErrorStripeMark(false);
        currentLine.setErrorStripeTooltip("DSA Visualizer: current step");
        if (currentEditor != null && currentEditor != editor) presenter.clear();
        currentEditor = editor;

        int start = doc.getLineStartOffset(step.line());
        int end = doc.getLineEndOffset(step.line());
        CharSequence text = doc.getCharsSequence();
        int offset = start;
        while (offset < end && Character.isWhitespace(text.charAt(offset))) offset++;
        codeLine.setText((step.line() + 1) + ":   " + text.subSequence(offset, end).toString().stripTrailing());

        presenter.present(editor, step.snapshot(), step.line(), offset, previous);

        // the panel shows every structure of the method, with the same pointer colours as the editor
        int off = offset;
        CodeAnalysis code = ReadAction.compute(() -> CodeAnalysis.forDocument(project, doc, off, step.line()));
        Map<String, List<ArrayView.Pointer>> pointers = new LinkedHashMap<>();
        for (FrameSnapshot.ArrayData data : step.snapshot().arrays.values()) {
            boolean used = code.referenced.isEmpty() || code.referenced.contains(data.name());
            if (!used) continue;
            pointers.put(data.name(), ArrowsPresenter.pointersFor(data, step.snapshot(), previous, code, presenter::colorFor));
        }
        canvas.show(step.snapshot(), previous, pointers, presenter::colorFor, code.indexVars);
    }

    private static Map<String, List<ArrayView.Pointer>> allSequences(FrameSnapshot snap) {
        Map<String, List<ArrayView.Pointer>> m = new LinkedHashMap<>();
        for (String name : snap.arrays.keySet()) m.put(name, List.of());
        return m;
    }

    private void updateVariables(FrameSnapshot snap, FrameSnapshot previous) {
        List<VariablesModel.Row> rows = new ArrayList<>();
        Map<String, String> values = new LinkedHashMap<>(snap.scalars);
        for (Map.Entry<String, Integer> e : snap.ints.entrySet()) values.putIfAbsent(e.getKey(), String.valueOf(e.getValue()));
        for (Map.Entry<String, String> e : values.entrySet()) {
            String value = e.getValue();
            Long node = snap.refs.get(e.getKey());
            if (node != null && node != FrameSnapshot.NULL && snap.nodes.containsKey(node)) {
                FrameSnapshot.Node n = snap.nodes.get(node);
                value = n.type() + "(" + n.value() + ")";
            }
            String was = null;
            if (previous != null) {
                String before = previous.scalars.containsKey(e.getKey()) ? previous.scalars.get(e.getKey())
                        : previous.ints.containsKey(e.getKey()) ? String.valueOf(previous.ints.get(e.getKey())) : null;
                Long prevNode = previous.refs.get(e.getKey());
                if (prevNode != null && prevNode != FrameSnapshot.NULL && previous.nodes.containsKey(prevNode)) {
                    FrameSnapshot.Node n = previous.nodes.get(prevNode);
                    before = n.type() + "(" + n.value() + ")";
                }
                boolean sameNode = Objects.equals(prevNode, node);
                if (before != null && (!before.equals(value) || !sameNode)) was = before;
                if (before == null && !previous.scalars.isEmpty()) was = "—";
            }
            rows.add(new VariablesModel.Row(e.getKey(), value, was, was != null));
        }
        variables.set(rows);
    }

    private void updateStack(FrameSnapshot snap, String method) {
        stackModel.clear();
        List<String> stack = snap.callStack.isEmpty() ? List.of(method) : snap.callStack;
        for (int i = 0; i < stack.size(); i++) stackModel.addElement((i == 0 ? "▶ " : "   ") + stack.get(i) + "()");
        long recursion = stack.stream().filter(m -> m.equals(stack.get(0))).count();
        stackTitle.setText("Call stack   ·   depth " + stack.size() + (recursion > 1 ? "   ·   recursion depth " + recursion : ""));
    }

    private void stopPlaying() {
        timer.stop();
        playButton.setText("▶ Play");
    }

    private void clearEditor() {
        presenter.clear();
        if (currentLine != null && currentLine.isValid()) currentLine.dispose();
        currentLine = null;
    }

    @Override
    public void dispose() {
        stopPlaying();
        clearEditor();
    }

    /** Name | Value, with changed values marked. */
    private static final class VariablesModel extends AbstractTableModel {
        record Row(String name, String value, String was, boolean changed) {}

        List<Row> rows = List.of();

        void set(List<Row> rows) {
            this.rows = rows;
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return 2;
        }

        @Override
        public String getColumnName(int column) {
            return column == 0 ? "Name" : "Value";
        }

        @Override
        public Object getValueAt(int row, int column) {
            Row r = rows.get(row);
            return column == 0 ? r.name() : r.value();
        }
    }
}
