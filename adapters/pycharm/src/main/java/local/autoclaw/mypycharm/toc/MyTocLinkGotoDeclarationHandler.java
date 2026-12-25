package local.autoclaw.mypycharm.toc;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import local.autoclaw.core.TocKt;
import org.intellij.plugins.markdown.lang.MarkdownLanguage;
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownLink;
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownLinkDestination;
import org.intellij.plugins.markdown.lang.psi.impl.MarkdownLinkLabel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 在任意编辑器（Markdown 或代码注释）里 Ctrl+Click（或“转到声明”）`[节点名](toc:2.3)` 的任意位置，
 * 跳转到写入定义 `(toc:2.3:节点名)` 的文件对应行。
 */
public final class MyTocLinkGotoDeclarationHandler implements GotoDeclarationHandler {
    private static final Pattern LINK_PATTERN = Pattern.compile(
            "\\[[^\\[\\]\\r\\n]+\\]\\(\\s*toc:(-?\\d+(?:\\.-?\\d+)*)\\s*\\)");

    @Override
    @Nullable
    public PsiElement[] getGotoDeclarationTargets(
            @Nullable PsiElement sourceElement, int offset, @NotNull Editor editor) {
        Project project = sourceElement != null ? sourceElement.getProject() : editor.getProject();
        if (project == null || project.isDisposed()) {
            return null;
        }
        Document doc = editor.getDocument();
        PsiFile psiFile = sourceElement != null
                ? sourceElement.getContainingFile()
                : PsiDocumentManager.getInstance(project).getPsiFile(doc);
        if (psiFile == null) {
            return null;
        }
        // 代码注释 / Python docstring 里的链接改由子范围 PsiReference 处理：
        // 若这里也返回目标，PyCharm 的 Ctrl 悬停会按整个 PSI 元素（整段 docstring）计算高亮范围。
        if (!psiFile.getLanguage().isKindOf(MarkdownLanguage.INSTANCE)) {
            return null;
        }
        // Markdown 仍按当前行文本匹配，PSI 链接节点兜底
        String tocPath = findPathAtOffset(doc, offset);
        if (tocPath == null && sourceElement != null
                && psiFile.getLanguage().isKindOf(MarkdownLanguage.INSTANCE)) {
            tocPath = findPathFromPsi(sourceElement);
        }
        if (tocPath == null) {
            return null;
        }
        PsiElement target = MyTocLinkResolver.resolve(project, tocPath);
        return target == null ? null : new PsiElement[]{target};
    }

    @Nullable
    private static String findPathAtOffset(Document doc, int offset) {
        if (offset < 0 || offset > doc.getTextLength()) {
            return null;
        }
        int lineIndex = doc.getLineNumber(offset);
        int lineStart = doc.getLineStartOffset(lineIndex);
        int lineEnd = doc.getLineEndOffset(lineIndex);
        String line = doc.getCharsSequence().subSequence(lineStart, lineEnd).toString();
        int column = offset - lineStart;
        Matcher m = LINK_PATTERN.matcher(line);
        while (m.find()) {
            if (m.start() > 0 && line.charAt(m.start() - 1) == '!') {
                continue;
            }
            if (column >= m.start() && column <= m.end()) {
                return TocKt.normalizeTocPath(m.group(1));
            }
        }
        return null;
    }

    @Nullable
    private static String findPathFromPsi(PsiElement sourceElement) {
        MarkdownLinkDestination dest = PsiTreeUtil.getParentOfType(
                sourceElement, MarkdownLinkDestination.class, false);
        if (dest != null) {
            MyTocLinkUtil.Destination parsed = MyTocLinkUtil.parseDestination(dest.getText());
            if (parsed != null) {
                return parsed.path();
            }
        }
        MarkdownLinkLabel label = PsiTreeUtil.getParentOfType(
                sourceElement, MarkdownLinkLabel.class, false);
        if (label != null && label.getParent() instanceof MarkdownLink link) {
            MarkdownLinkDestination linkDest = link.getLinkDestination();
            if (linkDest != null) {
                MyTocLinkUtil.Destination parsed = MyTocLinkUtil.parseDestination(linkDest.getText());
                if (parsed != null) {
                    return parsed.path();
                }
            }
        }
        return null;
    }
}