package local.autoclaw.mypycharm.toc;

import com.intellij.codeInsight.completion.CompletionConfidence;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.util.ThreeState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 允许 TOC 补全字符串/注释里自动弹出。
 * 平台默认的 {@code SkipAutopopupInStrings}/{@code SkipAutopopupInComments} 会在 Python docstring、
 * 字符串和注释中跳过自动补全；这里在 TOC 上下文里明确返回 {@link ThreeState#NO}，其余情况保持不确定。
 */
public final class MyTocCompletionConfidence extends CompletionConfidence {
    @Override
    public @NotNull ThreeState shouldSkipAutopopup(@NotNull Editor editor, @Nullable PsiElement contextElement,
                                                 @NotNull PsiFile file, int offset) {
        try {
            if (MyTocCompletionSupport.detect(editor.getDocument(), offset) != null
                    && MyTocCompletionSupport.isAllowedContext(file, offset)) {
                return ThreeState.NO;
            }
        } catch (Exception ignore) {
            // 出错时交回平台默认判断
        }
        return ThreeState.UNSURE;
    }
}