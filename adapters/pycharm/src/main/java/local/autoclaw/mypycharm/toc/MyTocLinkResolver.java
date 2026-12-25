package local.autoclaw.mypycharm.toc;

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
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.impl.FakePsiElement;
import local.autoclaw.core.TocDefinitionSpan;
import local.autoclaw.core.TocKt;
import local.autoclaw.core.TocMarker;
import local.autoclaw.core.TocNode;
import local.autoclaw.core.TocOccurrence;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 项目级 TOC 索引：
 * - 把跳转链接里的 `toc:2.3` 解析为实际写入定义 `(toc:2.3:节点名)` 的文件对应行；
 * - 给补全提供全部已有定义（路径 + 节点名 + 来源文件行）；
 * - 给重复定义检查提供每个位置号的全部定义位置（含另一处文件与行号）。
 *
 * 索引在磁盘文件保存/新建/删除/移动时整体失效；当前编辑文档的定义范围由调用方实时叠加，
 * 因此输入/补全/重复检查不会因每个字符都全量扫描项目而卡顿。
 */
final class MyTocLinkResolver {
    private static final AtomicLong INDEX_EPOCH = new AtomicLong();
    private static final Map<Project, CachedIndex> SNAPSHOTS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private record CachedIndex(Index index, long epoch) {
    }

    private record Hit(String absPath, int line, String title) {
    }

    private record FileEntry(VirtualFile file, String rel) {
    }

    /** 一条可用于补全的定义。 */
    record Entry(String path, String title, String rel, String absPath, int line) {
    }

    /** 一条具体定义位置（用于重复定义提醒）。 */
    record Occurrence(String rel, String absPath, int line, String title) {
    }

    static final class Index {
        final Map<String, Hit> firstByPath = new HashMap<>();
        final Map<String, List<Occurrence>> byPath = new HashMap<>();
        final List<Entry> entries = new ArrayList<>();
    }

    /** 保存/新建/删除/移动文件后调用：下次读取会重建项目索引。 */
    static void invalidateIndex() {
        INDEX_EPOCH.incrementAndGet();
    }

    @Nullable
    static PsiElement resolve(@NotNull Project project, @NotNull String tocPath) {
        if (project.isDisposed()) {
            return null;
        }
        return ReadAction.compute(() -> {
            if (project.isDisposed()) {
                return null;
            }
            Map<String, Hit> index = index(project).firstByPath;
            Hit hit = index.get(tocPath);
            if (hit == null) {
                return null;
            }
            VirtualFile vf = LocalFileSystem.getInstance().findFileByPath(hit.absPath());
            if (vf == null || !vf.isValid()) {
                return null;
            }
            PsiFile psiFile = PsiManager.getInstance(project).findFile(vf);
            if (psiFile == null) {
                return null;
            }
            Document doc = FileDocumentManager.getInstance().getDocument(vf);
            int offset = 0;
            if (doc != null) {
                int line = Math.max(0, Math.min(hit.line() - 1, Math.max(0, doc.getLineCount() - 1)));
                offset = Math.min(doc.getLineStartOffset(line), doc.getTextLength());
            }
            // 直接返回该行行首的 PSI 元素不可行：比如 Python 三引号字符串里的定义，整段字符串是同一个 PSI
            // 元素，导航会跳到开头的三引号。这里返回一个以目标行偏移为 getTextOffset() 的虚拟元素，
            // 让 Ctrl+Click / 跳转到声明按实际行号打开文件。
            return new TocNavigationTarget(psiFile, offset, hit.title());
        });
    }

    /** 补全候选：项目内其他文件的缓存定义 + 当前文档实时定义（排除当前文件的旧缓存副本）。 */
    static List<Entry> completionEntries(@NotNull Project project, @Nullable VirtualFile currentFile) {
        return ReadAction.compute(() -> {
            if (project.isDisposed()) {
                return List.of();
            }
            Index snapshot = index(project);
            String curAbs = currentFile != null ? currentFile.getPath() : null;
            List<Entry> out = new ArrayList<>();
            for (Entry e : snapshot.entries) {
                if (curAbs == null || !e.absPath().equals(curAbs)) {
                    out.add(e);
                }
            }
            if (currentFile != null && currentFile.isValid()) {
                String text = readText(currentFile);
                if (text != null && text.contains("(toc:")) {
                    String rel = relPathOf(currentFile, project.getBasePath());
                    for (TocDefinitionSpan sp : TocKt.scanTocDefinitionSpans(text, rel)) {
                        out.add(new Entry(sp.getPath(), sp.getTitle(), rel, curAbs, sp.getLine()));
                    }
                }
            }
            out.sort(Comparator.comparing((Entry e) -> e.path(), MyTocLinkResolver::compareTocPaths)
                    .thenComparingInt(Entry::line)
                    .thenComparing(Entry::title));
            return out;
        });
    }

    /** 位置号 -> 全部定义位置（其他文件缓存 + 当前文档实时）。 */
    static Map<String, List<Occurrence>> occurrences(@NotNull Project project, @Nullable VirtualFile currentFile) {
        return ReadAction.compute(() -> {
            if (project.isDisposed()) {
                return Map.of();
            }
            Index snapshot = index(project);
            String curAbs = currentFile != null ? currentFile.getPath() : null;
            Map<String, List<Occurrence>> out = new LinkedHashMap<>();
            for (Map.Entry<String, List<Occurrence>> e : snapshot.byPath.entrySet()) {
                List<Occurrence> kept = new ArrayList<>();
                for (Occurrence o : e.getValue()) {
                    if (curAbs == null || !o.absPath().equals(curAbs)) {
                        kept.add(o);
                    }
                }
                if (!kept.isEmpty()) {
                    out.put(e.getKey(), kept);
                }
            }
            if (currentFile != null && currentFile.isValid()) {
                String text = readText(currentFile);
                if (text != null && text.contains("(toc:")) {
                    String rel = relPathOf(currentFile, project.getBasePath());
                    for (TocDefinitionSpan sp : TocKt.scanTocDefinitionSpans(text, rel)) {
                        out.computeIfAbsent(sp.getPath(), k -> new ArrayList<>())
                                .add(new Occurrence(rel, curAbs, sp.getLine(), sp.getTitle()));
                    }
                }
            }
            return out;
        });
    }

    private static Index index(Project project) {
        long epoch = INDEX_EPOCH.get();
        synchronized (SNAPSHOTS) {
            CachedIndex cached = SNAPSHOTS.get(project);
            if (cached != null && cached.epoch() == epoch) {
                return cached.index();
            }
            Index built = buildIndex(project);
            SNAPSHOTS.put(project, new CachedIndex(built, epoch));
            return built;
        }
    }

    private static final class TocNavigationTarget extends FakePsiElement {
        private final PsiFile file;
        private final int offset;
        private final String title;

        private TocNavigationTarget(PsiFile file, int offset, String title) {
            this.file = file;
            this.offset = offset;
            this.title = title;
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
            return title;
        }

        @Override
        public ItemPresentation getPresentation() {
            return this;
        }

        @Override
        public String getPresentableText() {
            return title;
        }

        @Override
        public String getLocationString() {
            return file.getName();
        }
    }

    private static Index buildIndex(Project project) {
        String basePath = project.getBasePath();
        Set<String> seenFiles = new HashSet<>();
        List<FileEntry> files = new ArrayList<>();
        for (VirtualFile root : ProjectRootManager.getInstance(project).getContentRoots()) {
            if (root.isValid()) {
                collectFiles(root, files, basePath, seenFiles);
            }
        }
        List<TocMarker> markers = new ArrayList<>();
        Map<String, String> absByRel = new HashMap<>();
        for (FileEntry fe : files) {
            String text = readText(fe.file());
            if (text == null || !text.contains("(toc:")) {
                continue;
            }
            TocMarker[] found = TocKt.scanToc(text, fe.rel());
            if (found.length > 0) {
                Collections.addAll(markers, found);
                absByRel.put(fe.rel(), fe.file().getPath());
            }
        }
        TocNode[] roots = TocKt.buildTocTree(markers.toArray(new TocMarker[0]));
        Index index = new Index();
        collectIndex(roots, absByRel, index);
        return index;
    }

    private static void collectIndex(TocNode[] nodes, Map<String, String> absByRel, Index index) {
        if (nodes == null) {
            return;
        }
        for (TocNode n : nodes) {
            if (!n.getPlaceholder() && n.getFile() != null) {
                String nodeAbs = absByRel.getOrDefault(n.getFile(), n.getFile());
                TocOccurrence[] occs = n.getOccurrences();
                if (occs != null && occs.length > 0) {
                    for (TocOccurrence occ : occs) {
                        String abs = absByRel.getOrDefault(occ.getFile(), nodeAbs);
                        addOccurrence(index, n.getPath(), occ.getTitle(), occ.getFile(), abs, occ.getLine());
                    }
                } else {
                    addOccurrence(index, n.getPath(), n.getTitle(), n.getFile(), nodeAbs, n.getLine());
                }
            }
            collectIndex(n.getChildren(), absByRel, index);
        }
    }

    private static void addOccurrence(Index index, String path, String title, String rel,
                                      String absPath, int line) {
        Occurrence occ = new Occurrence(rel, absPath, line, title);
        index.entries.add(new Entry(path, title, rel, absPath, line));
        index.byPath.computeIfAbsent(path, k -> new ArrayList<>()).add(occ);
        index.firstByPath.putIfAbsent(path, new Hit(absPath, line, title));
    }

    private static int compareTocPaths(String a, String b) {
        String[] sa = a.split("\\.");
        String[] sb = b.split("\\.");
        int n = Math.min(sa.length, sb.length);
        for (int i = 0; i < n; i++) {
            int na;
            int nb;
            try {
                na = Integer.parseInt(sa[i]);
            } catch (NumberFormatException e) {
                na = Integer.MAX_VALUE;
            }
            try {
                nb = Integer.parseInt(sb[i]);
            } catch (NumberFormatException e) {
                nb = Integer.MAX_VALUE;
            }
            if (na != nb) {
                return Integer.compare(na, nb);
            }
        }
        return Integer.compare(sa.length, sb.length);
    }

    private static void collectFiles(VirtualFile dir, List<FileEntry> out, @Nullable String basePath,
                                     Set<String> seenFiles) {
        for (VirtualFile child : dir.getChildren()) {
            if (child.isDirectory()) {
                if (!child.is(VFileProperty.SYMLINK)
                        && !MyTocPanel.EXCLUDED_DIRS.contains(child.getName())) {
                    collectFiles(child, out, basePath, seenFiles);
                }
            } else if (child.isValid() && !child.getFileType().isBinary()
                    && child.getLength() <= MyTocPanel.MAX_FILE_BYTES
                    && seenFiles.add(child.getPath())) {
                out.add(new FileEntry(child, relPathOf(child, basePath)));
            }
        }
    }

    @Nullable
    static String readText(VirtualFile vf) {
        if (!vf.isValid()) {
            return null;
        }
        Document doc = FileDocumentManager.getInstance().getCachedDocument(vf);
        if (doc != null) {
            return doc.getText();
        }
        try {
            return VfsUtilCore.loadText(vf);
        } catch (IOException e) {
            return null;
        }
    }

    private static String relPathOf(VirtualFile vf, @Nullable String basePath) {
        String path = vf.getPath();
        if (basePath != null && !basePath.isEmpty()) {
            String bp = basePath.replace('\\', '/');
            if (!bp.endsWith("/")) {
                bp = bp + "/";
            }
            if (path.regionMatches(true, 0, bp, 0, bp.length())) {
                return path.substring(bp.length());
            }
        }
        return path;
    }

    private MyTocLinkResolver() {
    }
}