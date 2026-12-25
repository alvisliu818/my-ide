package local.autoclaw.mypycharm.toc;

import com.intellij.lang.Language;
import com.intellij.openapi.editor.Document;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.jetbrains.python.psi.PyStringLiteralExpression;
import org.intellij.plugins.markdown.lang.MarkdownLanguage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * TOC 补全上下文（IntelliJ 平台接线）：
 * - `[toc:2.3`：跳转完整候选，选中后补成 `[节点名](toc:2.3)`；
 * - `[任意文字](toc:2.3`：跳转目标候选，选中后只补目标路径，保留已有文字；
 * - `(toc:2.3`：定义候选，选中后补成 `(toc:2.3:节点名)`。
 * 纯文本匹配规则见 {@link TocCompletionDetector}。
 */
final class MyTocCompletionSupport {
    @Nullable
    static TocCompletionDetector.Ctx detect(@Nullable Document doc, int offset) {
        if (doc == null) {
            return null;
        }
        return TocCompletionDetector.detectInText(doc.getText(), offset);
    }

    /** 只有刚输入的正是 `(toc:` / `[toc:` / `[文字](toc:` 里的那个冒号时才返回 true。 */
    static boolean isColonTrigger(@Nullable Document doc, int offset) {
        return doc != null && TocCompletionDetector.isColonTrigger(doc.getText(), offset);
    }

    /** 只在 Markdown、代码注释、Python 字符串/docstring 中触发 TOC 补全。 */
    static boolean isAllowedContext(@Nullable PsiFile file, int offset) {
        if (file == null) {
            return false;
        }
        Language language = file.getLanguage();
        if (language.isKindOf(MarkdownLanguage.INSTANCE)) {
            return true;
        }
        int len = file.getTextLength();
        int probe = Math.max(0, Math.min(offset > 0 ? offset - 1 : 0, Math.max(0, len - 1)));
        PsiElement leaf = file.findElementAt(probe);
        if (leaf == null && offset == 0) {
            leaf = file.findElementAt(0);
        }
        PsiElement cur = leaf;
        while (cur != null && !(cur instanceof PsiFile)) {
            if (cur instanceof PsiComment || cur instanceof PyStringLiteralExpression) {
                return true;
            }
            cur = cur.getParent();
        }
        return false;
    }

    /** 从补全前缀中提取用户已输入的序号部分（如 `[toc:2.3` → `2.3`，`(toc:-1` → `-1`，`(toc:` → ``）。 */
    @NotNull
    static String trailingPathPrefix(@Nullable String prefix) {
        return TocCompletionDetector.trailingPathPrefix(prefix);
    }

    private MyTocCompletionSupport() {
    }
}