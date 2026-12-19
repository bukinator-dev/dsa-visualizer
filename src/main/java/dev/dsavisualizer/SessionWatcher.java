package dev.dsavisualizer;

import com.intellij.debugger.engine.DebugProcessImpl;
import com.intellij.debugger.engine.JavaDebugProcess;
import com.intellij.debugger.engine.JavaStackFrame;
import com.intellij.debugger.engine.events.DebuggerCommandImpl;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XDebugSessionListener;
import com.intellij.xdebugger.XSourcePosition;
import com.intellij.xdebugger.frame.XStackFrame;

/** Follows one debug session: on every pause it reads the frame and redraws the arrows. */
final class SessionWatcher implements XDebugSessionListener {
    private static final Logger LOG = Logger.getInstance(SessionWatcher.class);

    private final Project project;
    private final XDebugSession session;
    private final ArrowsPresenter presenter;

    // EDT-only state
    private FrameSnapshot previous;
    private String previousFrameKey = "";

    SessionWatcher(Project project, XDebugSession session) {
        this.project = project;
        this.session = session;
        this.presenter = new ArrowsPresenter(project);
    }

    @Override
    public void sessionPaused() {
        refresh();
    }

    @Override
    public void stackFrameChanged() {
        refresh();
    }

    @Override
    public void sessionStopped() {
        ApplicationManager.getApplication().invokeLater(() -> {
            presenter.clear();
            PointerArrowsService.getInstance(project).unregister(this);
        });
    }

    void refresh() {
        if (!PointerArrowsSettings.isEnabled()) {
            ApplicationManager.getApplication().invokeLater(presenter::clear);
            return;
        }
        XStackFrame frame = session.getCurrentStackFrame();
        XSourcePosition position = frame != null ? frame.getSourcePosition() : null;
        if (!(frame instanceof JavaStackFrame javaFrame) || position == null
                || !(session.getDebugProcess() instanceof JavaDebugProcess javaProcess)) {
            ApplicationManager.getApplication().invokeLater(presenter::clear);
            return;
        }
        DebugProcessImpl process = javaProcess.getDebuggerSession().getProcess();
        process.getManagerThread().schedule(new DebuggerCommandImpl() {
            @Override
            protected void action() {
                FrameSnapshot snapshot;
                try {
                    snapshot = FrameReader.read(javaFrame.getStackFrameProxy());
                } catch (Exception e) {
                    LOG.debug("Could not read frame", e);
                    return;
                }
                ApplicationManager.getApplication().invokeLater(() -> show(snapshot, position),
                        o -> project.isDisposed());
            }
        });
    }

    private void show(FrameSnapshot snap, XSourcePosition position) {
        Editor editor = EditorFinder.find(project, position.getFile());
        if (editor == null) {
            presenter.clear();
            return;
        }
        String frameKey = position.getFile().getPath() + "#" + snap.methodKey;
        boolean sameFrame = frameKey.equals(previousFrameKey);
        presenter.present(editor, snap, position.getLine(), position.getOffset(), sameFrame ? previous : null);
        previous = snap;
        previousFrameKey = frameKey;
    }
}
