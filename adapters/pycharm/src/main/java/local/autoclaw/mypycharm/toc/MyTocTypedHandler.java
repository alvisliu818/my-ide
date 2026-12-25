package local.autoclaw.mypycharm.toc;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;

/**
 * 只有输入 `(toc:`、`[toc:` 或 `[文字](toc:` 里的冒号时才主动拉起补全弹窗；
 * 冒号后的数字/点/负号只过滤已打开的候选列表，不再重复触发，其他字符更不会触发。
 */
public final class MyTocTypedHandler extends TypedHandlerDelegate {
    private static final Logger LOG = Logger.getInstance(MyTocTypedHandler.class);

    @Override
    public @NotNull Result charTyped(char c, @NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file) {
        if (c != ':') {
            return Result.CONTINUE;
        }
        try {
            int offset = editor.getCaretModel().getOffset();
            if (!MyTocCompletionSupport.isColonTrigger(editor.getDocument(), offset)
                    || !MyTocCompletionSupport.isAllowedContext(file, offset)) {
                return Result.CONTINUE;
            }
            AutoPopupController.getInstance(project).scheduleAutoPopup(editor, (PsiFile f) -> true);
        } catch (Exception e) {
            LOG.warn("[my-pycharm] toc charTyped 异常", e);
        }
        return Result.CONTINUE;
    }
}