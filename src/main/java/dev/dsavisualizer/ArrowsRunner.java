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


/**
 * Runs a configuration for {@link ArrowsExecutor}: arms the recorder for the open source file, then hands the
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
            RecordingPlan plan = currentPlan(env);
            if (plan == null) {
                service.notify("Open the file you want to see with arrows (Java, Kotlin, Python, Go or Rust), "
                        + "then Run with Arrows again.", NotificationType.INFORMATION);
                return;
            }
            service.armRecording(plan);
        }

        Executor debug = DefaultDebugExecutor.getDebugExecutorInstance();
        RunnerAndConfigurationSettings settings = env.getRunnerAndConfigurationSettings();
        ExecutionEnvironmentBuilder builder = settings != null
                ? ExecutionEnvironmentBuilder.create(debug, settings)
                : ExecutionEnvironmentBuilder.create(project, debug, env.getRunProfile());
        if (env.getDataContext() != null) builder.dataContext(env.getDataContext());
        builder.target(env.getExecutionTarget()).buildAndExecute();
    }

    private static @Nullable RecordingPlan currentPlan(ExecutionEnvironment env) {
        Project project = env.getProject();
        DataContext ctx = env.getDataContext();
        RecordingPlan plan = PointerArrowsService.planFor(project, ctx == null ? null : ctx.getData(CommonDataKeys.VIRTUAL_FILE));
        if (plan != null) return plan;
        for (VirtualFile f : FileEditorManager.getInstance(project).getSelectedFiles()) {
            plan = PointerArrowsService.planFor(project, f);
            if (plan != null) return plan;
        }
        return null;
    }
}
