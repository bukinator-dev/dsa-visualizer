package dev.dsavisualizer;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiNamedElement;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the source of the function being shown tells us: which variables index which arrays, which names it
 * uses, and under which line each variable's arrows go. Built by a {@link LanguageSupport} (Java PSI) or,
 * for every other language, by {@link #fromText} which only needs the function's text.
 */
public final class CodeAnalysis {
    /** arrayName -> variables used inside its subscripts, e.g. arr[right - 1] gives arr -> {right}. */
    final Map<String, Set<String>> indexVars = new HashMap<>();
    /** variable name -> line the arrows for it should go under. */
    final Map<String, Integer> anchorLine = new HashMap<>();
    /** every unqualified name referenced in the function. */
    final Set<String> referenced = new HashSet<>();
    int fallbackLine;

    CodeAnalysis(int fallbackLine) {
        this.fallbackLine = fallbackLine;
    }

    int anchorFor(String variable) {
        return anchorLine.getOrDefault(variable, fallbackLine);
    }

    /** Read action. */
    static CodeAnalysis forDocument(Project project, Document document, int offset, int line) {
        PsiFile file = PsiDocumentManager.getInstance(project).getPsiFile(document);
        if (file != null) {
            for (LanguageSupport support : LanguageSupport.EP.getExtensionList()) {
                CodeAnalysis result = support.analyze(project, document, file, offset, line);
                if (result != null) return result;
            }
        }
        return fromText(document, file, offset, line);
    }

    // ---------------------------------------------------------------- language-neutral analysis

    /** PSI classes of functions/methods in the languages we know: PyFunction, GoFunctionDeclaration, RsFunction, KtNamedFunction... */
    private static final Pattern FUNCTION_CLASS = Pattern.compile(
            "(Py|Go|Rs|Kt|Psi|Js|TypeScript|Php|Rb|Swift|OC|Cpp|Scala|Dart)?(Named)?(Function|Method)(Declaration|Definition|Item)?(Impl)?");
    private static final Pattern IDENT = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    /** name[ ... ]  or  name.as_bytes()[ ... ]  (the subscript itself is matched by hand, it can nest). */
    private static final Pattern SUBSCRIPT = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)((?:\\s*\\.\\s*(?:as_bytes|as_slice|chars|bytes|toCharArray)\\s*\\(\\s*\\))*)\\s*\\[");
    /** name.charAt( ... ), name.get( ... ), name.chars().nth( ... ), name.at( ... ) */
    private static final Pattern INDEX_CALL = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)(?:\\s*\\.\\s*(?:chars|bytes)\\s*\\(\\s*\\))?\\s*\\.\\s*(?:charAt|get|nth|at|codePointAt)\\s*\\(");
    private static final Set<String> KEYWORDS = Set.of(
            "if", "else", "for", "while", "in", "not", "and", "or", "return", "def", "func", "fn", "let", "mut", "var",
            "val", "const", "range", "len", "int", "str", "list", "true", "false", "True", "False", "None", "nil", "null",
            "self", "this", "new", "class", "struct", "impl", "match", "case", "break", "continue", "pass", "elif",
            "usize", "isize", "i32", "i64", "u8", "u32", "u64", "as", "loop", "go", "defer", "package", "import", "from",
            "fun", "when", "is", "until", "downTo", "step", "type", "pub", "ref", "move", "where", "lambda", "yield");

    static CodeAnalysis fromText(Document document, @Nullable PsiFile file, int offset, int currentLine) {
        TextRange range = null;
        if (file != null) {
            PsiElement function = enclosingFunction(file, offset);
            if (function != null) range = function.getTextRange();
        }
        if (range == null) range = new TextRange(0, document.getTextLength());
        int startLine = document.getLineNumber(range.getStartOffset());
        CodeAnalysis result = new CodeAnalysis(range.getStartOffset() == 0 ? currentLine : startLine);

        boolean hashComments = file != null && (file.getLanguage().getID().toLowerCase(Locale.ROOT).contains("python")
                || file.getName().endsWith(".py"));
        String text = stripComments(document.getText(range), hashComments);
        int base = range.getStartOffset();

        Matcher m = IDENT.matcher(text);
        while (m.find()) {
            String name = m.group();
            if (KEYWORDS.contains(name) || (m.start() > 0 && Character.isDigit(text.charAt(m.start() - 1)))) continue;
            result.referenced.add(name);
            result.anchorLine.putIfAbsent(name, document.getLineNumber(base + m.start()));
        }
        collectIndexes(text, SUBSCRIPT.matcher(text), '[', ']', result);
        collectIndexes(text, INDEX_CALL.matcher(text), '(', ')', result);
        return result;
    }

    private static void collectIndexes(String text, Matcher m, char open, char close, CodeAnalysis result) {
        while (m.find()) {
            String array = m.group(1);
            if (KEYWORDS.contains(array)) continue;
            int depth = 1, i = m.end();
            while (i < text.length() && depth > 0) {
                char c = text.charAt(i);
                if (c == open) depth++;
                else if (c == close) depth--;
                i++;
            }
            String index = text.substring(m.end(), Math.max(m.end(), i - 1));
            Matcher names = IDENT.matcher(index);
            Set<String> into = result.indexVars.computeIfAbsent(array, k -> new HashSet<>());
            while (names.find()) {
                String n = names.group();
                if (!KEYWORDS.contains(n) && !n.equals(array)) into.add(n);
            }
        }
    }

    /** The innermost function or method around {@code offset}, found by PSI class name so no language plugin is needed. */
    static @Nullable PsiElement enclosingFunction(PsiFile file, int offset) {
        PsiElement e = file.findElementAt(Math.max(0, Math.min(offset, file.getTextLength() - 1)));
        while (e != null && !(e instanceof PsiFile)) {
            if (FUNCTION_CLASS.matcher(e.getClass().getSimpleName()).matches()) return e;
            e = e.getParent();
        }
        return null;
    }

    /** Name of the function around {@code offset}, or "" at top level. Read action. */
    static String functionName(@Nullable PsiFile file, int offset) {
        if (file == null) return "";
        PsiElement f = enclosingFunction(file, offset);
        String name = f instanceof PsiNamedElement named ? named.getName() : null;
        return name != null ? name : "";
    }

    /** Blanks out comments (keeping offsets) so words in them are not taken for variables. */
    private static String stripComments(String text, boolean hash) {
        StringBuilder sb = new StringBuilder(text);
        int i = 0;
        while (i < sb.length()) {
            char c = sb.charAt(i);
            if (hash && (c == '\'' || c == '"')) { // a '#' inside a Python string is not a comment
                int j = i + 1;
                while (j < sb.length() && sb.charAt(j) != c && sb.charAt(j) != '\n') j += sb.charAt(j) == '\\' ? 2 : 1;
                i = j + 1;
                continue;
            }
            boolean lineComment = hash ? c == '#' : c == '/' && i + 1 < sb.length() && sb.charAt(i + 1) == '/';
            if (lineComment) {
                while (i < sb.length() && sb.charAt(i) != '\n') sb.setCharAt(i++, ' ');
            } else if (!hash && c == '/' && i + 1 < sb.length() && sb.charAt(i + 1) == '*') {
                while (i < sb.length() && !(sb.charAt(i) == '*' && i + 1 < sb.length() && sb.charAt(i + 1) == '/')) {
                    if (sb.charAt(i) != '\n') sb.setCharAt(i, ' ');
                    i++;
                }
                if (i + 1 < sb.length()) { sb.setCharAt(i, ' '); sb.setCharAt(i + 1, ' '); i += 2; }
            } else {
                i++;
            }
        }
        return sb.toString();
    }
}
