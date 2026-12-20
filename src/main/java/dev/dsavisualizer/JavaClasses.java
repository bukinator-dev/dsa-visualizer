package dev.dsavisualizer;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

final class JavaClasses {
    private JavaClasses() {}

    /**
     * JVM class names declared in a Java or Kotlin file (for Kotlin these are light classes, including the
     * {@code FileKt} facade for top-level functions). Empty if the file is not a JVM source file.
     */
    static List<String> inFile(Project project, VirtualFile file) {
        return ReadAction.compute(() -> {
            if (!file.isValid()) return List.of();
            PsiFile psi = PsiManager.getInstance(project).findFile(file);
            if (!(psi instanceof PsiClassOwner owner) || !isJvmSource(psi)) return List.of();
            try {
                return Arrays.stream(owner.getClasses())
                        .map(PsiClass::getQualifiedName).filter(Objects::nonNull).toList();
            } catch (RuntimeException e) { // light classes unavailable (e.g. Kotlin still indexing)
                return List.of();
            }
        });
    }

    private static boolean isJvmSource(PsiFile psi) {
        String lang = psi.getLanguage().getID().toLowerCase(java.util.Locale.ROOT);
        return lang.equals("java") || lang.equals("kotlin") || lang.equals("groovy") || lang.equals("scala");
    }
}
