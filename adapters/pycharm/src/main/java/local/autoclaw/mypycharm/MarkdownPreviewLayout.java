package local.autoclaw.mypycharm;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.TextEditorWithPreview;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Splitter;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.Timer;
import java.awt.Component;
import java.awt.Container;
import java.util.Locale;

/**
 * 把 PyCharm 自带的 Markdown 分栏编辑器（TextEditorWithPreview）调整为
 * 上下分栏：预览视图在上、编辑视图在下。
 *
 * 自带编辑器的 splitter 固定把编辑区放在第一项、预览区放在第二项；
 * 这里把 splitter 设为纵向（上下），并在需要时用 Splitter.swapComponents()
 * 交换两项，使预览在上、编辑在下；滚动同步和自带布局切换按钮保持不变。
 */
public final class MarkdownPreviewLayout {
    private static final Key<Boolean> APPLIED = Key.create("myPycharm.markdownPreviewTopApplied");
    private static final int MAX_RETRY = 15;
    private static final int RETRY_DELAY_MS = 120;

    private MarkdownPreviewLayout() {
    }

    public static boolean isMarkdown(@Nullable VirtualFile file) {
        if (file == null || !file.isValid() || file.isDirectory()) {
            return false;
        }
        String ext = file.getExtension();
        if (ext == null) {
            return false;
        }
        String lower = ext.toLowerCase(Locale.ROOT);
        return "md".equals(lower) || "markdown".equals(lower) || "mdx".equals(lower);
    }

    /** 手动入口：对指定 Markdown 文件当前的分栏编辑器应用「预览在上、编辑在下」。 */
    public static boolean apply(@NotNull Project project, @NotNull VirtualFile file) {
        if (!isMarkdown(file)) {
            return false;
        }
        TextEditorWithPreview editor = findSplitEditor(project, file);
        if (editor == null) {
            return false;
        }
        applyToEditor(editor, MySettings.MARKDOWN_LAYOUT_PREVIEW_TOP);
        return true;
    }

    /** 打开 Markdown 文件后，按设置自动调整一次（仅编辑器 / 预览在上编辑在下 / 不处理）。 */
    public static void scheduleAutoApply(@NotNull Project project, @Nullable VirtualFile file) {
        if (!isMarkdown(file)) {
            return;
        }
        if (MySettings.MARKDOWN_LAYOUT_NONE.equals(MySettings.getInstance(project).getMarkdownOpenLayout())) {
            return;
        }
        ApplicationManager.getApplication().invokeLater(() -> attemptAutoApply(project, file, 0));
    }

    private static void attemptAutoApply(@NotNull Project project, @NotNull VirtualFile file, int attempt) {
        if (!ApplicationManager.getApplication().isDispatchThread()) {
            ApplicationManager.getApplication().invokeLater(() -> attemptAutoApply(project, file, attempt));
            return;
        }
        if (project.isDisposed() || !file.isValid()) {
            return;
        }
        String layout = MySettings.getInstance(project).getMarkdownOpenLayout();
        if (MySettings.MARKDOWN_LAYOUT_NONE.equals(layout)) {
            return;
        }
        TextEditorWithPreview editor = findSplitEditor(project, file);
        if (editor != null) {
            if (!Boolean.TRUE.equals(editor.getUserData(APPLIED))) {
                applyToEditor(editor, layout);
            }
            return;
        }
        // Markdown 分栏编辑器是异步创建的，首次打开时可能稍后才创建完成，轮询等待一下
        if (attempt >= MAX_RETRY || !FileEditorManager.getInstance(project).isFileOpen(file)) {
            return;
        }
        Timer timer = new Timer(RETRY_DELAY_MS, e -> {
            ((Timer) e.getSource()).stop();
            ApplicationManager.getApplication().invokeLater(() -> attemptAutoApply(project, file, attempt + 1));
        });
        timer.setRepeats(false);
        timer.start();
    }

    private static @Nullable TextEditorWithPreview findSplitEditor(@NotNull Project project, @NotNull VirtualFile file) {
        FileEditorManager fem = FileEditorManager.getInstance(project);
        FileEditor selected = fem.getSelectedEditor(file);
        if (selected instanceof TextEditorWithPreview splitEditor) {
            return splitEditor;
        }
        for (FileEditor fe : fem.getEditors(file)) {
            if (fe instanceof TextEditorWithPreview splitEditor) {
                return splitEditor;
            }
        }
        for (FileEditor fe : fem.getAllEditors(file)) {
            if (fe instanceof TextEditorWithPreview splitEditor) {
                return splitEditor;
            }
        }
        return null;
    }

    /** 必须在 EDT 调用（否则会切回 EDT 异步执行）。layout 取 MySettings.MARKDOWN_LAYOUT_* 之一。 */
    public static void applyToEditor(@NotNull TextEditorWithPreview editor, @NotNull String layout) {
        String mode = MySettings.normalizeMarkdownLayout(layout);
        if (ApplicationManager.getApplication().isDispatchThread()) {
            applyOnEdt(editor, mode);
        } else {
            ApplicationManager.getApplication().invokeLater(() -> applyOnEdt(editor, mode));
        }
    }

    private static void applyOnEdt(@NotNull TextEditorWithPreview editor, String layout) {
        if (!ApplicationManager.getApplication().isDispatchThread()) {
            ApplicationManager.getApplication().invokeLater(() -> applyOnEdt(editor, layout));
            return;
        }
        if (!editor.isValid()) {
            return;
        }
        if (MySettings.MARKDOWN_LAYOUT_NONE.equals(layout)) {
            return;
        }
        if (MySettings.MARKDOWN_LAYOUT_EDITOR_ONLY.equals(layout)) {
            if (editor.getLayout() != TextEditorWithPreview.Layout.SHOW_EDITOR) {
                editor.setLayout(TextEditorWithPreview.Layout.SHOW_EDITOR);
            }
            editor.putUserData(APPLIED, Boolean.TRUE);
            return;
        }
        if (editor.getLayout() != TextEditorWithPreview.Layout.SHOW_EDITOR_AND_PREVIEW) {
            editor.setLayout(TextEditorWithPreview.Layout.SHOW_EDITOR_AND_PREVIEW);
        }
        // getComponent() 确保懒加载的 splitter UI 已创建
        JComponent root = editor.getComponent();
        editor.setVerticalSplit(true);

        Splitter splitter = findSplitter(root, editor);
        if (splitter != null) {
            JComponent editorComp = editor.getTextEditor().getComponent();
            JComponent previewComp = editor.getPreviewEditor().getComponent();
            splitter.setOrientation(true);
            if (splitter.getFirstComponent() != previewComp) {
                if (splitter.getFirstComponent() == editorComp && splitter.getSecondComponent() == previewComp) {
                    splitter.swapComponents();
                } else {
                    splitter.setFirstComponent(previewComp);
                    splitter.setSecondComponent(editorComp);
                }
            }
            splitter.setProportion(0.5f);
            splitter.revalidate();
            splitter.repaint();
        }
        editor.putUserData(APPLIED, Boolean.TRUE);
    }

    private static @Nullable Splitter findSplitter(Component component, TextEditorWithPreview editor) {
        if (component instanceof Splitter splitter) {
            JComponent editorComp = editor.getTextEditor().getComponent();
            JComponent previewComp = editor.getPreviewEditor().getComponent();
            JComponent first = splitter.getFirstComponent();
            JComponent second = splitter.getSecondComponent();
            boolean hasEditor = first == editorComp || second == editorComp;
            boolean hasPreview = first == previewComp || second == previewComp;
            if (hasEditor && hasPreview) {
                return splitter;
            }
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                Splitter found = findSplitter(child, editor);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}