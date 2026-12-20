package dev.dsavisualizer;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XDebugSessionListener;
import com.intellij.xdebugger.XSourcePosition;
import com.intellij.xdebugger.frame.XStackFrame;

/**
 * Records a run through the XDebugger API: at every pause in the recorded file it reads the frame and resumes
 * right away. Used with {@link BreakpointRecordingPlan}'s per-line breakpoints. Any other pause (one of the user's
 * breakpoints elsewhere, an exception breakpoint) is resumed too, so the run goes straight through.
 */
final class XRecording extends Recording implements XDebugSessionListener {
    private static final Logger LOG = Logger.getInstance(XRecording.class);
    private static final long READ_TIMEOUT_MS = 3000;

    private final Project project;
    private final XDebugSession session;
    private final BreakpointRecordingPlan plan;
    private volatile boolean stopped;

    XRecording(Project project, XDebugSession session, BreakpointRecordingPlan plan) {
        super(plan.file(), BreakpointRecordingPlan.MAX_STEPS);
        this.project = project;
        this.session = session;
        this.plan = plan;
        session.addSessionListener(this);
    }

    @Override
    public void sessionPaused() {
        ApplicationManager.getApplication().executeOnPooledThread(this::recordAndResume);
    }

    private void recordAndResume() {
        try {
            if (stopped || hitLimit) return;
            XStackFrame frame = session.getCurrentStackFrame();
            XSourcePosition position = session.getCurrentPosition();
            if (frame != null && position != null && file.equals(position.getFile())) {
                FrameSnapshot snap = XValueFrameReader.read(frame, READ_TIMEOUT_MS);
                snap.methodKey = XFrames.methodKey(project, position, XFrames.depth(session, READ_TIMEOUT_MS));
                if (!add(new Step(position.getLine(), snap))) {
                    LOG.info("Recording hit " + maxSteps + " steps; letting the program finish");
                    ApplicationManager.getApplication().invokeLater(plan::release);
                }
            }
        } catch (Throwable t) {
            LOG.debug("Could not record step", t);
        } finally {
            if (!stopped && session.isSuspended()) session.resume();
        }
    }

    @Override
    public void sessionStopped() {
        stopped = true;
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!steps.isEmpty()) plan.release();
            PointerArrowsService.getInstance(project).recordingFinished(this);
        }, o -> project.isDisposed());
    }
}
