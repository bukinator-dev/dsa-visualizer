package dev.dsavisualizer;

import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.xdebugger.XDebugProcess;
import org.jetbrains.annotations.Nullable;

/** What a pending "Run with Arrows" will record, and how. */
public interface RecordingPlan {
    VirtualFile file();

    /** EDT, just before the run configuration is started. */
    default void beforeRun() {}

    /**
     * A debug process started while this plan was armed. Start recording it, or return null if it is not the
     * program (e.g. a Gradle build JVM). Called from {@code processStarted}.
     */
    @Nullable Recording attach(XDebugProcess process);

    /** EDT. The plan was replaced or expired, or the recording finished: undo whatever {@link #beforeRun} did. */
    default void release() {}
}
