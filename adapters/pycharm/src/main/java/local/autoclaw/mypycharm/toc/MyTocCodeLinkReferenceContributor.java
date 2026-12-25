package local.autoclaw.mypycharm.toc;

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
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * 给代码注释（所有语言的 PsiComment）和 Python 字符串（含三引号 docstring）里的
 * `[节点名](toc:2.3)` 注册子范围引用。
 * 这样 Ctrl 悬停高亮只覆盖链接本身，不会把整段注释/docstring 标蓝；
 * 同时 Ctrl+Click 由引用解析直接跳到定义所在行。
 */
public final class MyTocCodeLinkReferenceContributor extends PsiReferenceContributor {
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
                List<MyTocLinkUtil.LinkRange> links = MyTocLinkUtil.findLinks(text);
                if (links.isEmpty()) {
                    return PsiReference.EMPTY_ARRAY;
                }
                List<PsiReference> refs = new ArrayList<>(links.size());
                for (MyTocLinkUtil.LinkRange link : links) {
                    refs.add(new MyTocLinkReference(
                            element,
                            new TextRange(link.start(), link.end()),
                            link.path()));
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
    }
}