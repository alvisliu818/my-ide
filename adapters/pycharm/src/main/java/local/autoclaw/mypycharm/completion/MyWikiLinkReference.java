package local.autoclaw.mypycharm.completion;

import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReferenceBase;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** 单个 `[[路径]]` 的子范围引用，点击链接内任意位置都解析到目标文件/行。 */
final class MyWikiLinkReference extends PsiReferenceBase<PsiElement> {
    private final String rawTarget;

    MyWikiLinkReference(@NotNull PsiElement element, @NotNull TextRange range, @NotNull String rawTarget) {
        super(element, range, true);
        this.rawTarget = rawTarget;
    }

    @Override
    public @Nullable PsiElement resolve() {
        return MyWikiLinkResolver.resolve(
                getElement().getProject(), getElement().getContainingFile(), rawTarget);
    }

    @Override
    public Object @NotNull [] getVariants() {
        return EMPTY_ARRAY;
    }

    @Override
    public String getCanonicalText() {
        return rawTarget;
    }
}