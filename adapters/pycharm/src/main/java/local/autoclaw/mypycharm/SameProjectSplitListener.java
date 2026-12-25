package local.autoclaw.mypycharm;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorManagerKeys;
import com.intellij.openapi.fileEditor.FileEditorManagerListener;
import com.intellij.openapi.fileEditor.impl.EditorComposite;
import com.intellij.openapi.fileEditor.impl.EditorWindow;
import com.intellij.openapi.fileEditor.impl.FileEditorManagerImpl;
import com.intellij.openapi.fileEditor.impl.FileEditorOpenOptions;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.platform.fileEditor.FileEntry;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 同一个项目（IntelliJ 模块）的文件在同一个分栏里打开：
 * 打开文件后如果当前分栏没有同模块文件，而其他分栏已有该模块文件，则把刚打开的文件移到那个分栏；
 * 找不到同模块分栏时保持默认行为（留在当前分栏）。
 */
final class SameProjectSplitListener implements FileEditorManagerListener {
    private static final Logger LOG = Logger.getInstance(SameProjectSplitListener.class);

    @Override
    public void fileOpened(@NotNull FileEditorManager source, @NotNull VirtualFile file) {
        if (Boolean.TRUE.equals(file.getUserData(FileEditorManagerKeys.CLOSING_TO_REOPEN))) {
            return;
        }
        Project project = source.getProject();
        ApplicationManager.getApplication().invokeLater(() -> regroup(project, file));
    }

    private static void regroup(@NotNull Project project, @NotNull VirtualFile file) {
        if (project.isDisposed() || !file.isValid()) {
            return;
        }
        FileEditorManager fem = FileEditorManager.getInstance(project);
        if (!(fem instanceof FileEditorManagerImpl manager) || !fem.isFileOpen(file)) {
            return;
        }
        Module module = moduleOf(project, file);
        if (module == null) {
            return;
        }
        EditorWindow source = null;
        for (EditorWindow w : manager.getWindows()) {
            if (w.isFileOpen(file)) {
                source = w;
                break;
            }
        }
        if (source == null) {
            return;
        }
        // 当前分栏已经有同项目文件：已经在正确分栏里
        for (VirtualFile f : source.getFiles()) {
            if (!f.equals(file) && module.equals(moduleOf(project, f))) {
                return;
            }
        }
        // 在其他分栏里找同一个项目的文件
        EditorWindow target = null;
        EditorWindow fallback = null;
        for (EditorWindow w : manager.getSplitters().getOrderedWindows()) {
            if (w == source || w.isDisposed() || !containsModule(project, w, module)) {
                continue;
            }
            if (fallback == null) {
                fallback = w;
            }
            VirtualFile selected = w.getSelectedFile();
            if (selected != null && module.equals(moduleOf(project, selected))) {
                target = w;
                break;
            }
        }
        if (target == null) {
            target = fallback;
        }
        if (target == null) {
            return;
        }
        try {
            EditorComposite composite = source.getComposite(file);
            FileEntry state = composite != null ? composite.currentStateAsFileEntry() : null;
            file.putUserData(FileEditorManagerKeys.CLOSING_TO_REOPEN, Boolean.TRUE);
            try {
                source.closeFile(file, true, false);
                manager.openFileImpl(target, file, state, new FileEditorOpenOptions().withRequestFocus(true));
            } finally {
                file.putUserData(FileEditorManagerKeys.CLOSING_TO_REOPEN, null);
            }
            LOG.info("[my-pycharm] [分栏] " + file.getName() + " 已移到同项目分栏：" + module.getName());
        } catch (Exception e) {
            LOG.warn("[my-pycharm] [分栏] 移动文件失败: " + file.getPath(), e);
        }
    }

    private static boolean containsModule(@NotNull Project project, @NotNull EditorWindow window, @NotNull Module module) {
        for (VirtualFile f : window.getFiles()) {
            if (module.equals(moduleOf(project, f))) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable Module moduleOf(@NotNull Project project, @NotNull VirtualFile file) {
        if (!file.isValid() || file.isDirectory()) {
            return null;
        }
        return ReadAction.compute(() -> ProjectFileIndex.getInstance(project).getModuleForFile(file, false));
    }
}