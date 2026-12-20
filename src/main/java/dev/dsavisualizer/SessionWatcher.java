package dev.dsavisualizer;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XDebugSessionListener;
import com.intellij.xdebugger.XSourcePosition;
import com.intellij.xdebugger.frame.XStackFrame;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

/** Follows one debug session: on every pause it reads the frame and redraws the arrows. Any XDebugger language. */
final class SessionWatcher implements XDebugSessionListener {
    private static final Logger LOG = Logger.getInstance(SessionWatcher.class);
    private static final long READ_TIMEOUT_MS = 5000;

    private final Project project;
    private final XDebugSession session;
    private final ArrowsPresenter presenter;
    /** Drops answers to older pauses that arrive after a newer one. */
    private final AtomicLong generation = new AtomicLong();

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
        long gen = generation.incrementAndGet();
        if (!PointerArrowsSettings.isEnabled() || PointerArrowsService.getInstance(project).isRecording(session)) {
            ApplicationManager.getApplication().invokeLater(presenter::clear);
            return;
        }
        XStackFrame frame = session.getCurrentStackFrame();
        XSourcePosition position = frame != null ? frame.getSourcePosition() : null;
        if (frame == null || position == null) {
            ApplicationManager.getApplication().invokeLater(presenter::clear);
            return;
        }
        CompletableFuture<FrameSnapshot> future = null;
        for (LanguageSupport support : LanguageSupport.EP.getExtensionList()) {
            future = support.readFrame(session, frame);
            if (future != null) break;
        }
        if (future == null) { // generic: read the Variables tree
            future = CompletableFuture.supplyAsync(() -> {
                FrameSnapshot snap = XValueFrameReader.read(frame, READ_TIMEOUT_MS);
                snap.methodKey = XFrames.methodKey(project, position, XFrames.depth(session, READ_TIMEOUT_MS));
                return snap;
            }, ApplicationManager.getApplication()::executeOnPooledThread);
        }
        future.whenComplete((snapshot, error) -> {
            if (error != null || snapshot == null) {
                LOG.debug("Could not read frame", error);
                return;
            }
            ApplicationManager.getApplication().invokeLater(() -> {
                if (generation.get() == gen) show(snapshot, position);
            }, o -> project.isDisposed());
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
