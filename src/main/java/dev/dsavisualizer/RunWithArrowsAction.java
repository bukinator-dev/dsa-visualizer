package dev.dsavisualizer;

import com.intellij.execution.ProgramRunnerUtil;
import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.actions.ConfigurationContext;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Runs the test/main under the caret (or the selected run configuration) and records every line
 * of the current file, then opens the replay. The program never stops.
 */
public final class RunWithArrowsAction extends AnAction {
    @Override
    public void update(@NotNull AnActionEvent e) {
        // Always visible with a project open; actionPerformed explains what to do if there is nothing to run.
        e.getPresentation().setEnabledAndVisible(e.getProject() != null);
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        if (project == null) return;
        PointerArrowsService service = PointerArrowsService.getInstance(project);

        VirtualFile file = e.getData(CommonDataKeys.VIRTUAL_FILE);
        if (file == null || !"java".equalsIgnoreCase(file.getExtension())) {
            VirtualFile[] selected = FileEditorManager.getInstance(project).getSelectedFiles();
            file = selected.length > 0 ? selected[0] : null;
        }
        List<String> classes = file == null ? List.of() : JavaClasses.inFile(project, file);
        if (classes.isEmpty()) {
            service.notify("Open a Java file and put the caret inside a test or main method, then try Run with Arrows again.",
                    NotificationType.INFORMATION);
            return;
        }

        RunnerAndConfigurationSettings settings = null;
        ConfigurationContext context = ConfigurationContext.getFromContext(e.getDataContext(), e.getPlace());
        settings = context.findExisting();
        if (settings == null) {
            settings = context.getConfiguration();
            if (settings != null) RunManager.getInstance(project).setTemporaryConfiguration(settings);
        }
        if (settings == null) settings = RunManager.getInstance(project).getSelectedConfiguration();
        if (settings == null) {
            service.notify("Put the caret inside a test or main method, then try Run with Arrows again.",
                    NotificationType.INFORMATION);
            return;
        }

        service.armRecording(file, classes);
        ProgramRunnerUtil.executeConfiguration(settings, DefaultDebugExecutor.getDebugExecutorInstance());
    }
}
