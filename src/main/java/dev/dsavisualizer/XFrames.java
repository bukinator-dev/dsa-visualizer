package dev.dsavisualizer;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiManager;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XSourcePosition;
import com.intellij.xdebugger.frame.XExecutionStack;
import com.intellij.xdebugger.frame.XStackFrame;
import com.intellij.xdebugger.frame.XSuspendContext;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Small helpers over the XDebugger stack API. Background threads only. */
final class XFrames {
    private XFrames() {}

    /** Number of frames on the active stack, or -1 if the debugger does not answer in time. */
    static int depth(XDebugSession session, long timeoutMs) {
        XSuspendContext context = session.getSuspendContext();
        XExecutionStack stack = context != null ? context.getActiveExecutionStack() : null;
        if (stack == null) return -1;
        CompletableFuture<Integer> future = new CompletableFuture<>();
        AtomicInteger count = new AtomicInteger();
        try {
            stack.computeStackFrames(0, new XExecutionStack.XStackFrameContainer() {
                @Override
                public void addStackFrames(@NotNull List<? extends XStackFrame> frames, boolean last) {
                    count.addAndGet(frames.size());
                    if (last) future.complete(count.get());
                }

                @Override public void errorOccurred(@NotNull String errorMessage) { future.complete(-1); }
                @Override public boolean isObsolete() { return future.isDone(); }
            });
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            return -1;
        }
    }

    /** "name()#depth", the same shape the JDI reader uses ("name(sig)#depth"), so replay can group steps by call. */
    static String methodKey(Project project, XSourcePosition position, int depth) {
        String name = ReadAction.compute(() -> {
            if (project.isDisposed() || !position.getFile().isValid()) return "";
            return CodeAnalysis.functionName(PsiManager.getInstance(project).findFile(position.getFile()), position.getOffset());
        });
        return (name.isEmpty() ? "<top level>" : name) + "()#" + depth;
    }
}
