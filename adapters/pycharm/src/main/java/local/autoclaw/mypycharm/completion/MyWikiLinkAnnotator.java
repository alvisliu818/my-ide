package local.autoclaw.mypycharm.completion;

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
import local.autoclaw.core.CompletionKt;
import local.autoclaw.core.WikiLink;
import org.jetbrains.annotations.NotNull;

import java.awt.Color;
import java.awt.Font;

/** 代码注释与 Python 字符串里的 `[[路径]]` 常驻灰色下划线（只下划线，不覆盖前景色）。 */
public final class MyWikiLinkAnnotator implements Annotator {
    private static final TextAttributesKey WIKI_LINK_UNDERLINE =
            TextAttributesKey.createTextAttributesKey(
                    "MY_WIKI_LINK_UNDERLINE",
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
        if (!text.contains("[[") || !text.contains("]]")) {
            return;
        }
        WikiLink[] links = CompletionKt.scanWikiLinks(text);
        if (links.length == 0) {
            return;
        }
        int base = element.getTextRange().getStartOffset();
        for (WikiLink link : links) {
            holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                    .range(new TextRange(base + link.getStart(), base + link.getEnd()))
                    .textAttributes(WIKI_LINK_UNDERLINE)
                    .create();
        }
    }
}