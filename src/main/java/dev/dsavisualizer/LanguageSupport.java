package dev.dsavisualizer;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.frame.XStackFrame;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;

/**
 * Optional, faster or more precise handling for one family of languages (e.g. Java/Kotlin through JDI).
 * Everything here has a language-neutral fallback in the core plugin:
 * <ul>
 *   <li>code analysis → {@link CodeAnalysis#fromText} (regex over the enclosing function),</li>
 *   <li>frame reading → {@link XValueFrameReader} (the debugger's own Variables tree),</li>
 *   <li>recording → {@link BreakpointRecordingPlan} (a silent breakpoint on every line of the file).</li>
 * </ul>
 */
public interface LanguageSupport {
    ExtensionPointName<LanguageSupport> EP = ExtensionPointName.create("dev.dsavisualizer.languageSupport");

    /** PSI-based analysis of the code around {@code offset}, or null to use the text heuristics. Read action. */
    default @Nullable CodeAnalysis analyze(Project project, Document document, PsiFile file, int offset, int line) {
        return null;
    }

    /** Reads a paused frame with a native API, or null to read it through XValues. */
    default @Nullable CompletableFuture<FrameSnapshot> readFrame(XDebugSession session, XStackFrame frame) {
        return null;
    }

    /** How to record a Run with Arrows of this file, or null to let another support (or the generic one) do it. */
    default @Nullable RecordingPlan planRecording(Project project, VirtualFile file) {
        return null;
    }
}
