package local.autoclaw.mypycharm.toc;

import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReferenceBase;
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownLinkDestination;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Markdown 链接目标 `toc:2.3` 的解析引用：解析为写入定义 `(toc:2.3:节点名)` 或 `toc[2.3]`
 * 的文件对应行 PSI 元素，让 Ctrl+Click / 跳转到声明直接落到目标定义。
 */
final class MyTocLinkReference extends PsiReferenceBase<MarkdownLinkDestination> {
    private final String tocPath;

    MyTocLinkReference(MarkdownLinkDestination element, TextRange range, String tocPath) {
        super(element, range, true);
        this.tocPath = tocPath;
    }

    @Override
    @Nullable
    public PsiElement resolve() {
        return MyTocLinkResolver.resolve(getElement().getProject(), tocPath);
    }

    @Override
    public Object @NotNull [] getVariants() {
        return new Object[0];
    }
}