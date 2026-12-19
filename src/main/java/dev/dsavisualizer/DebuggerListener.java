package dev.dsavisualizer;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.xdebugger.XDebugProcess;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XDebuggerManagerListener;
import org.jetbrains.annotations.NotNull;

/** Attaches the live arrows (and, after Run with Arrows, a recording) to every debug session in the project. */
public final class DebuggerListener implements XDebuggerManagerListener {
    private final Project project;

    public DebuggerListener(Project project) {
        this.project = project;
    }

    @Override
    public void processStarted(@NotNull XDebugProcess debugProcess) {
        XDebugSession session = debugProcess.getSession();
        PointerArrowsService service = PointerArrowsService.getInstance(project);
        SessionWatcher watcher = new SessionWatcher(project, session);
        session.addSessionListener(watcher);
        service.register(watcher);

        if (service.startRecordingIfArmed(debugProcess) == null && !service.isArmed() && !service.hasActiveRecording()) {
            // A normal debug session: make sure no breakpoints from an interrupted recording are still around.
            ApplicationManager.getApplication().invokeLater(() -> BreakpointRecordingPlan.removeLeftovers(project),
                    o -> project.isDisposed());
        }
    }
}
