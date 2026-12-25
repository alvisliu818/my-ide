package local.autoclaw.mypycharm.toc;

import com.intellij.codeInspection.InspectionSuppressor;
import com.intellij.codeInspection.SuppressQuickFix;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownLinkDestination;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 抑制 Markdown 自带检查对 `toc:` 链接的 `Cannot resolve file 'toc:2.3'` 提示：
 * 这类链接由本插件的 TOC 大纲解析，不是磁盘文件。
 */
public final class MyTocLinkInspectionSuppressor implements InspectionSuppressor {
    @Override
    public boolean isSuppressedFor(@NotNull PsiElement element, @NotNull String toolId) {
        if (!toolId.contains("MarkdownUnresolvedFileReference")) {
            return false;
        }
        PsiElement cur = element;
        while (cur != null && !(cur instanceof PsiFile)) {
            if (cur instanceof MarkdownLinkDestination dest
                    && MyTocLinkUtil.parseDestination(dest.getText()) != null) {
                return true;
            }
            cur = cur.getParent();
        }
        String text = element.getText();
        return text != null && text.contains("](toc:");
    }

    @Override
    public SuppressQuickFix @NotNull [] getSuppressActions(
            @Nullable PsiElement element, @NotNull String toolId) {
        return SuppressQuickFix.EMPTY_ARRAY;
    }
}