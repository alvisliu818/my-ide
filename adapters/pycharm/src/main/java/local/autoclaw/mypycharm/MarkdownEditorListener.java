package local.autoclaw.mypycharm;

import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorManagerEvent;
import com.intellij.openapi.fileEditor.FileEditorManagerListener;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

/**
 * 打开 / 切到 Markdown 文件时，按设置自动调整为「预览在上、编辑在下」。
 */
final class MarkdownEditorListener implements FileEditorManagerListener {
    private final Project project;

    MarkdownEditorListener(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public void fileOpened(@NotNull FileEditorManager source, @NotNull VirtualFile file) {
        MarkdownPreviewLayout.scheduleAutoApply(project, file);
    }

    @Override
    public void selectionChanged(@NotNull FileEditorManagerEvent event) {
        VirtualFile file = event.getNewFile();
        if (file == null) {
            FileEditor editor = event.getNewEditor();
            if (editor != null) {
                file = editor.getFile();
            }
        }
        MarkdownPreviewLayout.scheduleAutoApply(project, file);
    }
}