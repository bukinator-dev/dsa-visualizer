package dev.dsavisualizer;

import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.xdebugger.XDebugProcess;
import com.intellij.xdebugger.XDebugSession;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Project-wide state: live debug watchers, a pending "Run with Arrows" request, and the replay panel. */
@Service(Service.Level.PROJECT)
public final class PointerArrowsService {
    private static final Logger LOG = Logger.getInstance(PointerArrowsService.class);
    private static final long ARM_WINDOW_MS = 120_000;

    private final Project project;
    private final List<SessionWatcher> watchers = new CopyOnWriteArrayList<>();
    /** Sessions a recording is driving: live arrows stay out of their way. */
    private final Set<XDebugSession> recordingSessions = ConcurrentHashMap.newKeySet();
    private final AtomicInteger activeRecordings = new AtomicInteger();
    private volatile RecordingPlan pendingPlan;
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

    boolean hasActiveRecording() {
        return activeRecordings.get() > 0;
    }

    boolean isRecording(XDebugSession session) {
        return recordingSessions.contains(session);
    }

    /** How to record this file: a language support's plan, else silent breakpoints on every line. Read action OK. */
    static @Nullable RecordingPlan planFor(Project project, @Nullable VirtualFile file) {
        if (file == null || !file.isValid()) return null;
        for (LanguageSupport support : LanguageSupport.EP.getExtensionList()) {
            RecordingPlan plan = support.planRecording(project, file);
            if (plan != null) return plan;
        }
        return BreakpointRecordingPlan.create(project, file);
    }

    /** EDT. Arms a Run with Arrows: the next debug process(es) to start within two minutes get recorded. */
    void armRecording(RecordingPlan plan) {
        RecordingPlan old = pendingPlan;
        if (old != null && old != plan) old.release();
        pendingPlan = plan;
        long at = armedAt = System.currentTimeMillis();
        plan.beforeRun();
        AppExecutorUtil.getAppScheduledExecutorService().schedule(() -> ApplicationManager.getApplication().invokeLater(() -> {
            // Nothing started (build failed, run cancelled...): drop the plan and its breakpoints.
            if (pendingPlan == plan && armedAt == at && activeRecordings.get() == 0) {
                pendingPlan = null;
                plan.release();
            }
        }, o -> project.isDisposed()), ARM_WINDOW_MS, TimeUnit.MILLISECONDS);
    }

    boolean isArmed() {
        return pendingPlan != null && System.currentTimeMillis() - armedAt <= ARM_WINDOW_MS;
    }

    /** A recording for a debug process that just started, if the user asked for Run with Arrows. */
    @Nullable Recording startRecordingIfArmed(XDebugProcess process) {
        RecordingPlan plan = pendingPlan;
        if (plan == null || !isArmed()) return null;
        Recording recording = plan.attach(process);
        if (recording != null) {
            activeRecordings.incrementAndGet();
            recordingSessions.add(process.getSession());
            LOG.info("Recording debug session '" + process.getSession().getSessionName() + "' of " + plan.file().getName());
        }
        return recording;
    }

    /** EDT. */
    void recordingFinished(Recording recording) {
        activeRecordings.decrementAndGet();
        recordingSessions.removeIf(XDebugSession::isStopped);
        LOG.info("Recording finished: " + recording.steps.size() + " steps");
        if (recording.steps.isEmpty()) { // e.g. the Gradle build JVM, not the test JVM
            if (!isArmed() && pendingPlan != null && activeRecordings.get() == 0) {
                pendingPlan.release();
                pendingPlan = null;
            }
            return;
        }
        if (pendingPlan != null) pendingPlan.release();
        pendingPlan = null;
        ToolWindow window = ToolWindowManager.getInstance(project).getToolWindow(ReplayToolWindowFactory.ID);
        if (window == null) return;
        window.activate(() -> {
            if (replayPanel != null) replayPanel.load(recording);
        });
        if (recording.hitLimit) notify("Recorded the first " + recording.maxSteps + " steps only.", NotificationType.WARNING);
    }

    void setReplayPanel(ReplayPanel panel) {
        this.replayPanel = panel;
    }

    void notify(String text, NotificationType type) {
        NotificationGroupManager.getInstance().getNotificationGroup("DSA Visualizer")
                .createNotification(text, type).notify(project);
    }
}
