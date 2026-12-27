package local.autoclaw.mypycharm;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.impl.InternalUICustomization;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileEditor.impl.EditorWindow;
import com.intellij.openapi.fileEditor.impl.EditorsSplitters;
import com.intellij.openapi.fileEditor.impl.EditorsSplittersKt;
import com.intellij.openapi.fileEditor.impl.FileEditorManagerImpl;
import com.intellij.openapi.fileEditor.impl.FileEditorOpenOptions;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Splitter;
import com.intellij.openapi.vfs.VirtualFile;
import kotlinx.coroutines.CoroutineScope;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.Container;
import java.lang.reflect.Method;

/**
 * 按模块决定打开文件时的目标分栏，尽量在文件落入编辑器之前完成路由：
 * - 当前分栏已有同模块文件：不干预，留在当前分栏；
 * - 其他分栏已有该模块文件：直接以那个分栏作为打开目标；
 * - 所有分栏都没有该模块且当前分栏混有其它模块：先复制平台拆栏步骤创建一个空白右分栏，再直接把文件打开进去，
 *   避免「先出现在当前分栏、稍后再移动」的明显闪动。
 */
final class SplitRouter {
    private static final Logger LOG = Logger.getInstance(SplitRouter.class);

    private SplitRouter() {
    }

    static @Nullable EditorWindow routeForOpen(@NotNull Project project, @NotNull FileEditorManagerImpl manager,
                                               @NotNull VirtualFile file,
                                               @Nullable FileEditorManagerImpl.OpenMode openMode) {
        if (project.isDisposed() || !file.isValid() || file.isDirectory()) {
            return null;
        }
        if (!MySettings.getInstance(project).getState().differentProjectSplit) {
            return null;
        }
        // 用户明确要求新窗口/右拆分（快捷键）时尊重平台行为
        if (openMode != null && openMode != FileEditorManagerImpl.OpenMode.DEFAULT) {
            return null;
        }
        // 已打开文件交给平台复用/聚焦，不再改变所在分栏
        if (manager.isFileOpen(file)) {
            return null;
        }
        EditorsSplitters splitters = manager.getSplitters();
        EditorWindow active = splitters != null ? splitters.getCurrentWindow() : null;
        if (active == null || active.isDisposed()) {
            return null;
        }
        Module module = SameProjectSplitListener.moduleOf(project, file);
        if (module == null) {
            return null;
        }
        if (containsModule(project, active, module, file)) {
            return null;
        }
        EditorWindow existing = findModuleWindow(project, manager, active, module);
        if (existing != null) {
            return existing;
        }
        if (!containsOtherModule(project, active, file, module)) {
            return null;
        }
        if (!ApplicationManager.getApplication().isDispatchThread()) {
            return null;
        }
        return createRightSplit(active);
    }

    static @NotNull FileEditorOpenOptions withWindow(@NotNull FileEditorOpenOptions options,
                                                     @NotNull EditorWindow window) {
        return new FileEditorOpenOptions(options.selectAsCurrent, options.reuseOpen, options.usePreviewTab,
                options.requestFocus, options.pin, options.index, options.isExactState, options.openMode, window,
                options.waitForCompositeOpen, options.isSingletonEditorInWindow, options.forceFocus,
                options.internalHint);
    }

    static @Nullable EditorWindow createRightSplit(@NotNull EditorWindow source) {
        if (source.getTabCount() < 1) {
            return null;
        }
        EditorsSplitters splitters = source.getOwner();
        EditorWindow created = null;
        try {
            Splitter splitter = EditorsSplittersKt.createSplitter(false, 0.5f, 0.1f, 0.9f);
            splitter.putClientProperty(EditorsSplitters.SPLITTER_KEY, Boolean.TRUE);
            CoroutineScope scope = childScope(splitters.coroutineScope);
            created = new EditorWindow(splitters, scope);
            splitters.addWindow$intellij_platform_ide_impl(created);
            JComponent oldComponent = source.getComponent();
            Container parent = oldComponent.getParent();
            if (!(parent instanceof JPanel panel)) {
                splitters.removeWindow$intellij_platform_ide_impl(created);
                return null;
            }
            swapComponents(panel, splitter, oldComponent);
            splitter.setFirstComponent(oldComponent);
            splitter.setSecondComponent(created.getComponent());
            InternalUICustomization customization = InternalUICustomization.Companion.getInstance();
            if (customization != null) {
                customization.installEditorBackground(created.getComponent());
            }
            splitters.validate();
            return created;
        } catch (Throwable t) {
            LOG.warn("[my-pycharm] [分栏] 预创建右分栏失败", t);
            if (created != null) {
                try {
                    splitters.removeWindow$intellij_platform_ide_impl(created);
                } catch (Throwable ignored) {
                }
            }
            return null;
        }
    }

    /**
     * 复刻平台 EditorWindow.split 中创建子协程作用域与替换分栏组件的内部步骤：
     * 这些类/合成方法位于平台内部模块或不被 javac 可见，只能按平台 2026.3 的实际签名反射调用。
     */
    private static @NotNull CoroutineScope childScope(@NotNull CoroutineScope owner) throws Exception {
        Class<?> kt = Class.forName("com.intellij.platform.util.coroutines.CoroutineScopeKt");
        Method method = null;
        for (Method candidate : kt.getMethods()) {
            if ("childScope$default".equals(candidate.getName()) && candidate.getParameterCount() == 6
                    && candidate.getParameterTypes()[1] == String.class) {
                method = candidate;
                break;
            }
        }
        if (method == null) {
            throw new NoSuchMethodException("CoroutineScopeKt.childScope$default(CoroutineScope, String, ...)");
        }
        return (CoroutineScope) method.invoke(null, owner, "EditorWindow", null, false, 6, null);
    }

    private static void swapComponents(@NotNull JPanel parent, @NotNull JComponent splitter,
                                       @NotNull JComponent oldComponent) throws Exception {
        Class<?> kt = Class.forName("com.intellij.openapi.fileEditor.impl.EditorWindowKt");
        Method method = kt.getMethod("access$swapComponents", JPanel.class, JComponent.class, JComponent.class);
        method.invoke(null, parent, splitter, oldComponent);
    }

    private static boolean containsModule(@NotNull Project project, @NotNull EditorWindow window,
                                          @NotNull Module module, @Nullable VirtualFile exclude) {
        for (VirtualFile f : window.getFiles()) {
            if (f.equals(exclude)) {
                continue;
            }
            if (module.equals(SameProjectSplitListener.moduleOf(project, f))) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsOtherModule(@NotNull Project project, @NotNull EditorWindow window,
                                               @NotNull VirtualFile file, @NotNull Module module) {
        for (VirtualFile f : window.getFiles()) {
            if (f.equals(file)) {
                continue;
            }
            Module other = SameProjectSplitListener.moduleOf(project, f);
            if (other != null && !module.equals(other)) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable EditorWindow findModuleWindow(@NotNull Project project, @NotNull FileEditorManagerImpl manager,
                                                           @NotNull EditorWindow active, @NotNull Module module) {
        EditorWindow target = null;
        EditorWindow fallback = null;
        for (EditorWindow w : manager.getSplitters().getOrderedWindows()) {
            if (w == active || w.isDisposed() || !containsModule(project, w, module, null)) {
                continue;
            }
            if (fallback == null) {
                fallback = w;
            }
            VirtualFile selected = w.getSelectedFile();
            if (selected != null && module.equals(SameProjectSplitListener.moduleOf(project, selected))) {
                target = w;
                break;
            }
        }
        return target != null ? target : fallback;
    }
}