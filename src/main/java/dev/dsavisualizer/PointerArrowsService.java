package dev.dsavisualizer;

import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Project-wide state: live debug watchers, a pending "Run with Arrows" request, and the replay panel. */
@Service(Service.Level.PROJECT)
public final class PointerArrowsService {
    private static final Logger LOG = Logger.getInstance(PointerArrowsService.class);
    private static final long ARM_WINDOW_MS = 120_000;

    private final Project project;
    private final List<SessionWatcher> watchers = new CopyOnWriteArrayList<>();
    private volatile VirtualFile pendingFile;
    private volatile List<String> pendingClasses;
    private volatile long armedAt;
    private ReplayPanel replayPanel;

    public PointerArrowsService(Project project) {
        this.project = project;
    }

    static PointerArrowsService getInstance(Project project) {
        return project.getService(PointerArrowsService.class);
    }

    void register(SessionWatcher watcher) {
        watchers.add(watcher);
    }

    void unregister(SessionWatcher watcher) {
        watchers.remove(watcher);
    }

    void refreshAll() {
        for (SessionWatcher w : watchers) w.refresh(); // clears when disabled, redraws when enabled
    }

    void armRecording(VirtualFile file, List<String> classes) {
        pendingFile = file;
        pendingClasses = classes;
        armedAt = System.currentTimeMillis();
    }

    boolean isArmed() {
        return pendingFile != null && System.currentTimeMillis() - armedAt <= ARM_WINDOW_MS;
    }

    /** A recorder for a debug process that just started, if the user asked for Run with Arrows. */
    Recorder takeRecorderIfArmed() {
        VirtualFile file = pendingFile;
        if (file == null || System.currentTimeMillis() - armedAt > ARM_WINDOW_MS) return null;
        return new Recorder(file, pendingClasses);
    }

    /** EDT. */
    void recordingFinished(Recorder recorder) {
        LOG.info("Recording finished: " + recorder.steps.size() + " steps");
        if (recorder.steps.isEmpty()) return; // e.g. the Gradle build JVM, not the test JVM
        pendingFile = null;
        ToolWindow window = ToolWindowManager.getInstance(project).getToolWindow(ReplayToolWindowFactory.ID);
        if (window == null) return;
        window.activate(() -> {
            if (replayPanel != null) replayPanel.load(recorder);
        });
        if (recorder.hitLimit) notify("Recorded the first " + Recorder.MAX_STEPS + " steps only.", NotificationType.WARNING);
    }

    void setReplayPanel(ReplayPanel panel) {
        this.replayPanel = panel;
    }

    void notify(String text, NotificationType type) {
        NotificationGroupManager.getInstance().getNotificationGroup("DSA Visualizer")
                .createNotification(text, type).notify(project);
    }
}
