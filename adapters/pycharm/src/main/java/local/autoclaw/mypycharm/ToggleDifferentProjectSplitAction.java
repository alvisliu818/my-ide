package local.autoclaw.mypycharm;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.ToggleAction;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

/**
 * 命令面板（查找操作）入口：切换「不同项目文件在不同分栏打开」。
 * 设置页 Tools → My PyCharm 中原有勾选项保留，两处读写同一项目级设置。
 */
public final class ToggleDifferentProjectSplitAction extends ToggleAction {
    public ToggleDifferentProjectSplitAction() {
        super("不同项目文件在不同分栏打开");
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public boolean isSelected(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        return project != null && MySettings.getInstance(project).getState().differentProjectSplit;
    }

    @Override
    public void setSelected(@NotNull AnActionEvent e, boolean state) {
        Project project = e.getProject();
        if (project == null) {
            return;
        }
        MySettings.State settings = MySettings.getInstance(project).getState();
        if (settings.differentProjectSplit == state) {
            return;
        }
        settings.differentProjectSplit = state;
        MyUi.info(project, "My Pycharm：不同项目文件在不同分栏打开已" + (state ? "开启" : "关闭"));
    }
}