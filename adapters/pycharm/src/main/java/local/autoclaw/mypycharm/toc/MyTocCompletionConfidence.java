package local.autoclaw.mypycharm.toc;

import com.intellij.codeInsight.completion.CompletionConfidence;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.util.ThreeState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 只允许 TOC 补全在「刚输入 `(toc:` / `[toc:` / `[文字](toc:` 的冒号」时自动弹出。
 * 处于 TOC 上下文但继续输入数字/点/负号（自动弹窗不应重新拉起）时明确跳过；
 * 其他上下文保持不确定，交回平台默认判断。
 */
public final class MyTocCompletionConfidence extends CompletionConfidence {
    @Override
    public @NotNull ThreeState shouldSkipAutopopup(@NotNull Editor editor, @Nullable PsiElement contextElement,
                                                 @NotNull PsiFile file, int offset) {
        try {
            if (MyTocCompletionSupport.detect(editor.getDocument(), offset) == null
                    || !MyTocCompletionSupport.isAllowedContext(file, offset)) {
                return ThreeState.UNSURE;
            }
            return MyTocCompletionSupport.isColonTrigger(editor.getDocument(), offset)
                    ? ThreeState.NO
                    : ThreeState.YES;
        } catch (Exception ignore) {
            // 出错时交回平台默认判断
        }
        return ThreeState.UNSURE;
    }
}