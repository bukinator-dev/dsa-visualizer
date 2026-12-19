package dev.dsavisualizer;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.psi.*;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/** Looks at the source of the method being debugged: which variables index which arrays, and where arrays are declared. */
final class CodeAnalysis {
    /** arrayName -> variables used inside its subscripts, e.g. arr[right - 1] gives arr -> {right}. */
    final Map<String, Set<String>> indexVars = new HashMap<>();
    /** variable name -> line the arrows for it should go under. */
    final Map<String, Integer> anchorLine = new HashMap<>();
    /** every unqualified name referenced in the method. */
    final Set<String> referenced = new HashSet<>();
    int fallbackLine;

    private CodeAnalysis() {}

    static CodeAnalysis analyze(Project project, Document document, int offset, int currentLine) {
        CodeAnalysis result = new CodeAnalysis();
        result.fallbackLine = currentLine;
        PsiFile file = PsiDocumentManager.getInstance(project).getPsiFile(document);
        if (file == null) return result;
        PsiElement at = file.findElementAt(Math.max(0, Math.min(offset, document.getTextLength() - 1)));
        PsiMethod method = PsiTreeUtil.getParentOfType(at, PsiMethod.class, false);
        PsiElement scope = method != null ? method : PsiTreeUtil.getParentOfType(at, PsiClassInitializer.class);
        if (scope == null) return result;

        int bodyLine = currentLine;
        if (method != null) {
            PsiCodeBlock body = method.getBody();
            PsiElement brace = body != null ? body.getLBrace() : method.getNameIdentifier();
            if (brace != null) bodyLine = document.getLineNumber(brace.getTextOffset());
        }
        result.fallbackLine = bodyLine;
        final int methodLine = bodyLine;
        final PsiMethod m = method;

        scope.accept(new JavaRecursiveElementWalkingVisitor() {
            @Override
            public void visitArrayAccessExpression(PsiArrayAccessExpression e) {
                super.visitArrayAccessExpression(e);
                String array = simpleName(e.getArrayExpression());
                if (array != null) collectNames(e.getIndexExpression(), result.indexVars.computeIfAbsent(array, k -> new HashSet<>()));
            }

            @Override
            public void visitMethodCallExpression(PsiMethodCallExpression call) {
                super.visitMethodCallExpression(call);
                String method = call.getMethodExpression().getReferenceName();
                if (!"charAt".equals(method)) return;
                String target = simpleName(call.getMethodExpression().getQualifierExpression());
                PsiExpression[] args = call.getArgumentList().getExpressions();
                if (target != null && args.length == 1)
                    collectNames(args[0], result.indexVars.computeIfAbsent(target, k -> new HashSet<>()));
            }

            @Override
            public void visitReferenceExpression(PsiReferenceExpression ref) {
                super.visitReferenceExpression(ref);
                String name = simpleName(ref);
                if (name != null) result.referenced.add(name);
            }

            @Override
            public void visitParameter(PsiParameter p) {
                super.visitParameter(p);
                boolean ofMethod = m != null && p.getDeclarationScope() == m;
                result.anchorLine.putIfAbsent(p.getName(), ofMethod ? methodLine
                        : document.getLineNumber(p.getTextRange().getEndOffset()));
            }

            @Override
            public void visitLocalVariable(PsiLocalVariable v) {
                super.visitLocalVariable(v);
                result.anchorLine.putIfAbsent(v.getName(), document.getLineNumber(v.getTextRange().getEndOffset()));
            }
        });
        return result;
    }

    int anchorFor(String variable) {
        return anchorLine.getOrDefault(variable, fallbackLine);
    }

    private static @Nullable String simpleName(@Nullable PsiExpression e) {
        if (!(e instanceof PsiReferenceExpression ref)) return null;
        PsiExpression q = ref.getQualifierExpression();
        if (q != null && !(q instanceof PsiThisExpression)) return null;
        return ref.getReferenceName();
    }

    private static void collectNames(@Nullable PsiExpression e, Set<String> into) {
        if (e == null) return;
        String own = simpleName(e);
        if (own != null) into.add(own);
        for (PsiReferenceExpression r : PsiTreeUtil.findChildrenOfType(e, PsiReferenceExpression.class)) {
            String n = simpleName(r);
            if (n != null) into.add(n);
        }
    }
}
