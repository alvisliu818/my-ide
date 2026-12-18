package local.autoclaw.mypycharm;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import local.autoclaw.core.NamingKt;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 右键「按配置生成同名文件」动态子菜单（在 plugin.xml 里只注册这一个 group）。
 * getChildren 在每次菜单弹出时重新读项目设置并把每条规则变成一个 AnAction，
 * 所以设置页增删改规则后立即生效——不用改 plugin.xml、不用重新打包、不用重启 IDE。
 */
public final class CustomSameNameFileGroup extends DefaultActionGroup {

    public CustomSameNameFileGroup() {
        super();
        setPopup(true);
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        e.getPresentation().setEnabledAndVisible(e.getProject() != null);
    }

    @Override
    public AnAction[] getChildren(@Nullable AnActionEvent e) {
        Project project = e == null ? null : e.getProject();
        if (project == null) {
            return AnAction.EMPTY_ARRAY;
        }
        List<AnAction> actions = new ArrayList<>();
        List<MySettings.CustomFileRule> rules = MySettings.getInstance(project).getState().customFileRules;
        if (rules != null) {
            for (MySettings.CustomFileRule rule : rules) {
                if (rule == null) {
                    continue;
                }
                String label = rule.label == null ? "" : rule.label.trim();
                if (label.isEmpty() || !NamingKt.isValidCustomSuffix(rule.suffix)) {
                    continue;
                }
                actions.add(new CustomSameNameFileAction(rule));
            }
        }
        if (actions.isEmpty()) {
            // 无规则时保留入口，点击直接跳到设置页，避免菜单里空空如也
            actions.add(new OpenSettingsHintAction(project));
        }
        return actions.toArray(AnAction.EMPTY_ARRAY);
    }

    private static final class OpenSettingsHintAction extends AnAction {
        private final Project project;

        OpenSettingsHintAction(Project project) {
            super("（尚未配置规则：点此打开设置添加）");
            this.project = project;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, "My Pycharm");
        }
    }
}
