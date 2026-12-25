package local.autoclaw.mypycharm.toc;

import com.intellij.openapi.util.TextRange;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiReferenceContributor;
import com.intellij.psi.PsiReferenceProvider;
import com.intellij.psi.PsiReferenceRegistrar;
import com.intellij.util.ProcessingContext;
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownLinkDestination;
import org.jetbrains.annotations.NotNull;

/** 给 Markdown 链接目标元素 `toc:2.3` 注册可解析引用。 */
public final class MyTocLinkReferenceContributor extends PsiReferenceContributor {
    @Override
    public void registerReferenceProviders(@NotNull PsiReferenceRegistrar registrar) {
        registrar.registerReferenceProvider(
                PlatformPatterns.psiElement(MarkdownLinkDestination.class),
                new PsiReferenceProvider() {
                    @Override
                    public PsiReference @NotNull [] getReferencesByElement(
                            @NotNull PsiElement element, @NotNull ProcessingContext context) {
                        if (!(element instanceof MarkdownLinkDestination dest)) {
                            return PsiReference.EMPTY_ARRAY;
                        }
                        MyTocLinkUtil.Destination parsed = MyTocLinkUtil.parseDestination(dest.getText());
                        if (parsed == null) {
                            return PsiReference.EMPTY_ARRAY;
                        }
                        return new PsiReference[]{
                                new MyTocLinkReference(
                                        dest,
                                        new TextRange(parsed.start(), parsed.end()),
                                        parsed.path())
                        };
                    }
                },
                PsiReferenceRegistrar.HIGHER_PRIORITY);
    }
}