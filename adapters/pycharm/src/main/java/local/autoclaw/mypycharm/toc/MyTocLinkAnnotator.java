package local.autoclaw.mypycharm.toc;

import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.Annotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.editor.markup.EffectType;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiElement;
import com.intellij.ui.JBColor;
import com.jetbrains.python.psi.PyStringLiteralExpression;
import org.jetbrains.annotations.NotNull;

import java.awt.Color;
import java.awt.Font;
import java.util.List;

/**
 * 让代码注释（所有语言的 PsiComment）和 Python 字符串（含 docstring）里的
 * `[节点名](toc:2.3)` 像 Markdown 链接一样常驻显示下划线。
 * 只应用下划线，不覆盖前景色，避免正常状态出现蓝色高亮；
 * 下划线用中性灰，亮色/暗色主题分别适配。
 */
public final class MyTocLinkAnnotator implements Annotator {
    private static final TextAttributesKey TOC_LINK_UNDERLINE =
            TextAttributesKey.createTextAttributesKey(
                    "MY_TOC_LINK_UNDERLINE",
                    new TextAttributes(
                            null,
                            null,
                            new JBColor(new Color(0x80, 0x80, 0x80), new Color(0xA0, 0xA0, 0xA0)),
                            EffectType.LINE_UNDERSCORE,
                            Font.PLAIN));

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
                    .textAttributes(TOC_LINK_UNDERLINE)
                    .create();
        }
    }
}