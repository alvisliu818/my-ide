package local.autoclaw.mypycharm.completion;

import com.intellij.lang.Language;
import com.intellij.navigation.ItemPresentation;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VFileProperty;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.impl.FakePsiElement;
import local.autoclaw.core.CodeSymbol;
import local.autoclaw.core.CompletionKt;
import local.autoclaw.core.WikiTarget;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * `[[路径]]` 文件链接解析：
 * - 支持完整相对路径（项目根 / 内容根 / 当前文件目录）；
 * - 支持部分路径：后缀匹配（如 `infrastructure/db.py`、`db.py`）与前缀唯一匹配（如 `ai-service/atguigu/infrast`）；
 * - 支持 `[[路径:行号]]` 与 `[[路径:函数名]]` 跳到对应行；
 * - 路径指向目录时打开/定位目录。
 */
final class MyWikiLinkResolver {
    private static final Set<String> EXCLUDED_DIRS = Set.of(
            "node_modules", ".git", ".idea", "__pycache__", ".venv", "venv", "dist", "build", "out", "tmp", ".vs");
    private static final int MAX_SCAN = 50000;

    private MyWikiLinkResolver() {
    }

    @Nullable
    static PsiElement resolve(@NotNull Project project, @Nullable PsiFile contextFile, @Nullable String rawTarget) {
        if (project.isDisposed() || rawTarget == null || rawTarget.isBlank()) {
            return null;
        }
        return ReadAction.compute(() -> {
            if (project.isDisposed()) {
                return null;
            }
            WikiTarget target = CompletionKt.parseWikiTarget(rawTarget.trim());
            String rawPath = target.getPathPart().trim().replace('\\', '/');
            if (rawPath.isEmpty()) {
                return null;
            }
            VirtualFile vf = resolveVirtualFile(project, contextFile, rawPath);
            if (vf == null || !vf.isValid()) {
                return null;
            }
            PsiManager psiManager = PsiManager.getInstance(project);
            if (vf.isDirectory()) {
                PsiDirectory dir = psiManager.findDirectory(vf);
                return dir;
            }
            PsiFile psiFile = psiManager.findFile(vf);
            if (psiFile == null) {
                return null;
            }
            if (!target.getHasMember() || target.getMemberPart().isBlank()) {
                return psiFile;
            }
            String member = target.getMemberPart().trim();
            int line = memberLine(vf, member);
            if (line <= 0) {
                return psiFile;
            }
            Document doc = FileDocumentManager.getInstance().getDocument(vf);
            if (doc == null) {
                return psiFile;
            }
            int ln = Math.max(0, Math.min(line - 1, Math.max(0, doc.getLineCount() - 1)));
            int offset = Math.min(doc.getLineStartOffset(ln), doc.getTextLength());
            String title = member.isEmpty() ? vf.getName() : vf.getName() + ":" + member;
            return new WikiTargetElement(psiFile, offset, title);
        });
    }

    @Nullable
    private static VirtualFile resolveVirtualFile(Project project, @Nullable PsiFile contextFile, String rawPath) {
        String raw = rawPath.replace('\\', '/').trim();
        if (raw.isEmpty()) {
            return null;
        }
        // 绝对路径
        if (isAbsolutePath(raw)) {
            VirtualFile abs = LocalFileSystem.getInstance().findFileByPath(raw);
            if (abs != null && abs.isValid()) {
                return abs;
            }
        }
        String p = normalizePath(raw);
        if (p.isEmpty()) {
            return null;
        }
        // 当前文件目录相对路径（显式 ./ ../ 优先，普通相对名也先看当前目录）
        VirtualFile contextDir = contextFile != null && contextFile.getVirtualFile() != null
                ? contextFile.getVirtualFile().getParent() : null;
        if (p.startsWith("./") || p.startsWith("../") || p.equals(".") || p.equals("..")) {
            VirtualFile rel = resolveRelative(contextDir, p);
            if (rel != null && rel.isValid()) {
                return rel;
            }
        } else if (contextDir != null) {
            VirtualFile rel = resolveRelative(contextDir, p);
            if (rel != null && rel.isValid()) {
                return rel;
            }
        }
        List<VirtualFile> roots = roots(project, contextDir);

        // 直接按项目根/内容根相对路径查找
        for (VirtualFile root : roots) {
            VirtualFile direct = root.findFileByRelativePath(p);
            if (direct != null && direct.isValid()) {
                return direct;
            }
        }
        // 部分路径：在项目内容根内做后缀 / 前缀匹配
        return findPartial(roots, p);
    }

    private static List<VirtualFile> roots(Project project, @Nullable VirtualFile contextDir) {
        List<VirtualFile> roots = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        VirtualFile base = project.getBaseDir();
        if (base != null && base.isValid() && seen.add(base.getPath())) {
            roots.add(base);
        }
        try {
            for (VirtualFile r : ProjectRootManager.getInstance(project).getContentRoots()) {
                if (r != null && r.isValid() && seen.add(r.getPath())) {
                    roots.add(r);
                }
            }
        } catch (Exception ignore) {
        }
        if (contextDir != null && contextDir.isValid() && seen.add(contextDir.getPath())) {
            roots.add(contextDir);
        }
        return roots;
    }

    private static String normalizePath(String p) {
        String s = p.replace('\\', '/').trim();
        while (s.startsWith("/") && s.length() > 1) {
            s = s.substring(1);
        }
        while (s.endsWith("/") && s.length() > 1) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static boolean isAbsolutePath(String p) {
        return p.matches("^[A-Za-z]:/.*") || p.startsWith("/");
    }

    @Nullable
    private static VirtualFile resolveRelative(@Nullable VirtualFile baseDir, String p) {
        if (baseDir == null) {
            return null;
        }
        VirtualFile cur = baseDir;
        for (String seg : p.split("/")) {
            if (seg.isEmpty() || ".".equals(seg)) {
                continue;
            }
            if ("..".equals(seg)) {
                cur = cur.getParent();
            } else {
                cur = cur.findChild(seg);
            }
            if (cur == null) {
                return null;
            }
        }
        return cur;
    }

    @Nullable
    private static VirtualFile findPartial(List<VirtualFile> roots, String p) {
        String lp = p.toLowerCase(Locale.ROOT);
        VirtualFile best = null;
        int bestScore = Integer.MAX_VALUE;
        int bestLen = Integer.MAX_VALUE;
        String bestRel = "";
        int scanned = 0;
        Set<String> visited = new HashSet<>();
        for (VirtualFile root : roots) {
            ArrayDeque<VirtualFile> stack = new ArrayDeque<>();
            if (root.isDirectory()) {
                stack.push(root);
            }
            while (!stack.isEmpty() && scanned < MAX_SCAN) {
                VirtualFile dir = stack.pop();
                if (!visited.add(dir.getPath())) {
                    continue;
                }
                VirtualFile[] children = dir.getChildren();
                for (VirtualFile child : children) {
                    if (++scanned > MAX_SCAN) {
                        break;
                    }
                    if (child.is(VFileProperty.SYMLINK)) {
                        continue;
                    }
                    String rel = VfsUtilCore.getRelativePath(child, root, '/');
                    if (rel == null) {
                        continue;
                    }
                    String lr = rel.toLowerCase(Locale.ROOT);
                    int score = matchScore(lr, lp);
                    if (score >= 0) {
                        int len = rel.length();
                        if (score < bestScore || (score == bestScore && len < bestLen)
                                || (score == bestScore && len == bestLen && rel.compareTo(bestRel) < 0)) {
                            best = child;
                            bestScore = score;
                            bestLen = len;
                            bestRel = rel;
                        }
                    }
                    if (child.isDirectory() && !EXCLUDED_DIRS.contains(child.getName())) {
                        stack.push(child);
                    }
                }
            }
        }
        return best;
    }

    /** 0 完全相等；1 rel 以目标结尾（补全路径多了前缀）；2 目标以 rel 结尾（路径前面写了额外前缀）；3 前缀命中；-1 不匹配。 */
    private static int matchScore(String rel, String target) {
        if (rel.equals(target)) {
            return 0;
        }
        if (rel.endsWith("/" + target)) {
            return 1;
        }
        if (target.endsWith("/" + rel)) {
            return 2;
        }
        if (rel.startsWith(target + "/") || rel.startsWith(target)) {
            return 3;
        }
        return -1;
    }

    private static int memberLine(VirtualFile file, String member) {
        try {
            if (member.matches("\\d+")) {
                return Integer.parseInt(member);
            }
        } catch (NumberFormatException ignore) {
            return 0;
        }
        String text = readText(file);
        if (text == null) {
            return 0;
        }
        for (CodeSymbol s : CompletionKt.scanPythonSymbols(text)) {
            if (s.getName().equals(member)) {
                return s.getLine();
            }
        }
        return 0;
    }

    @Nullable
    private static String readText(VirtualFile vf) {
        Document cached = FileDocumentManager.getInstance().getCachedDocument(vf);
        if (cached != null) {
            return cached.getText();
        }
        try {
            return VfsUtilCore.loadText(vf);
        } catch (IOException e) {
            return null;
        }
    }

    private static final class WikiTargetElement extends FakePsiElement {
        private final PsiFile file;
        private final int offset;
        private final String name;

        WikiTargetElement(PsiFile file, int offset, String name) {
            this.file = file;
            this.offset = offset;
            this.name = name;
        }

        @Override
        public PsiElement getParent() {
            return file;
        }

        @Override
        public PsiFile getContainingFile() {
            return file;
        }

        @Override
        public Project getProject() {
            return file.getProject();
        }

        @Override
        public boolean isValid() {
            return file.isValid();
        }

        @Override
        public boolean isPhysical() {
            return file.isPhysical();
        }

        @Override
        public int getTextOffset() {
            return offset;
        }

        @Override
        public TextRange getTextRange() {
            return TextRange.from(offset, 0);
        }

        @Override
        public String getText() {
            return "";
        }

        @Override
        public Language getLanguage() {
            return file.getLanguage();
        }

        @Override
        public PsiElement getNavigationElement() {
            return this;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public ItemPresentation getPresentation() {
            return this;
        }

        @Override
        public String getPresentableText() {
            return name;
        }

        @Override
        public String getLocationString() {
            return file.getName();
        }
    }
}