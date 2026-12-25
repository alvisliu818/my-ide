package local.autoclaw.mypycharm.completion;

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import local.autoclaw.core.CompletionKt;
import local.autoclaw.core.WikiLink;
import org.intellij.plugins.markdown.lang.MarkdownLanguage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Markdown 里 Ctrl+Click `[[路径]]` 的兜底跳转：按当前行文本扫描链接，
 * 点击路径任意部分（含部分路径）都能命中；代码注释/docstring 交给子范围引用处理，
 * 避免 Ctrl 悬停高亮整块注释。
 */
public final class MyWikiLinkGotoDeclarationHandler implements GotoDeclarationHandler {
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
        if (!psiFile.getLanguage().isKindOf(MarkdownLanguage.INSTANCE)) {
            return null;
        }
        String target = findTargetAtOffset(doc, offset);
        if (target == null) {
            return null;
        }
        PsiElement resolved = MyWikiLinkResolver.resolve(project, psiFile, target);
        return resolved == null ? null : new PsiElement[]{resolved};
    }

    @Nullable
    private static String findTargetAtOffset(Document doc, int offset) {
        if (offset < 0 || offset > doc.getTextLength()) {
            return null;
        }
        int lineIndex = doc.getLineNumber(offset);
        int lineStart = doc.getLineStartOffset(lineIndex);
        int lineEnd = doc.getLineEndOffset(lineIndex);
        String line = doc.getCharsSequence().subSequence(lineStart, lineEnd).toString();
        int column = offset - lineStart;
        for (WikiLink link : CompletionKt.scanWikiLinks(line)) {
            if (column >= link.getStart() && column <= link.getEnd()) {
                return link.getRawTarget();
            }
        }
        return null;
    }
}