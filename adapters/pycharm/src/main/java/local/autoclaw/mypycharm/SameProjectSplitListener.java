package local.autoclaw.mypycharm;

import com.intellij.diff.chains.DiffRequestChain;
import com.intellij.diff.chains.DiffRequestProducer;
import com.intellij.diff.contents.DiffContent;
import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.contents.FileContent;
import com.intellij.diff.editor.ChainDiffVirtualFile;
import com.intellij.diff.editor.DiffVirtualFileWithProducers;
import com.intellij.diff.editor.SimpleDiffVirtualFile;
import com.intellij.diff.requests.ContentDiffRequest;
import com.intellij.diff.requests.DiffRequest;
import com.intellij.openapi.ListSelection;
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
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.openapi.vcs.FilePath;
import com.intellij.openapi.vcs.changes.Change;
import com.intellij.openapi.vcs.changes.ContentRevision;
import com.intellij.openapi.vcs.changes.actions.diff.ChangeDiffRequestProducer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.platform.fileEditor.FileEntry;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JSplitPane;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 不同项目（IntelliJ 模块）的文件在不同分栏打开，同一模块的文件归到同一分栏：
 * 打开文件后当前分栏已有同模块文件则保持不动；其他分栏已有该模块文件则移到那个分栏；
 * 所有分栏都没有该模块且当前分栏有其它模块文件时，在当前分栏右侧新拆一栏打开。
 * 受设置「不同项目文件在不同分栏打开」控制，关闭后不自动调整分栏。
 * git diff 等差异标签页是合成 VirtualFile（如 TabPreviewDiffVirtualFile），
 * 通过其底层 DiffRequestProducer / Change / DiffRequest 反查真实文件所属模块，再按同一规则分栏。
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
        if (!MySettings.getInstance(project).getState().differentProjectSplit) {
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
        if (target != null) {
            moveToWindow(manager, source, target, file, module);
            return;
        }
        // 所有分栏都没有这个项目：当前分栏混有其它项目文件时，新拆一栏打开
        if (containsOtherModule(project, source, file, module)) {
            openInNewSplit(source, file, module);
        }
    }

    private static boolean containsOtherModule(@NotNull Project project, @NotNull EditorWindow window,
                                               @NotNull VirtualFile file, @NotNull Module module) {
        for (VirtualFile f : window.getFiles()) {
            if (f.equals(file)) {
                continue;
            }
            Module other = moduleOf(project, f);
            if (other != null && !module.equals(other)) {
                return true;
            }
        }
        return false;
    }

    private static void moveToWindow(@NotNull FileEditorManagerImpl manager, @NotNull EditorWindow source,
                                     @NotNull EditorWindow target, @NotNull VirtualFile file, @NotNull Module module) {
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

    private static void openInNewSplit(@NotNull EditorWindow source, @NotNull VirtualFile file, @NotNull Module module) {
        try {
            file.putUserData(FileEditorManagerKeys.CLOSING_TO_REOPEN, Boolean.TRUE);
            try {
                EditorWindow created = source.split(JSplitPane.HORIZONTAL_SPLIT, true, file, true, true, false);
                if (created == null) {
                    return;
                }
                if (source.isFileOpen(file)) {
                    source.closeFile(file, true, false);
                }
            } finally {
                file.putUserData(FileEditorManagerKeys.CLOSING_TO_REOPEN, null);
            }
            LOG.info("[my-pycharm] [分栏] " + file.getName() + " 已在新分栏打开：" + module.getName());
        } catch (Exception e) {
            LOG.warn("[my-pycharm] [分栏] 新分栏打开失败: " + file.getPath(), e);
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
        return ReadAction.compute(() -> {
            ProjectFileIndex index = ProjectFileIndex.getInstance(project);
            Module module = index.getModuleForFile(file, false);
            if (module != null) {
                return module;
            }
            UnderlyingFiles underlying = new UnderlyingFiles();
            try {
                collectUnderlyingFiles(file, underlying);
            } catch (Exception e) {
                LOG.warn("[my-pycharm] [分栏] 解析差异标签页底层文件失败: " + file.getName(), e);
            }
            for (VirtualFile target : underlying.files) {
                if (target != null && target.isValid() && !target.isDirectory()) {
                    Module m = index.getModuleForFile(target, false);
                    if (m != null) {
                        return m;
                    }
                }
            }
            for (String path : underlying.paths) {
                Module m = moduleForPath(project, path);
                if (m != null) {
                    return m;
                }
            }
            return null;
        });
    }

    private static final class UnderlyingFiles {
        final List<VirtualFile> files = new ArrayList<>();
        final List<String> paths = new ArrayList<>();
    }

    private static void collectUnderlyingFiles(@NotNull VirtualFile file, @NotNull UnderlyingFiles out) {
        if (file instanceof DiffVirtualFileWithProducers producers) {
            ListSelection<? extends DiffRequestProducer> selection = producers.collectDiffProducers(false);
            if (selection != null && !selection.isEmpty()) {
                List<? extends DiffRequestProducer> list = selection.getList();
                int selected = selection.getSelectedIndex();
                if (selected >= 0 && selected < list.size()) {
                    collectProducer(list.get(selected), out);
                }
                for (int i = 0; i < list.size(); i++) {
                    if (i != selected) {
                        collectProducer(list.get(i), out);
                    }
                }
            }
            return;
        }
        if (file instanceof SimpleDiffVirtualFile simple) {
            collectRequest(simple.getRequest(), out);
            return;
        }
        if (file instanceof ChainDiffVirtualFile chainFile) {
            DiffRequestChain chain = chainFile.getChain();
            if (chain != null && chain.getRequests() != null) {
                for (DiffRequestProducer producer : chain.getRequests()) {
                    collectProducer(producer, out);
                }
            }
        }
    }

    private static void collectProducer(@Nullable DiffRequestProducer producer, @NotNull UnderlyingFiles out) {
        if (producer == null) {
            return;
        }
        if (producer instanceof ChangeDiffRequestProducer changeProducer) {
            collectChange(changeProducer.getChange(), out);
            return;
        }
        Object change = invokeNoArg(producer, "getChange");
        if (change instanceof Change c) {
            collectChange(c, out);
            return;
        }
        Object filePath = invokeNoArg(producer, "getFilePath");
        if (filePath instanceof FilePath fp) {
            addFilePath(fp, out);
            return;
        }
        Object target = invokeNoArg(producer, "getFile");
        if (target instanceof VirtualFile vf) {
            addVirtualFile(vf, out);
        }
    }

    private static void collectChange(@Nullable Change change, @NotNull UnderlyingFiles out) {
        if (change == null) {
            return;
        }
        addVirtualFile(change.getVirtualFile(), out);
        addRevision(change.getAfterRevision(), out);
        addRevision(change.getBeforeRevision(), out);
    }

    private static void addRevision(@Nullable ContentRevision revision, @NotNull UnderlyingFiles out) {
        if (revision == null) {
            return;
        }
        addFilePath(revision.getFile(), out);
    }

    private static void addFilePath(@Nullable FilePath filePath, @NotNull UnderlyingFiles out) {
        if (filePath == null) {
            return;
        }
        addVirtualFile(filePath.getVirtualFile(), out);
        String path = filePath.getPath();
        if (path != null && !path.isEmpty()) {
            out.paths.add(path);
        }
    }

    private static void addVirtualFile(@Nullable VirtualFile file, @NotNull UnderlyingFiles out) {
        if (file != null) {
            out.files.add(file);
        }
    }

    private static void collectRequest(@Nullable DiffRequest request, @NotNull UnderlyingFiles out) {
        if (!(request instanceof ContentDiffRequest contentRequest)) {
            return;
        }
        for (DiffContent content : contentRequest.getContents()) {
            if (content instanceof FileContent fileContent) {
                addVirtualFile(fileContent.getFile(), out);
            }
            if (content instanceof DocumentContent documentContent) {
                addVirtualFile(documentContent.getHighlightFile(), out);
            }
        }
    }

    private static @Nullable Object invokeNoArg(@NotNull Object target, @NotNull String name) {
        try {
            Method method = target.getClass().getMethod(name);
            return method.invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 删除的文件没有有效 VirtualFile 时，按路径匹配模块的内容根（取最长匹配）。
     */
    private static @Nullable Module moduleForPath(@NotNull Project project, @NotNull String rawPath) {
        String path = normalizePath(rawPath);
        if (path.isEmpty()) {
            return null;
        }
        Module best = null;
        int bestLength = -1;
        for (Module module : ModuleManager.getInstance(project).getModules()) {
            for (VirtualFile root : ModuleRootManager.getInstance(module).getContentRoots()) {
                String rootPath = normalizePath(root.getPath());
                if (rootPath.isEmpty()) {
                    continue;
                }
                if (path.equals(rootPath) || path.startsWith(rootPath + "/")) {
                    if (rootPath.length() > bestLength) {
                        bestLength = rootPath.length();
                        best = module;
                    }
                }
            }
        }
        return best;
    }

    private static @NotNull String normalizePath(@NotNull String path) {
        String result = path.replace('\\', '/');
        while (result.length() > 1 && result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return SystemInfo.isFileSystemCaseSensitive ? result : result.toLowerCase(Locale.ROOT);
    }
}