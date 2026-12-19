package dev.dsavisualizer;

import com.intellij.debugger.engine.DebugProcess;
import com.intellij.debugger.engine.DebugProcessImpl;
import com.intellij.debugger.engine.DebugProcessListener;
import com.intellij.debugger.engine.JavaDebugProcess;
import com.intellij.debugger.engine.JavaStackFrame;
import com.intellij.debugger.engine.events.DebuggerCommandImpl;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.xdebugger.XDebugProcess;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XDebugSessionListener;
import com.intellij.xdebugger.frame.XStackFrame;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Java and Kotlin (any JVM language with line numbers): JDI is much faster than the generic XValue path and can
 * record with non-suspending breakpoints, so the program never visibly stops. Loaded only when the Java plugin is.
 */
public final class JavaLanguageSupport implements LanguageSupport {
    private static final Logger LOG = Logger.getInstance(JavaLanguageSupport.class);

    @Override
    public @Nullable CodeAnalysis analyze(Project project, Document document, PsiFile file, int offset, int line) {
        return file instanceof PsiJavaFile ? JavaCodeAnalysis.analyze(document, file, offset, line) : null; // Kotlin: text heuristics
    }

    @Override
    public @Nullable CompletableFuture<FrameSnapshot> readFrame(XDebugSession session, XStackFrame frame) {
        if (!(frame instanceof JavaStackFrame javaFrame) || !(session.getDebugProcess() instanceof JavaDebugProcess javaProcess))
            return null;
        CompletableFuture<FrameSnapshot> result = new CompletableFuture<>();
        DebugProcessImpl process = javaProcess.getDebuggerSession().getProcess();
        process.getManagerThread().schedule(new DebuggerCommandImpl() {
            @Override
            protected void action() {
                try {
                    result.complete(FrameReader.read(javaFrame.getStackFrameProxy()));
                } catch (Exception e) {
                    result.completeExceptionally(e);
                }
            }

            @Override
            protected void commandCancelled() {
                result.cancel(false);
            }
        });
        return result;
    }

    @Override
    public @Nullable RecordingPlan planRecording(Project project, VirtualFile file) {
        List<String> classes = JavaClasses.inFile(project, file);
        return classes.isEmpty() ? null : new JvmPlan(project, file, classes);
    }

    /** Silent JDI breakpoints on every line of the file's classes (see {@link Recorder}). */
    private record JvmPlan(Project project, VirtualFile file, List<String> classes) implements RecordingPlan {
        @Override
        public @Nullable Recording attach(XDebugProcess debugProcess) {
            if (!(debugProcess instanceof JavaDebugProcess javaProcess)) return null;
            XDebugSession session = debugProcess.getSession();
            Recorder recorder = new Recorder(file, classes);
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
                    ApplicationManager.getApplication().invokeLater(
                            () -> PointerArrowsService.getInstance(project).recordingFinished(recorder),
                            o -> project.isDisposed());
                }
            });
            return recorder;
        }

        private static void setMuted(XDebugSession session, boolean muted) {
            try {
                session.setBreakpointMuted(muted);
            } catch (RuntimeException e) {
                LOG.warn("Could not " + (muted ? "mute" : "unmute") + " breakpoints for the recording", e);
            }
        }
    }
}
