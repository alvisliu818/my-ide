package local.autoclaw.mypycharm.toc;

import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.Annotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.colors.CodeInsightColors;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiElement;
import com.jetbrains.python.psi.PyStringLiteralExpression;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * 让代码注释（所有语言的 PsiComment）和 Python 字符串（含 docstring）里的
 * `[节点名](toc:2.3)` 像 Markdown 链接一样常驻显示为超链接样式（蓝色下划线），
 * 不再只在按住 Ctrl 悬停时才出现下划线。
 */
public final class MyTocLinkAnnotator implements Annotator {
    @Override
    public void annotate(@NotNull PsiElement element, @NotNull AnnotationHolder holder) {
        if (!(element instanceof PsiComment) && !(element instanceof PyStringLiteralExpression)) {
            return;
        }
        String text;
        try {
            text = element.getText();
        } catch (RuntimeException e) {
            return;
        }
        List<MyTocLinkUtil.LinkRange> links = MyTocLinkUtil.findLinks(text);
        if (links.isEmpty()) {
            return;
        }
        int base = element.getTextRange().getStartOffset();
        for (MyTocLinkUtil.LinkRange link : links) {
            holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                    .range(new TextRange(base + link.start(), base + link.end()))
                    .textAttributes(CodeInsightColors.HYPERLINK_ATTRIBUTES)
                    .create();
        }
    }
}