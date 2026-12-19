package dev.dsavisualizer;

import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;

final class EditorFinder {
    private EditorFinder() {}

    static Editor find(Project project, VirtualFile file) {
        FileEditorManager manager = FileEditorManager.getInstance(project);
        Editor selected = manager.getSelectedTextEditor();
        if (selected != null && file.equals(selected.getVirtualFile())) return selected;
        for (FileEditor fe : manager.getAllEditors(file)) {
            if (fe instanceof TextEditor te) return te.getEditor();
        }
        return null;
    }
}
