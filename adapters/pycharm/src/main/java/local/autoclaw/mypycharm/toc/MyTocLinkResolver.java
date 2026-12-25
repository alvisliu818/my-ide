package local.autoclaw.mypycharm.toc;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VFileProperty;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.util.CachedValue;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import local.autoclaw.core.TocKt;
import local.autoclaw.core.TocMarker;
import local.autoclaw.core.TocNode;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把 Markdown 跳转链接里的 `toc:2.3` 解析为实际写入定义 `(toc:2.3:节点名)` 或 `toc[2.3]` 的文件对应行 PSI 元素。
 * 项目级索引按 PSI/VFS 修改自动失效缓存，Ctrl+Click 不会重复全量扫描。
 */
final class MyTocLinkResolver {
    private static final Key<CachedValue<Map<String, Hit>>> INDEX_KEY =
            Key.create("myPycharm.tocLinkIndex");

    private record Hit(String absPath, int line, String title) {
    }

    private record FileEntry(VirtualFile file, String rel) {
    }

    @Nullable
    static PsiElement resolve(@NotNull Project project, @NotNull String tocPath) {
        if (project.isDisposed()) {
            return null;
        }
        return ApplicationManager.getApplication().runReadAction((Computable<PsiElement>) () -> {
            if (project.isDisposed()) {
                return null;
            }
            Map<String, Hit> index = cachedIndex(project);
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
            PsiElement element = psiFile.findElementAt(offset);
            return element != null ? element : psiFile;
        });
    }

    private static Map<String, Hit> cachedIndex(Project project) {
        return CachedValuesManager.getManager(project).getCachedValue(
                project,
                INDEX_KEY,
                () -> CachedValueProvider.Result.create(
                        buildIndex(project),
                        PsiModificationTracker.getInstance(project),
                        VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS),
                false);
    }

    private static Map<String, Hit> buildIndex(Project project) {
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
            if (text == null || (!text.contains("toc[") && !text.contains("toc:"))) {
                continue;
            }
            TocMarker[] found = TocKt.scanToc(text, fe.rel());
            if (found.length > 0) {
                for (TocMarker marker : found) {
                    markers.add(marker);
                }
                absByRel.put(fe.rel(), fe.file().getPath());
            }
        }
        TocNode[] roots = TocKt.buildTocTree(markers.toArray(new TocMarker[0]));
        Map<String, Hit> index = new HashMap<>();
        collectIndex(roots, absByRel, index);
        return index;
    }

    private static void collectIndex(TocNode[] nodes, Map<String, String> absByRel, Map<String, Hit> index) {
        if (nodes == null) {
            return;
        }
        for (TocNode n : nodes) {
            if (!n.getPlaceholder() && n.getFile() != null) {
                String absPath = absByRel.get(n.getFile());
                if (absPath != null && !index.containsKey(n.getPath())) {
                    index.put(n.getPath(), new Hit(absPath, n.getLine(), n.getTitle()));
                }
            }
            collectIndex(n.getChildren(), absByRel, index);
        }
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
    private static String readText(VirtualFile vf) {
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