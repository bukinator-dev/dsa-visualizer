package dev.dsavisualizer;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiManager;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

final class JavaClasses {
    private JavaClasses() {}

    /** Qualified names of the top-level classes declared in a Java file (empty if it is not one). */
    static List<String> inFile(Project project, VirtualFile file) {
        return ReadAction.compute(() -> {
            if (!file.isValid()) return List.of();
            PsiFile psi = PsiManager.getInstance(project).findFile(file);
            if (!(psi instanceof PsiJavaFile javaFile)) return List.of();
            return Arrays.stream(javaFile.getClasses())
                    .map(PsiClass::getQualifiedName).filter(Objects::nonNull).toList();
        });
    }
}
