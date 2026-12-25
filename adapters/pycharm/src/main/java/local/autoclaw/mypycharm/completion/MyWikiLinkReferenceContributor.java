package local.autoclaw.mypycharm.completion;

import com.intellij.openapi.util.TextRange;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiReferenceContributor;
import com.intellij.psi.PsiReferenceProvider;
import com.intellij.psi.PsiReferenceRegistrar;
import com.intellij.util.ProcessingContext;
import com.jetbrains.python.psi.PyStringLiteralExpression;
import local.autoclaw.core.CompletionKt;
import local.autoclaw.core.WikiLink;
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownLeafPsiElement;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** 为 Markdown 文本、代码注释与 Python 字符串里的 `[[路径]]` 注册子范围引用。 */
public final class MyWikiLinkReferenceContributor extends PsiReferenceContributor {
    @Override
    public void registerReferenceProviders(@NotNull PsiReferenceRegistrar registrar) {
        PsiReferenceProvider provider = new PsiReferenceProvider() {
            @Override
            public PsiReference @NotNull [] getReferencesByElement(
                    @NotNull PsiElement element, @NotNull ProcessingContext context) {
                String text;
                try {
                    text = element.getText();
                } catch (RuntimeException e) {
                    return PsiReference.EMPTY_ARRAY;
                }
                if (!text.contains("[[") || !text.contains("]]")) {
                    return PsiReference.EMPTY_ARRAY;
                }
                WikiLink[] links = CompletionKt.scanWikiLinks(text);
                if (links.length == 0) {
                    return PsiReference.EMPTY_ARRAY;
                }
                List<PsiReference> refs = new ArrayList<>(links.length);
                for (WikiLink link : links) {
                    refs.add(new MyWikiLinkReference(
                            element,
                            new TextRange(link.getStart(), link.getEnd()),
                            link.getRawTarget()));
                }
                return refs.toArray(PsiReference.EMPTY_ARRAY);
            }
        };
        registrar.registerReferenceProvider(
                PlatformPatterns.psiElement(PsiComment.class),
                provider,
                PsiReferenceRegistrar.HIGHER_PRIORITY);
        registrar.registerReferenceProvider(
                PlatformPatterns.psiElement(PyStringLiteralExpression.class),
                provider,
                PsiReferenceRegistrar.HIGHER_PRIORITY);
        registrar.registerReferenceProvider(
                PlatformPatterns.psiElement(MarkdownLeafPsiElement.class),
                provider,
                PsiReferenceRegistrar.HIGHER_PRIORITY);
    }
}