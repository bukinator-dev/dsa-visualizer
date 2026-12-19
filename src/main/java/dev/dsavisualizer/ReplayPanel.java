package dev.dsavisualizer;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.markup.HighlighterLayer;
import com.intellij.openapi.editor.markup.RangeHighlighter;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import com.intellij.xdebugger.ui.DebuggerColors;

import javax.swing.*;
import java.awt.*;
import java.util.*;
import java.util.List;

/** The "DSA Visualizer" tool window: scrub through a recorded run. */
final class ReplayPanel extends JPanel implements Disposable {
    private final Project project;
    private final ArrowsPresenter presenter;
    private final JSlider slider = new JSlider(0, 0, 0);
    private final JBLabel status = new JBLabel("Use Run with Arrows (editor right-click menu or Tools menu) to record a run.");
    private final JButton playButton = new JButton("▶ Play");
    private final javax.swing.Timer timer;

    private Recording trace;
    private int[] previousInSameCall = new int[0];
    private RangeHighlighter currentLine;
    private Editor currentEditor;

    ReplayPanel(Project project) {
        super(new BorderLayout());
        this.project = project;
        this.presenter = new ArrowsPresenter(project);
        setBorder(JBUI.Borders.empty(6, 8));

        JButton first = new JButton("⏮");
        JButton prev = new JButton("◀ Back");
        JButton next = new JButton("Step ▶");
        JButton last = new JButton("⏭");
        JButton clear = new JButton("Clear");
        first.setToolTipText("First step");
        last.setToolTipText("Last step");
        clear.setToolTipText("Remove the arrows from the editor");

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        for (JButton b : new JButton[]{first, prev, playButton, next, last, clear}) buttons.add(b);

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

        add(buttons, BorderLayout.NORTH);
        add(slider, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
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
        slider.setMaximum(Math.max(0, steps.size() - 1));
        slider.setValue(0);
        showStep(0);
        slider.requestFocusInWindow();
    }

    private void showStep(int index) {
        if (trace == null || trace.steps.isEmpty()) return;
        index = Math.max(0, Math.min(index, trace.steps.size() - 1));
        Recording.Step step = trace.steps.get(index);
        // Never move the caret or scroll: reuse the open editor, or open the file once where it was last viewed.
        Editor editor = EditorFinder.find(project, trace.file);
        if (editor == null) {
            FileEditorManager.getInstance(project).openFile(trace.file, false);
            editor = EditorFinder.find(project, trace.file);
        }
        if (editor == null) return;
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

        int prev = previousInSameCall[index];
        presenter.present(editor, step.snapshot(), step.line(), offset,
                prev >= 0 ? trace.steps.get(prev).snapshot() : null);

        String method = step.snapshot().methodKey;
        method = method.contains("(") ? method.substring(0, method.indexOf('(')) : method;
        status.setText("Step " + (index + 1) + " / " + trace.steps.size() + "   ·   line " + (step.line() + 1)
                + "   ·   " + method + "()" + (trace.hitLimit ? "   ·   stopped recording at " + trace.maxSteps + " steps" : ""));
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
}
