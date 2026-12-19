package dev.dsavisualizer;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.Inlay;
import com.intellij.openapi.editor.ex.util.EditorUtil;
import com.intellij.openapi.project.Project;
import com.intellij.ui.JBColor;
import org.jetbrains.annotations.Nullable;

import java.awt.Color;
import java.util.*;
import java.util.regex.Pattern;

/** Turns a frame snapshot into arrow blocks in an editor. EDT only. Shared by live debugging and replay. */
final class ArrowsPresenter {
    /** Int names that look like pointers even when they are never used as a subscript. */
    private static final Pattern POINTER_NAME = Pattern.compile(
            "(?i)(.*(pointer|ptr|idx|index|left|right|start|end|slow|fast|low|high|head|tail|cur|pos).*"
                    + "|[ijklrpq]|[ijkpq]\\d|lo|hi|mid)");

    private static final Color[] PALETTE = {
            new JBColor(new Color(0x1F6FEB), new Color(0x58A6FF)),
            new JBColor(new Color(0x1A7F37), new Color(0x3FB950)),
            new JBColor(new Color(0xCF222E), new Color(0xFF7B72)),
            new JBColor(new Color(0x8250DF), new Color(0xD2A8FF)),
            new JBColor(new Color(0xBC4C00), new Color(0xFFA657)),
            new JBColor(new Color(0x0E7C86), new Color(0x39C5CF)),
    };

    private final Project project;
    private final Map<String, Inlay<ArrowsRenderer>> inlays = new HashMap<>();
    private final Map<String, Color> colors = new HashMap<>();

    ArrowsPresenter(Project project) {
        this.project = project;
    }

    /**
     * @param offset   offset of the paused/recorded statement in the editor's document
     * @param previous snapshot of the previous step in the same method call, or null
     */
    void present(Editor editor, FrameSnapshot snap, int line, int offset, @Nullable FrameSnapshot previous) {
        Document document = editor.getDocument();
        CodeAnalysis code = ReadAction.compute(() -> CodeAnalysis.forDocument(project, document, offset, line));

        Map<String, ArrayView> views = new LinkedHashMap<>();
        for (FrameSnapshot.ArrayData data : snap.arrays.values()) {
            if (!code.referenced.contains(data.name())) continue;   // only arrays this method touches
            List<ArrayView.Pointer> pointers = pointersFor(data, snap, previous, code, this::colorFor);
            if (pointers.isEmpty()) continue;

            Set<Integer> changed = changedCells(data, previous);
            int anchor = Math.min(code.anchorFor(data.name()), document.getLineCount() - 1);
            views.put(data.name() + "@" + anchor, new ArrayView(data.name(), data.values(), data.length(),
                    data.isString(), pointers, changed, xForBody(editor, anchor)));
        }

        // Update in place where possible so the code does not jump around while stepping.
        Iterator<Map.Entry<String, Inlay<ArrowsRenderer>>> it = inlays.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Inlay<ArrowsRenderer>> entry = it.next();
            Inlay<ArrowsRenderer> inlay = entry.getValue();
            ArrayView view = views.remove(entry.getKey());
            if (view != null && inlay.isValid() && inlay.getEditor() == editor) {
                inlay.getRenderer().setView(view);
                inlay.update();
                inlay.repaint();
            } else {
                if (inlay.isValid()) inlay.dispose();
                it.remove();
            }
        }
        for (Map.Entry<String, ArrayView> entry : views.entrySet()) {
            int anchor = Integer.parseInt(entry.getKey().substring(entry.getKey().lastIndexOf('@') + 1));
            Inlay<ArrowsRenderer> inlay = editor.getInlayModel().addBlockElement(
                    document.getLineEndOffset(anchor), true, false, 100, new ArrowsRenderer(entry.getValue()));
            if (inlay != null) inlays.put(entry.getKey(), inlay);
        }
    }

    void clear() {
        for (Inlay<ArrowsRenderer> inlay : inlays.values()) if (inlay.isValid()) inlay.dispose();
        inlays.clear();
    }

    /** The int variables that point into {@code data}: used as its subscript, or named like a pointer and in range. */
    static List<ArrayView.Pointer> pointersFor(FrameSnapshot.ArrayData data, FrameSnapshot snap, @Nullable FrameSnapshot previous,
                                               CodeAnalysis code, java.util.function.Function<String, Color> colors) {
        Map<String, Set<String>> ownersOfIndex = new HashMap<>();
        code.indexVars.forEach((array, vars) -> vars.forEach(v -> ownersOfIndex.computeIfAbsent(v, k -> new HashSet<>()).add(array)));
        List<ArrayView.Pointer> pointers = new ArrayList<>();
        Set<String> subscripts = code.indexVars.getOrDefault(data.name(), Set.of());
        for (Map.Entry<String, Integer> e : snap.ints.entrySet()) {
            String name = e.getKey();
            int value = e.getValue();
            if (!code.referenced.contains(name)) continue;
            boolean indexesThis = subscripts.contains(name);
            boolean indexesOther = ownersOfIndex.containsKey(name) && !indexesThis;
            boolean looksLikePointer = POINTER_NAME.matcher(name).matches() && !indexesOther;
            if (!indexesThis && !looksLikePointer) continue;
            if (value < -1 || value > data.length()) continue;
            Integer prev = previous != null ? previous.ints.get(name) : null;
            pointers.add(new ArrayView.Pointer(name, value, prev, colors.apply(name)));
        }
        return pointers;
    }

    static Set<Integer> changedCells(FrameSnapshot.ArrayData data, @Nullable FrameSnapshot previous) {
        Set<Integer> changed = new HashSet<>();
        FrameSnapshot.ArrayData before = previous != null ? previous.arrays.get(data.name()) : null;
        if (before != null) {
            for (int i = 0; i < Math.min(before.values().size(), data.values().size()); i++)
                if (!before.values().get(i).equals(data.values().get(i))) changed.add(i);
        }
        return changed;
    }

    static boolean looksLikePointer(String name) {
        return POINTER_NAME.matcher(name).matches();
    }

    Color colorFor(String name) {
        return colors.computeIfAbsent(name, k -> PALETTE[colors.size() % PALETTE.length]);
    }

    /** x position of the code inside the block that follows {@code line} (one indent deeper). */
    private static int xForBody(Editor editor, int line) {
        Document doc = editor.getDocument();
        int start = doc.getLineStartOffset(line);
        CharSequence text = doc.getCharsSequence();
        int end = doc.getLineEndOffset(line);
        int ws = 0;
        while (start + ws < end && Character.isWhitespace(text.charAt(start + ws))) ws++;
        int space = EditorUtil.getPlainSpaceWidth(editor);
        return editor.offsetToXY(start).x + (ws + 4) * space;
    }
}
