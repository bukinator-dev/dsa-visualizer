package dev.dsavisualizer;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.xdebugger.XDebugProcess;
import com.intellij.xdebugger.XDebuggerManager;
import com.intellij.xdebugger.XDebuggerUtil;
import com.intellij.xdebugger.breakpoints.XBreakpointManager;
import com.intellij.xdebugger.breakpoints.XBreakpointProperties;
import com.intellij.xdebugger.breakpoints.XLineBreakpoint;
import com.intellij.xdebugger.breakpoints.XLineBreakpointType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Language-neutral recording: puts a breakpoint on every line of the file where the language's debugger accepts
 * one, and lets {@link XRecording} take a snapshot and resume at each hit. Works with any XDebugger-based
 * debugger (Python, Go/Delve, Rust/LLDB, ...). The breakpoints are removed when the run ends.
 */
final class BreakpointRecordingPlan implements RecordingPlan {
    private static final Logger LOG = Logger.getInstance(BreakpointRecordingPlan.class);
    static final int MAX_STEPS = 3000;
    private static final int MAX_LINES = 3000;
    /** Breakpoints of an unfinished recording (IDE closed mid-run), so the next run can remove them. */
    private static final String LEFTOVERS_KEY = "dev.dsavisualizer.recordingBreakpoints";

    private final Project project;
    private final VirtualFile file;
    private final List<Integer> lines;
    private final List<XLineBreakpoint<?>> added = new ArrayList<>();

    private BreakpointRecordingPlan(Project project, VirtualFile file, List<Integer> lines) {
        this.project = project;
        this.file = file;
        this.lines = lines;
    }

    /** A plan for the file, or null if no debugger installed in this IDE can put a line breakpoint in it. Read action. */
    static @Nullable BreakpointRecordingPlan create(Project project, VirtualFile file) {
        List<Integer> lines = ReadAction.compute(() -> {
            Document doc = FileDocumentManager.getInstance().getDocument(file);
            List<Integer> result = new ArrayList<>();
            if (doc == null) return result;
            int count = Math.min(doc.getLineCount(), MAX_LINES);
            for (int line = 0; line < count; line++) {
                if (doc.getLineStartOffset(line) == doc.getLineEndOffset(line)) continue;
                if (typeFor(project, file, line) != null) result.add(line);
            }
            return result;
        });
        return lines.isEmpty() ? null : new BreakpointRecordingPlan(project, file, lines);
    }

    @Override
    public VirtualFile file() {
        return file;
    }

    @Override
    public void beforeRun() {
        removeLeftovers(project);
        XBreakpointManager manager = XDebuggerManager.getInstance(project).getBreakpointManager();
        List<String> keys = new ArrayList<>();
        WriteAction.run(() -> {
            for (int line : lines) {
                XLineBreakpointType<?> type = typeFor(project, file, line);
                if (type == null || !manager.findBreakpointsAtLine(type, file, line).isEmpty()) continue; // keep the user's own
                XLineBreakpoint<?> bp = add(manager, type, line);
                if (bp != null) {
                    added.add(bp);
                    keys.add(file.getUrl() + "|" + line);
                }
            }
        });
        PropertiesComponent.getInstance(project).setList(LEFTOVERS_KEY, keys);
        LOG.info("Recording " + file.getName() + ": " + added.size() + " silent breakpoints");
    }

    private <P extends XBreakpointProperties> XLineBreakpoint<P> add(XBreakpointManager manager, XLineBreakpointType<P> type, int line) {
        try {
            XLineBreakpoint<P> bp = manager.addLineBreakpoint(type, file.getUrl(), line, type.createBreakpointProperties(file, line), false);
            bp.setLogMessage(false);
            bp.setLogStack(false);
            return bp;
        } catch (RuntimeException e) {
            LOG.debug("Could not add a breakpoint at line " + line, e);
            return null;
        }
    }

    @Override
    public @Nullable Recording attach(XDebugProcess process) {
        return new XRecording(project, process.getSession(), this);
    }

    /** Removes our breakpoints (the session sees them go, so the program stops being interrupted). EDT. */
    @Override
    public void release() {
        if (added.isEmpty()) return;
        XBreakpointManager manager = XDebuggerManager.getInstance(project).getBreakpointManager();
        List<XLineBreakpoint<?>> toRemove = new ArrayList<>(added);
        added.clear();
        WriteAction.run(() -> {
            for (XLineBreakpoint<?> bp : toRemove) {
                try {
                    manager.removeBreakpoint(bp);
                } catch (RuntimeException e) {
                    LOG.debug("Could not remove breakpoint", e);
                }
            }
        });
        PropertiesComponent.getInstance(project).unsetValue(LEFTOVERS_KEY);
    }

    /** EDT. Removes breakpoints left by a recording that never finished (e.g. the IDE was closed mid-run). */
    static void removeLeftovers(Project project) {
        PropertiesComponent props = PropertiesComponent.getInstance(project);
        List<String> keys = props.getList(LEFTOVERS_KEY);
        if (keys == null || keys.isEmpty()) return;
        XBreakpointManager manager = XDebuggerManager.getInstance(project).getBreakpointManager();
        WriteAction.run(() -> {
            for (var bp : manager.getAllBreakpoints()) {
                if (bp instanceof XLineBreakpoint<?> line && keys.contains(line.getFileUrl() + "|" + line.getLine()))
                    manager.removeBreakpoint(bp);
            }
        });
        props.unsetValue(LEFTOVERS_KEY);
    }

    /** The line-breakpoint type of the language's debugger that accepts this line, preferring the highest priority. */
    private static @Nullable XLineBreakpointType<?> typeFor(Project project, VirtualFile file, int line) {
        XLineBreakpointType<?> best = null;
        for (XLineBreakpointType<?> type : XDebuggerUtil.getInstance().getLineBreakpointTypes()) {
            try {
                if (type.canPutAt(file, line, project) && (best == null || type.getPriority() > best.getPriority())) best = type;
            } catch (RuntimeException ignored) {
                // a type that cannot handle this file
            }
        }
        return best;
    }
}
