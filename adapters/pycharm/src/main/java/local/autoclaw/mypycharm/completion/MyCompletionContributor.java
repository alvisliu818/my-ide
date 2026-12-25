package local.autoclaw.mypycharm.completion;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionInitializationContext;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionProvider;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.completion.InsertHandler;
import com.intellij.codeInsight.completion.InsertionContext;
import com.intellij.codeInsight.completion.PrioritizedLookupElement;
import com.intellij.codeInsight.completion.PrefixMatcher;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.util.ProcessingContext;
import local.autoclaw.core.CompletionKt;
import local.autoclaw.core.RelPathMatch;
import local.autoclaw.core.WikiMatch;
import local.autoclaw.core.WikiTarget;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * `[[` 混排补全（Markdown 与 Python 注释/docstring 均支持）：
 * - 同一列表混合文件夹、文件、函数、类、变量、行号；
 * - 输入路径前缀（如 `[[src/`）提示该路径下的文件/文件夹及匹配符号；
 * - 输入 `路径:` 后混排该文件内的函数/类/变量/行号，插入 `路径:成员`；
 * - 保留 `[[./`、`[[../` 与行首 `./`、`../a/b/` 相对路径文件+文件夹补全。
 */
public final class MyCompletionContributor extends CompletionContributor {
    private static final Logger LOG = Logger.getInstance(MyCompletionContributor.class);
    private static final Set<String> EXTS = Set.of("py", "pyw", "pyi");
    private static final Set<String> MD_EXTS = Set.of("md", "markdown", "mdx");
    private static final int MAX_LINES = 2000;

    public MyCompletionContributor() {
        extend(CompletionType.BASIC, PlatformPatterns.psiElement(), new Provider());
    }

    // ---------- 上下文检测 ----------

    /** 补全上下文；null 表示不在上下文中。 */
    public static final class Ctx {
        public int lineStart;
        public int caret;
        /** 替换区起点：wiki = `[[` 之后；relative = 已输入路径起点 */
        public int replacementStart;
        /** 光标前已输入的查询部分（wiki 模式不含 `[[`） */
        public String query;
        /** 光标后到边界（方括号/空白/引号）的半截词长度 */
        public int tailLen;
        /** true = 相对目录列表模式；false = 工作区混排模式 */
        public boolean relative;
        /** 相对模式的目录前缀（'.' / '..' / './a/'） */
        public String dirPart;
        /** 是否处于 `路径:` 成员补全模式 */
        public boolean memberMode;
        /** `:` 之前的路径部分 */
        public String pathPart;
        /** `:` 之后的成员查询（函数/类/变量/行号） */
        public String memberQuery;
    }

    /** 从文档文本检测上下文（offset 为原始文件中的光标位置）。 */
    @Nullable
    public static Ctx detect(Document doc, int offset) {
        if (doc == null || offset < 0 || offset > doc.getTextLength()) {
            return null;
        }
        String text = doc.getText();
        int lineStart = offset == 0 ? 0 : text.lastIndexOf('\n', offset - 1) + 1;
        int lineEnd = text.indexOf('\n', offset);
        if (lineEnd < 0) {
            lineEnd = text.length();
        }
        String before = text.substring(lineStart, offset);
        String after = text.substring(offset, lineEnd);
        int tailLen = CompletionKt.trailingWordLen(after);

        WikiMatch w = CompletionKt.findWikiPrefix(before);
        if (w != null) {
            String query = w.getQuery();
            WikiTarget target = CompletionKt.parseWikiTarget(query);
            Ctx c = new Ctx();
            c.lineStart = lineStart;
            c.caret = offset;
            c.replacementStart = lineStart + w.getStart() + 2;
            c.query = query;
            c.tailLen = tailLen;
            c.memberMode = target.getHasMember();
            c.pathPart = target.getPathPart();
            c.memberQuery = target.getMemberPart();
            if (!c.memberMode) {
                c.pathPart = query;
                String dirPart = target.getDirPart();
                if (dirPart != null) {
                    c.relative = true;
                    c.dirPart = dirPart;
                }
            }
            return c;
        }

        RelPathMatch r = CompletionKt.matchRelPath(before);
        if (r != null) {
            String typed = r.getTyped();
            Ctx c = new Ctx();
            c.lineStart = lineStart;
            c.caret = offset;
            c.replacementStart = offset - typed.length();
            c.query = typed;
            c.pathPart = typed;
            c.tailLen = tailLen;
            c.relative = true;
            c.dirPart = r.getDirPart();
            return c;
        }
        return null;
    }

    public static boolean isPythonish(PsiFile file) {
        if (file == null) {
            return false;
        }
        VirtualFile vf = file.getVirtualFile() != null ? file.getVirtualFile()
                : (file.getOriginalFile() != null ? file.getOriginalFile().getVirtualFile() : null);
        if (vf == null) {
            return false;
        }
        String ext = vf.getExtension();
        return ext != null && EXTS.contains(ext.toLowerCase(Locale.ROOT));
    }

    public static boolean isMarkdownish(PsiFile file) {
        if (file == null) {
            return false;
        }
        VirtualFile vf = file.getVirtualFile() != null ? file.getVirtualFile()
                : (file.getOriginalFile() != null ? file.getOriginalFile().getVirtualFile() : null);
        if (vf == null) {
            return false;
        }
        String ext = vf.getExtension();
        return ext != null && MD_EXTS.contains(ext.toLowerCase(Locale.ROOT));
    }

    public static boolean isSupportedFile(PsiFile file) {
        return isPythonish(file) || isMarkdownish(file);
    }

    // ---------- 触发字符 ----------

    @Override
    public boolean invokeAutoPopup(@Nullable PsiElement position, char typeChar) {
        if (position == null) {
            return false;
        }
        if (typeChar != '[' && typeChar != '.' && typeChar != '/' && typeChar != '\\' && typeChar != ':') {
            return false;
        }
        return isSupportedFile(position.getContainingFile());
    }

    @Override
    public void beforeCompletion(@NotNull CompletionInitializationContext init) {
        try {
            if (!isSupportedFile(init.getFile())) {
                return;
            }
            Document doc = init.getEditor().getDocument();
            int offset = init.getStartOffset();
            Ctx ctx = detect(doc, offset);
            if (ctx == null) {
                return;
            }
            // 替换区从已输入部分开始（`[[` 保留在原地），插入时由 insertHandler 清掉尾部半截词
            init.setReplacementOffset(ctx.replacementStart);
        } catch (Exception e) {
            LOG.warn("[my-pycharm] beforeCompletion 异常: " + e);
        }
    }

    // ---------- 条目生成 ----------

    private static final class Provider extends CompletionProvider<CompletionParameters> {
        @Override
        protected void addCompletions(@NotNull CompletionParameters parameters,
                                      @NotNull ProcessingContext context,
                                      @NotNull CompletionResultSet result) {
            try {
                PsiFile originalFile = parameters.getOriginalFile();
                if (!isSupportedFile(originalFile)) {
                    return;
                }
                Document doc = parameters.getEditor().getDocument();
                Ctx ctx = detect(doc, parameters.getOffset());
                if (ctx == null) {
                    return;
                }
                CompletionResultSet rs = result.withPrefixMatcher(new WikiMatcher(ctx.query));
                Project project = originalFile.getProject();
                if (ctx.memberMode) {
                    addMemberItems(rs, project, originalFile, ctx);
                } else if (ctx.relative) {
                    addRelativeItems(rs, project, originalFile, ctx);
                } else {
                    addTopItems(rs, project, originalFile, ctx);
                }
                LOG.info("[my-pycharm] [[ 补全触发 file=" + originalFile.getName() + " query=" + ctx.query
                        + " member=" + ctx.memberMode + " relative=" + ctx.relative);
            } catch (Exception e) {
                LOG.warn("[my-pycharm] 补全异常: " + e);
            }
        }
    }

    private static String dirOf(PsiFile file) {
        VirtualFile vf = file.getVirtualFile();
        VirtualFile dir = vf != null ? vf.getParent() : null;
        return dir == null ? null : dir.getPath();
    }

    /** 以当前文件目录为基准解析 ./ 与 ../，返回目录绝对路径。 */
    static String resolveRelative(String baseDir, String dirPart) {
        String dir = baseDir;
        for (String seg : dirPart.split("/")) {
            if ("..".equals(seg)) {
                File parent = new File(dir).getParentFile();
                dir = parent == null ? dir : parent.getPath();
            }
        }
        return dir;
    }

    private static void addRelativeItems(CompletionResultSet rs, Project project, PsiFile originalFile, Ctx ctx) {
        String currentDir = dirOf(originalFile);
        if (currentDir == null) {
            return;
        }
        String dir = resolveRelative(currentDir, ctx.dirPart);
        for (LookupElement el : dirItems(dir, ctx.dirPart, ctx)) {
            rs.addElement(el);
        }
    }

    /** 列目录生成补全项：insertText = 前缀 + 名称 +（目录加 /），目录排前面。 */
    private static List<LookupElement> dirItems(String dir, String dirPart, Ctx ctx) {
        List<LookupElement> out = new ArrayList<>();
        File d = new File(dir);
        File[] entries = d.listFiles();
        if (entries == null) {
            return out;
        }
        List<File> dirs = new ArrayList<>();
        List<File> files = new ArrayList<>();
        for (File f : entries) {
            (f.isDirectory() ? dirs : files).add(f);
        }
        dirs.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        files.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        String prefix = dirPart.endsWith("/") ? dirPart : dirPart + "/";
        for (File f : dirs) {
            out.add(element(prefix + f.getName() + "/", "文件夹 · " + dir, AllIcons.Nodes.Folder, 2.0, ctx, true));
        }
        for (File f : files) {
            out.add(element(prefix + f.getName(), "文件 · " + dir, AllIcons.FileTypes.Any_type, 1.0, ctx, false));
        }
        return out;
    }

    private static void addTopItems(CompletionResultSet rs, Project project, PsiFile originalFile, Ctx ctx) {
        WorkspaceCompletionIndex.Entries entries = WorkspaceCompletionIndex.scanEntries(project, originalFile);
        String q = lower(ctx.query);
        VirtualFile self = originalFile.getVirtualFile();
        Set<String> seen = new HashSet<>();
        for (WorkspaceCompletionIndex.DirEntry d : entries.dirs) {
            String target = d.rel;
            if (!q.isEmpty() && !lower(target).contains(q)) {
                continue;
            }
            if (!seen.add(target)) {
                continue;
            }
            double score = scoreTop(target, baseName(target.substring(0, target.length() - 1)), q);
            rs.addElement(element(target, "文件夹 · " + d.abs, AllIcons.Nodes.Folder, score, ctx, true));
        }
        for (WorkspaceCompletionIndex.FileEntry f : entries.files) {
            if (self != null && f.vf != null && f.vf.equals(self)) {
                continue;
            }
            String target = f.rel;
            if (!q.isEmpty() && !lower(target).contains(q)) {
                continue;
            }
            if (!seen.add(target)) {
                continue;
            }
            double score = scoreTop(target, baseName(target), q);
            rs.addElement(element(target, "文件 · " + f.abs, AllIcons.FileTypes.Any_type, score, ctx, false));
        }
        for (WorkspaceCompletionIndex.SymbolEntry s : WorkspaceCompletionIndex.scanWorkspaceSymbols(project, originalFile, entries)) {
            String target = s.relPath + ":" + s.name;
            boolean nameHit = lower(target).contains(q) || lower(s.name).contains(q);
            boolean previewHit = "loop".equals(s.kind) && !s.preview.isEmpty() && lower(s.preview).contains(q);
            if (!q.isEmpty() && !nameHit && !previewHit) {
                continue;
            }
            if (!seen.add(target)) {
                continue;
            }
            double score = scoreTop(target, s.name, q);
            if (previewHit && score < 2.5) {
                score = 2.5;
            }
            String typeText = WorkspaceCompletionIndex.kindLabel(s.kind) + " · " + s.relPath + ":" + s.line;
            if ("loop".equals(s.kind) && !s.preview.isEmpty()) {
                typeText += " · " + s.preview;
            }
            rs.addElement(element(target, typeText, symbolIcon(s.kind), score, ctx, false, s.name, s.preview));
        }
    }

    private static void addMemberItems(CompletionResultSet rs, Project project, PsiFile originalFile, Ctx ctx) {
        VirtualFile file = WorkspaceCompletionIndex.resolveTargetFile(project, originalFile, ctx.pathPart);
        if (file == null || file.isDirectory()) {
            return;
        }
        String path = ctx.pathPart;
        String mq = lower(ctx.memberQuery);
        Set<String> seen = new HashSet<>();
        for (WorkspaceCompletionIndex.SymbolEntry s : WorkspaceCompletionIndex.fileSymbols(project, file)) {
            boolean previewHit = "loop".equals(s.kind) && !s.preview.isEmpty() && lower(s.preview).contains(mq);
            if (!mq.isEmpty() && !lower(s.name).contains(mq) && !previewHit) {
                continue;
            }
            String target = path + ":" + s.name;
            if (!seen.add(target)) {
                continue;
            }
            double score = scoreMember(s.name, ctx.memberQuery);
            if (previewHit && score < 2.5) {
                score = 2.5;
            }
            String typeText = WorkspaceCompletionIndex.kindLabel(s.kind) + " · 行 " + s.line;
            if ("loop".equals(s.kind) && !s.preview.isEmpty()) {
                typeText += " · " + s.preview;
            }
            rs.addElement(element(target, typeText, symbolIcon(s.kind), score, ctx, false, s.name, s.preview));
        }
        List<String> lines = WorkspaceCompletionIndex.fileLines(project, file);
        int max = Math.min(lines.size(), MAX_LINES);
        for (int i = 0; i < max; i++) {
            int no = i + 1;
            String preview = lines.get(i).trim().replace('\t', ' ');
            if (preview.length() > 90) {
                preview = preview.substring(0, 90) + "…";
            }
            String noText = String.valueOf(no);
            if (!mq.isEmpty() && !noText.contains(mq) && !lower(preview).contains(mq)) {
                continue;
            }
            String target = path + ":" + noText;
            if (!seen.add(target)) {
                continue;
            }
            double score = mq.isEmpty() ? 1.0 : (noText.startsWith(mq) ? 5.0 : (noText.contains(mq) ? 3.5 : 2.5));
            String typeText = "行 " + no + (preview.isEmpty() ? "" : " · " + preview);
            rs.addElement(element(target, typeText, null, score, ctx, false, noText, preview));
        }
    }

    private static double scoreTop(String target, String name, String q) {
        if (q.isEmpty()) {
            return 1.0;
        }
        String lt = lower(target);
        String ln = lower(name);
        if (ln.startsWith(q)) {
            return 5.0;
        }
        if (lt.startsWith(q)) {
            return 4.0;
        }
        if (lt.contains("/" + q)) {
            return 3.5;
        }
        if (ln.contains(q)) {
            return 3.0;
        }
        return 2.0;
    }

    private static double scoreMember(String name, String mq) {
        if (mq.isEmpty()) {
            return 4.0;
        }
        String ln = lower(name);
        String q = lower(mq);
        if (ln.startsWith(q)) {
            return 5.0;
        }
        if (ln.contains(q)) {
            return 3.5;
        }
        return 2.0;
    }

    private static String baseName(String path) {
        int i = path.lastIndexOf('/');
        return i >= 0 ? path.substring(i + 1) : path;
    }

    @Nullable
    private static Icon symbolIcon(String kind) {
        if ("function".equals(kind)) {
            return AllIcons.Nodes.Function;
        }
        if ("class".equals(kind)) {
            return AllIcons.Nodes.Class;
        }
        if ("variable".equals(kind)) {
            return AllIcons.Nodes.Variable;
        }
        return null;
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    private static LookupElement element(String target, String typeText, @Nullable Icon icon, double priority,
                                         Ctx ctx, boolean folder, String... extraLookups) {
        LookupElementBuilder b = LookupElementBuilder.create(target)
                .withTypeText(typeText == null ? "" : typeText, true)
                .withInsertHandler(tailCleaner(ctx, folder));
        if (icon != null) {
            b = b.withIcon(icon);
        }
        for (String extra : extraLookups) {
            if (extra != null && !extra.isEmpty() && !extra.equals(target)) {
                b = b.withLookupString(extra);
            }
        }
        return PrioritizedLookupElement.withPriority(b, priority);
    }

    /** 插入后把光标残留的半截词删掉；选中文件夹后自动重新拉起下一级补全。 */
    private static InsertHandler<LookupElement> tailCleaner(Ctx ctx, boolean folder) {
        return (InsertionContext ic, LookupElement le) -> {
            try {
                if (ctx.tailLen > 0) {
                    Document doc = ic.getDocument();
                    int s = ic.getTailOffset();
                    int e = Math.min(s + ctx.tailLen, doc.getTextLength());
                    if (e > s) {
                        doc.replaceString(s, e, "");
                    }
                }
                ic.commitDocument();
                if (folder) {
                    Editor editor = ic.getEditor();
                    Project project = ic.getProject();
                    ApplicationManager.getApplication().invokeLater(() -> {
                        try {
                            if (!project.isDisposed() && !editor.isDisposed()) {
                                AutoPopupController.getInstance(project).scheduleAutoPopup(editor, (PsiFile f) -> true);
                            }
                        } catch (Exception ignore) {
                        }
                    });
                }
            } catch (Exception e) {
                LOG.warn("[my-pycharm] 插入后清理异常: " + e);
            }
        };
    }

    /**
     * 混排匹配器：
     * - 顶层模式：完整查询串对候选的完整目标/名称做包含式匹配；
     * - 成员模式（`路径:`）：只用 `:` 后的查询匹配候选的附加 lookup 串（符号名 / 行号 / 行内容），
     *   避免路径本身包含字母时把所有成员都放进来。
     */
    private static final class WikiMatcher extends PrefixMatcher {
        private final WikiTarget target;

        WikiMatcher(String prefix) {
            super(prefix == null ? "" : prefix);
            target = CompletionKt.parseWikiTarget(getPrefix());
        }

        @Override
        public boolean prefixMatches(@NotNull String name) {
            if (target.getHasMember()) {
                String mq = lower(target.getMemberPart());
                return mq.isEmpty() || lower(name).contains(mq);
            }
            String q = lower(getPrefix());
            return q.isEmpty() || lower(name).contains(q);
        }

        @Override
        public boolean prefixMatches(@NotNull LookupElement element) {
            if (target.getHasMember()) {
                String mq = lower(target.getMemberPart());
                if (mq.isEmpty()) {
                    return true;
                }
                for (String s : element.getAllLookupStrings()) {
                    if (s.equals(element.getLookupString())) {
                        continue;
                    }
                    if (lower(s).contains(mq)) {
                        return true;
                    }
                }
                return false;
            }
            String q = lower(getPrefix());
            if (q.isEmpty()) {
                return true;
            }
            for (String s : element.getAllLookupStrings()) {
                if (lower(s).contains(q)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public @NotNull PrefixMatcher cloneWithPrefix(@NotNull String prefix) {
            return new WikiMatcher(prefix);
        }
    }
}