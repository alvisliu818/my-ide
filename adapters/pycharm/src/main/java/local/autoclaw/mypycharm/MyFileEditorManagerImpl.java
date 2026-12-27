package local.autoclaw.mypycharm;

import com.intellij.ide.IdeEventQueue;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorComposite;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorNavigatable;
import com.intellij.openapi.fileEditor.FileEditorOpenRequest;
import com.intellij.openapi.fileEditor.NavigatableFileEditor;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.fileEditor.ex.FileEditorOpenRequestUtilKt;
import com.intellij.openapi.fileEditor.impl.EditorComposite;
import com.intellij.openapi.fileEditor.impl.EditorWindow;
import com.intellij.openapi.fileEditor.impl.FileEditorManagerImpl;
import com.intellij.openapi.fileEditor.impl.FileEditorManagerImplKt;
import com.intellij.openapi.fileEditor.impl.FileEditorOpenOptions;
import com.intellij.openapi.fileEditor.impl.PsiAwareFileEditorManagerImpl;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import kotlin.coroutines.Continuation;
import kotlinx.coroutines.CoroutineScope;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * 覆盖项目级 FileEditorManager 服务（overrides="true"），在真正把文件放入编辑器分栏之前，
 * 按「不同项目文件在不同分栏打开」规则决定目标 EditorWindow：
 * - 已有同模块分栏：直接把目标窗口传给平台，文件一次落位到那个分栏；
 * - 需要新拆一栏：先按平台 split 的步骤预先建好空白右分栏，再直接把文件打开进去；
 * 不再走「先在激活分栏 fileOpened，再 invokeLater 关闭/移动」的老路径。
 */
public final class MyFileEditorManagerImpl extends PsiAwareFileEditorManagerImpl {
    private static final Logger LOG = Logger.getInstance(MyFileEditorManagerImpl.class);

    public MyFileEditorManagerImpl(@NotNull Project project, @NotNull CoroutineScope coroutineScope) {
        super(project, coroutineScope);
        LOG.info("[my-pycharm] [分栏] 打开前路由服务已启用");
    }

    @Override
    public FileEditor[] openFile(@NotNull VirtualFile file, boolean focus) {
        FileEditorOpenOptions options = new FileEditorOpenOptions().withRequestFocus(focus);
        EditorWindow target = routeTarget(file, options);
        if (target == null) {
            return super.openFile(file, focus);
        }
        FileEditorComposite composite = openFile(file, target, SplitRouter.withWindow(options, target));
        if (composite == null) {
            return new FileEditor[0];
        }
        List<FileEditor> editors = composite.getAllEditors();
        LOG.info("[my-pycharm] [分栏] 打开前路由: " + file.getName() + " -> " + describe(target));
        return editors.toArray(new FileEditor[0]);
    }

    @Override
    public List<FileEditor> openFileEditor(@NotNull FileEditorNavigatable descriptor, boolean focus) {
        FileEditorNavigatable normalized = normalizeDescriptor(descriptor);
        VirtualFile file = normalized.getFile();
        FileEditorOpenOptions options = fileEditorOptions(normalized, focus);
        EditorWindow target = routeTarget(file, options);
        if (target == null) {
            return super.openFileEditor(descriptor, focus);
        }
        FileEditorComposite composite = openFile(file, target, SplitRouter.withWindow(options, target));
        if (composite == null) {
            return List.of();
        }
        List<FileEditor> editors = composite.getAllEditors();
        navigateToDescriptor(composite, normalized);
        LOG.info("[my-pycharm] [分栏] 打开前路由: " + file.getName() + " -> " + describe(target));
        return editors;
    }

    @Override
    public Editor openTextEditor(@NotNull OpenFileDescriptor descriptor, boolean focus) {
        FileEditorNavigatable normalized = normalizeDescriptor(descriptor);
        VirtualFile file = normalized.getFile();
        FileEditorOpenOptions options = fileEditorOptions(normalized, focus);
        EditorWindow target = routeTarget(file, options);
        if (target == null) {
            return super.openTextEditor(descriptor, focus);
        }
        FileEditorComposite composite = openFile(file, target, SplitRouter.withWindow(options, target));
        if (composite == null) {
            return null;
        }
        List<FileEditor> editors = composite.getAllEditors();
        FileEditor selected = navigateToDescriptor(composite, normalized);
        FileEditor first = editors.isEmpty() ? null : editors.get(0);
        if (first == null) {
            return null;
        }
        EditorComposite editorComposite = getComposite(first);
        if (editorComposite == null) {
            return null;
        }
        TextEditor textEditor = FileEditorManagerImplKt.selectPreferredTextEditor(editorComposite, selected);
        LOG.info("[my-pycharm] [分栏] 打开前路由: " + file.getName() + " -> " + describe(target));
        return textEditor != null ? textEditor.getEditor() : null;
    }

    @Override
    public Object openFile(@NotNull VirtualFile file, @NotNull FileEditorOpenOptions options,
                           @NotNull Continuation<? super FileEditorComposite> continuation) {
        EditorWindow target = routeTarget(file, options);
        if (target != null) {
            LOG.info("[my-pycharm] [分栏] 打开前路由: " + file.getName() + " -> " + describe(target));
            return super.openFile(file, SplitRouter.withWindow(options, target), continuation);
        }
        return super.openFile(file, options, continuation);
    }

    @Override
    public Object openEditor(@NotNull FileEditorNavigatable descriptor, @NotNull FileEditorOpenRequest request,
                             @NotNull Continuation<? super FileEditorComposite> continuation) {
        preOpenForNavigate(descriptor, request);
        return super.openEditor(descriptor, request, continuation);
    }

    @Override
    public Object openTextEditor(@NotNull OpenFileDescriptor descriptor, @NotNull FileEditorOpenRequest request,
                                 @NotNull Continuation<? super Editor> continuation) {
        preOpenForNavigate(descriptor, request);
        return super.openTextEditor(descriptor, request, continuation);
    }

    /**
     * 异步导航入口（openEditor/openTextEditor 的协程版本）没有可注入 window 的公开入口；
     * 在 EDT 上先用同步打开把文件预置到目标分栏，再交给平台原逻辑复用该 composite 并完成光标/偏移导航。
     */
    private boolean preOpenForNavigate(@Nullable FileEditorNavigatable descriptor,
                                       @Nullable FileEditorOpenRequest request) {
        if (descriptor == null || request == null || !request.getSelectAsCurrent()) {
            return false;
        }
        if (!ApplicationManager.getApplication().isDispatchThread()) {
            return false;
        }
        try {
            FileEditorNavigatable normalized = normalizeDescriptor(descriptor);
            VirtualFile file = normalized.getFile();
            FileEditorOpenOptions options = FileEditorOpenRequestUtilKt.buildFileEditorOpenOptions(request, false);
            EditorWindow target = routeTarget(file, options);
            if (target == null) {
                return false;
            }
            FileEditorComposite composite = openFile(file, target, SplitRouter.withWindow(options, target));
            boolean opened = composite != null && !composite.getAllEditors().isEmpty();
            if (opened) {
                LOG.info("[my-pycharm] [分栏] 打开前路由(导航): " + file.getName() + " -> " + describe(target));
            }
            return opened;
        } catch (Throwable t) {
            LOG.warn("[my-pycharm] [分栏] 导航预打开失败", t);
            return false;
        }
    }

    private @Nullable EditorWindow routeTarget(@NotNull VirtualFile file, @NotNull FileEditorOpenOptions options) {
        if (!file.isValid() || file.isDirectory() || options.window != null) {
            return null;
        }
        FileEditorManagerImpl.OpenMode mode = options.openMode;
        if (mode != null && mode != FileEditorManagerImpl.OpenMode.DEFAULT) {
            return null;
        }
        return SplitRouter.routeForOpen(getProject(), this, file, mode);
    }

    private static @NotNull FileEditorOpenOptions fileEditorOptions(@NotNull FileEditorNavigatable descriptor,
                                                                    boolean focus) {
        return new FileEditorOpenOptions(
                true,
                !descriptor.isUseCurrentWindow(),
                descriptor.isUsePreviewTab(),
                focus,
                false,
                -1,
                false,
                FileEditorManagerImplKt.getOpenMode(IdeEventQueue.getInstance().getTrueCurrentEvent()),
                null,
                true,
                false,
                false,
                null);
    }

    private static FileEditorNavigatable normalizeDescriptor(@NotNull FileEditorNavigatable descriptor) {
        return ReadAction.compute(() -> FileEditorManagerImplKt.normalizeFileEditorDescriptor(descriptor));
    }

    private static @Nullable FileEditor navigateToDescriptor(@NotNull FileEditorComposite composite,
                                                             @NotNull FileEditorNavigatable descriptor) {
        if (!(composite instanceof EditorComposite editorComposite) || editorComposite.isDisposed()) {
            return null;
        }
        for (FileEditor fileEditor : editorComposite.getAllEditors()) {
            if (fileEditor instanceof NavigatableFileEditor navigatableEditor
                    && FileEditorManagerImplKt.navigateAndSelectEditor(navigatableEditor, descriptor, editorComposite)) {
                return fileEditor;
            }
        }
        return null;
    }

    private static @NotNull String describe(@NotNull EditorWindow window) {
        VirtualFile selected = window.getSelectedFile();
        return selected != null ? selected.getName() : "分栏#" + System.identityHashCode(window);
    }
}