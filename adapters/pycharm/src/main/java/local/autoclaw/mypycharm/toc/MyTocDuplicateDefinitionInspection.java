package local.autoclaw.mypycharm.toc;

import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiFile;
import local.autoclaw.core.TocDefinitionSpan;
import local.autoclaw.core.TocKt;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;

/**
 * 在编辑器里提醒重复定义：同一个位置号（如 `1`、`2.3`）在项目内出现多处时，
 * 每处定义 `(toc:2.3:节点名)` 都标出告警，悬停显示所有定义所在文件与行号。
 * 当前文档使用实时文本，其他文件用项目级 TOC 索引（保存/新建/删除后刷新）。
 */
public final class MyTocDuplicateDefinitionInspection extends LocalInspectionTool {
    @Override
    public boolean runForWholeFile() {
        return true;
    }

    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new PsiElementVisitor() {
            @Override
            public void visitFile(@NotNull PsiFile file) {
                check(holder, file);
            }
        };
    }

    private static void check(ProblemsHolder holder, PsiFile file) {
        if (holder.getProject().isDisposed()) {
            return;
        }
        VirtualFile vf = file.getVirtualFile();
        if (vf != null && vf.getLength() > MyTocPanel.MAX_FILE_BYTES) {
            return;
        }
        String text = file.getText();
        if (text == null || !text.contains("(toc:")) {
            return;
        }
        Project project = holder.getProject();
        TocDefinitionSpan[] spans = TocKt.scanTocDefinitionSpans(text, file.getName());
        if (spans.length == 0) {
            return;
        }
        Map<String, List<MyTocLinkResolver.Occurrence>> occurrences =
                MyTocLinkResolver.occurrences(project, vf);
        if (occurrences.isEmpty()) {
            return;
        }
        for (TocDefinitionSpan sp : spans) {
            List<MyTocLinkResolver.Occurrence> list = occurrences.get(sp.getPath());
            if (list == null || list.size() < 2) {
                continue;
            }
            int lineStart = lineStartOffset(text, sp.getLine());
            if (lineStart < 0) {
                continue;
            }
            int start = Math.min(lineStart + sp.getStartColumn(), text.length());
            int end = Math.min(lineStart + sp.getEndColumn(), text.length());
            if (end <= start) {
                continue;
            }
            holder.registerProblem(
                    file,
                    buildMessage(sp.getPath(), list),
                    ProblemHighlightType.GENERIC_ERROR_OR_WARNING,
                    TextRange.create(start, end));
        }
    }

    private static String buildMessage(String path, List<MyTocLinkResolver.Occurrence> list) {
        StringBuilder sb = new StringBuilder("TOC 位置 [").append(path)
                .append("] 重复定义（").append(list.size()).append(" 处）");
        int shown = 0;
        for (MyTocLinkResolver.Occurrence o : list) {
            if (shown >= 8) {
                sb.append("\n… 共 ").append(list.size()).append(" 处");
                break;
            }
            sb.append("\n").append(o.rel()).append(":").append(o.line())
                    .append("  ").append(o.title());
            shown++;
        }
        return sb.toString();
    }

    private static int lineStartOffset(String text, int line) {
        if (line <= 1) {
            return 0;
        }
        int offset = 0;
        for (int i = 1; i < line; i++) {
            int nl = text.indexOf('\n', offset);
            if (nl < 0) {
                return -1;
            }
            offset = nl + 1;
        }
        return offset;
    }
}