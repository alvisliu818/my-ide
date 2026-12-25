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

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TOC 补全上下文：
 * - `[toc:2.3`：跳转候选，选中后补成完整 `[节点名](toc:2.3)`；
 * - `[任意文字](toc:2.3`：跳转目标候选，选中后只补目标路径，保留已有文字；
 * - `(toc:2.3`：定义候选，选中后补成 `(toc:2.3:节点名)`。
 */
final class MyTocCompletionSupport {
    enum Mode {
        JUMP_FULL,
        LINK_TARGET,
        DEF_FULL,
    }

    /** replaceStart 为文档绝对偏移，补全插入时从该处替换到光标（含已输入的 `[toc:` / `(toc:` / 目标前缀）。 */
    record Ctx(Mode mode, String partial, int replaceStart) {
    }

    private static final Pattern LINK_TARGET_PATTERN =
            Pattern.compile("\\[[^\\[\\]\\r\\n]+\\]\\(\\s*toc:([-0-9.]*)$");
    private static final Pattern JUMP_FULL_PATTERN =
            Pattern.compile("\\[toc:([-0-9.]*)$");
    private static final Pattern DEF_FULL_PATTERN =
            Pattern.compile("\\(toc:([-0-9.]*)$");

    @Nullable
    static Ctx detect(@Nullable Document doc, int offset) {
        if (doc == null || offset < 0 || offset > doc.getTextLength()) {
            return null;
        }
        String text = doc.getText();
        int lineStart = offset == 0 ? 0 : text.lastIndexOf('\n', offset - 1) + 1;
        String before = text.substring(lineStart, offset);

        Matcher link = LINK_TARGET_PATTERN.matcher(before);
        if (link.find()) {
            return new Ctx(Mode.LINK_TARGET, link.group(1), lineStart + link.start(1));
        }
        Matcher jump = JUMP_FULL_PATTERN.matcher(before);
        if (jump.find()) {
            return new Ctx(Mode.JUMP_FULL, jump.group(1), lineStart + jump.start());
        }
        Matcher def = DEF_FULL_PATTERN.matcher(before);
        if (def.find()) {
            return new Ctx(Mode.DEF_FULL, def.group(1), lineStart + def.start());
        }
        return null;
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
        if (prefix == null) {
            return "";
        }
        int i = prefix.length();
        while (i > 0) {
            char c = prefix.charAt(i - 1);
            if ((c >= '0' && c <= '9') || c == '.' || c == '-') {
                i--;
            } else {
                break;
            }
        }
        return prefix.substring(i);
    }

    private MyTocCompletionSupport() {
    }
}