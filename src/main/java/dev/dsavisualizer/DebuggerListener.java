package dev.dsavisualizer;

import com.intellij.debugger.engine.DebugProcess;
import com.intellij.debugger.engine.DebugProcessImpl;
import com.intellij.debugger.engine.DebugProcessListener;
import com.intellij.debugger.engine.JavaDebugProcess;
import com.intellij.debugger.engine.events.DebuggerCommandImpl;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.xdebugger.XDebugProcess;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XDebugSessionListener;
import com.intellij.xdebugger.XDebuggerManagerListener;
import org.jetbrains.annotations.NotNull;

/** Attaches the live arrows (and, after Run with Arrows, a recorder) to every debug session in the project. */
public final class DebuggerListener implements XDebuggerManagerListener {
    private static final Logger LOG = Logger.getInstance(DebuggerListener.class);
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

        if (!(debugProcess instanceof JavaDebugProcess javaProcess)) return;
        Recorder recorder = service.takeRecorderIfArmed();
        if (recorder == null) return;
        LOG.info("Recording debug session '" + session.getSessionName() + "'");
        // The recording should run straight through: mute the user's own breakpoints for this run only.
        // (Deferred: the session is not fully initialized inside processStarted.)
        boolean wasMuted = session.areBreakpointsMuted();
        if (!wasMuted) ApplicationManager.getApplication().invokeLater(() -> setMuted(session, true));
        DebugProcessImpl process = javaProcess.getDebuggerSession().getProcess();
        process.addDebugProcessListener(new DebugProcessListener() {
            @Override
            public void processAttached(@NotNull DebugProcess p) {
                recorder.attach(process);
            }
        });
        if (process.isAttached()) {
            process.getManagerThread().schedule(new DebuggerCommandImpl() {
                @Override
                protected void action() {
                    recorder.attach(process);
                }
            });
        }
        session.addSessionListener(new XDebugSessionListener() {
            @Override
            public void sessionStopped() {
                if (!wasMuted) ApplicationManager.getApplication().invokeLater(() -> setMuted(session, false));
                ApplicationManager.getApplication().invokeLater(() -> service.recordingFinished(recorder),
                        o -> project.isDisposed());
            }
        });
    }

    private static void setMuted(XDebugSession session, boolean muted) {
        try {
            session.setBreakpointMuted(muted);
        } catch (RuntimeException e) {
            LOG.warn("Could not " + (muted ? "mute" : "unmute") + " breakpoints for the recording", e);
        }
    }
}
