package local.autoclaw.mypycharm.toc;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;

/**
 * 输入 `(toc:`、`[toc:` 或 `[文字](toc:` 时主动拉起补全弹窗：
 * 字符串/注释里默认 quickSuggestions 关闭，仍需按字符触发，才能做到输入 `:` 立即提示、继续输入序号实时过滤。
 */
public final class MyTocTypedHandler extends TypedHandlerDelegate {
    private static final Logger LOG = Logger.getInstance(MyTocTypedHandler.class);

    @Override
    public @NotNull Result charTyped(char c, @NotNull Project project, @NotNull Editor editor, @NotNull PsiFile file) {
        try {
            int offset = editor.getCaretModel().getOffset();
            MyTocCompletionSupport.Ctx ctx = MyTocCompletionSupport.detect(editor.getDocument(), offset);
            if (ctx == null || !MyTocCompletionSupport.isAllowedContext(file, offset)) {
                return Result.CONTINUE;
            }
            AutoPopupController.getInstance(project).scheduleAutoPopup(editor, (PsiFile f) -> true);
        } catch (Exception e) {
            LOG.warn("[my-pycharm] toc charTyped 异常", e);
        }
        return Result.CONTINUE;
    }
}