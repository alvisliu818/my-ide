package local.autoclaw.mypycharm;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

/**
 * 右键「Markdown：预览在上、编辑在下」：
 * 把当前 Markdown 文件自带的分栏编辑器调整成上下布局，预览视图在上、编辑视图在下。
 */
public final class MarkdownPreviewTopAction extends AnAction {
    public MarkdownPreviewTopAction() {
        super("Markdown：预览在上、编辑在下");
    }

    @Override
    public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        VirtualFile file = e.getData(CommonDataKeys.VIRTUAL_FILE);
        if (project != null && !MarkdownPreviewLayout.isMarkdown(file)) {
            VirtualFile[] selected = FileEditorManager.getInstance(project).getSelectedFiles();
            if (selected.length > 0) {
                file = selected[0];
            }
        }
        e.getPresentation().setEnabledAndVisible(MarkdownPreviewLayout.isMarkdown(file));
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        if (project == null) {
            return;
        }
        VirtualFile file = e.getData(CommonDataKeys.VIRTUAL_FILE);
        if (!MarkdownPreviewLayout.isMarkdown(file)) {
            VirtualFile[] selected = FileEditorManager.getInstance(project).getSelectedFiles();
            file = selected.length > 0 ? selected[0] : null;
        }
        if (file == null || !MarkdownPreviewLayout.apply(project, file)) {
            MyUi.info(project, "My Pycharm：当前文件未使用 Markdown 预览分栏编辑器。");
        }
    }
}