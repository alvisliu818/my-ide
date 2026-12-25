package local.autoclaw.mypycharm.completion;

import com.intellij.codeInsight.completion.CompletionConfidence;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.util.ThreeState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 允许 `[[` 补全在 Markdown 以及 Python 字符串/注释/docstring 中自动弹出。
 * 平台默认的 SkipAutopopupInStrings / SkipAutopopupInComments 会跳过这些区域的自动补全；
 * 在 `[[` 或行首相对路径上下文里明确返回 NO，其余情况保持不确定。
 */
public final class MyCompletionConfidence extends CompletionConfidence {
    @Override
    public @NotNull ThreeState shouldSkipAutopopup(@NotNull Editor editor, @Nullable PsiElement contextElement,
                                                 @NotNull PsiFile file, int offset) {
        try {
            if (MyCompletionContributor.isSupportedFile(file)
                    && MyCompletionContributor.detect(editor.getDocument(), offset) != null) {
                return ThreeState.NO;
            }
        } catch (Exception ignore) {
            // 出错时交回平台默认判断
        }
        return ThreeState.UNSURE;
    }
}