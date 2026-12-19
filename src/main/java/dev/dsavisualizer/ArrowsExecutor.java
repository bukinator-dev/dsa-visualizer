package dev.dsavisualizer;

import com.intellij.execution.Executor;
import com.intellij.execution.ExecutorRegistry;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.IconLoader;
import com.intellij.openapi.wm.ToolWindowId;
import org.jetbrains.annotations.NotNull;

import javax.swing.Icon;

/**
 * "Run with Arrows" next to Run/Debug: in the gutter ▶ menu, the editor's run items and the Run menu.
 * It debugs the configuration without stopping and records every line (see {@link ArrowsRunner}).
 */
public final class ArrowsExecutor extends Executor {
    public static final String ID = "dev.dsavisualizer.ArrowsExecutor";

    static Executor getInstance() {
        return ExecutorRegistry.getInstance().getExecutorById(ID);
    }

    @Override public @NotNull String getToolWindowId() { return ToolWindowId.DEBUG; }
    @Override public @NotNull Icon getToolWindowIcon() { return AllIcons.Toolwindows.ToolWindowDebugger; }
    @Override public @NotNull Icon getIcon() { return AllIcons.Actions.Execute; }
    @Override public Icon getDisabledIcon() { return IconLoader.getDisabledIcon(getIcon()); }
    @Override public String getDescription() { return "Run and record every step, then replay it with pointer arrows"; }
    @Override public @NotNull String getActionName() { return "Run with Arrows"; }
    @Override public @NotNull String getId() { return ID; }
    @Override public @NotNull String getStartActionText() { return "Run with Arrows"; }
    @Override public @NotNull String getStartActionText(@NotNull String configurationName) {
        return configurationName.isEmpty() ? "Run with Arrows" : "Run '" + shorten(configurationName) + "' with Arrows";
    }
    @Override public String getContextActionId() { return "dev.dsavisualizer.RunWithArrowsContext"; }
    @Override public String getHelpId() { return null; }

    private static String shorten(String name) {
        return name.length() > 40 ? name.substring(0, 37) + "…" : name;
    }
}
