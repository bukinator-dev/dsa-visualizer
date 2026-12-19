package dev.dsavisualizer;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareToggleAction;
import org.jetbrains.annotations.NotNull;

public final class ToggleArrowsAction extends DumbAwareToggleAction {
    @Override
    public boolean isSelected(@NotNull AnActionEvent e) {
        return PointerArrowsSettings.isEnabled();
    }

    @Override
    public void setSelected(@NotNull AnActionEvent e, boolean state) {
        PointerArrowsSettings.setEnabled(state);
        if (e.getProject() != null) PointerArrowsService.getInstance(e.getProject()).refreshAll();
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }
}
