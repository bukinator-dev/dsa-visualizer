package dev.dsavisualizer;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.Executor;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.configurations.RunProfile;
import com.intellij.execution.configurations.RunnerSettings;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.execution.runners.ProgramRunner;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Runs a configuration for {@link ArrowsExecutor}: arms the recorder for the open Java file, then hands the
 * configuration to whichever runner normally debugs it (plain JUnit/Application, or Gradle-delegated tests).
 */
public final class ArrowsRunner implements ProgramRunner<RunnerSettings> {
    @Override
    public @NotNull String getRunnerId() {
        return "PointerArrowsRunner";
    }

    @Override
    public boolean canRun(@NotNull String executorId, @NotNull RunProfile profile) {
        return ArrowsExecutor.ID.equals(executorId)
                && ProgramRunner.getRunner(DefaultDebugExecutor.EXECUTOR_ID, profile) != null;
    }

    @Override
    public void execute(@NotNull ExecutionEnvironment env) throws ExecutionException {
        Project project = env.getProject();
        PointerArrowsService service = PointerArrowsService.getInstance(project);
        if (!service.isArmed()) { // started from the gutter / Run menu rather than RunWithArrowsAction
            VirtualFile file = currentFile(env);
            List<String> classes = file == null ? List.of() : JavaClasses.inFile(project, file);
            if (classes.isEmpty()) {
                service.notify("Open the Java file you want to see with arrows, then Run with Arrows again.",
                        NotificationType.INFORMATION);
                return;
            }
            service.armRecording(file, classes);
        }

        Executor debug = DefaultDebugExecutor.getDebugExecutorInstance();
        RunnerAndConfigurationSettings settings = env.getRunnerAndConfigurationSettings();
        ExecutionEnvironmentBuilder builder = settings != null
                ? ExecutionEnvironmentBuilder.create(debug, settings)
                : ExecutionEnvironmentBuilder.create(project, debug, env.getRunProfile());
        if (env.getDataContext() != null) builder.dataContext(env.getDataContext());
        builder.target(env.getExecutionTarget()).buildAndExecute();
    }

    private static @Nullable VirtualFile currentFile(ExecutionEnvironment env) {
        DataContext ctx = env.getDataContext();
        VirtualFile file = ctx == null ? null : ctx.getData(CommonDataKeys.VIRTUAL_FILE);
        if (file != null && "java".equalsIgnoreCase(file.getExtension())) return file;
        for (VirtualFile f : FileEditorManager.getInstance(env.getProject()).getSelectedFiles())
            if ("java".equalsIgnoreCase(f.getExtension())) return f;
        return null;
    }
}
