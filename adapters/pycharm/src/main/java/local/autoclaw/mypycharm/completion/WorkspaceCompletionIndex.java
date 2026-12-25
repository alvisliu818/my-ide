package local.autoclaw.mypycharm.completion;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.vfs.VFileProperty;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.jetbrains.python.psi.PyClass;
import com.jetbrains.python.psi.PyForStatement;
import com.jetbrains.python.psi.PyFunction;
import com.jetbrains.python.psi.PyTargetExpression;
import com.jetbrains.python.psi.PyWhileStatement;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 工作区路径/符号索引：供 `[[` 混排补全使用（PyCharm 端，Python 符号走 PSI）。 */
final class WorkspaceCompletionIndex {
    private static final Set<String> EXCLUDE_DIRS = Set.of(
            "node_modules", ".git", "__pycache__", ".venv", "venv", "dist", "out", "tmp", ".vs", ".idea");
    private static final Set<String> PY_EXTS = Set.of("py", "pyw", "pyi");
    private static final int MAX_DIRS = 800;
    private static final int MAX_FILES = 2000;
    private static final int MAX_SYMBOLS = 2500;
    private static final int MAX_DIR_FILES = 200;
    private static final long SYMBOL_CACHE_MS = 900;

    static final class DirEntry {
        final String rel;
        final String abs;

        DirEntry(String rel, String abs) {
            this.rel = rel;
            this.abs = abs;
        }
    }

    static final class FileEntry {
        final String rel;
        final String abs;
        final VirtualFile vf;

        FileEntry(String rel, String abs, VirtualFile vf) {
            this.rel = rel;
            this.abs = abs;
            this.vf = vf;
        }
    }

    static final class SymbolEntry {
        final String name;
        final String kind;
        final int line;
        final String relPath;
        final String preview;

        SymbolEntry(String name, String kind, int line, String relPath, String preview) {
            this.name = name;
            this.kind = kind;
            this.line = line;
            this.relPath = relPath;
            this.preview = preview == null ? "" : preview;
        }
    }

    static final class Entries {
        final List<DirEntry> dirs = new ArrayList<>();
        final List<FileEntry> files = new ArrayList<>();
    }

    private static Project cachedProject;
    private static String cachedRootKey = "";
    private static long cachedAt;
    private static List<SymbolEntry> cachedSymbols = List.of();

    private WorkspaceCompletionIndex() {
    }

    static List<VirtualFile> contentRoots(Project project, PsiFile originalFile) {
        List<VirtualFile> roots = new ArrayList<>();
        try {
            for (VirtualFile v : ProjectRootManager.getInstance(project).getContentRoots()) {
                if (v != null && v.isDirectory()) {
                    roots.add(v);
                }
            }
        } catch (Exception ignore) {
        }
        VirtualFile base = originalFile != null ? originalFile.getVirtualFile() : null;
        if (roots.isEmpty() && base != null) {
            VirtualFile top = base;
            VirtualFile p;
            while ((p = top.getParent()) != null) {
                top = p;
            }
            if (top.isDirectory()) {
                roots.add(top);
            }
        }
        return roots;
    }

    static Entries scanEntries(Project project, PsiFile originalFile) {
        Entries out = new Entries();
        List<VirtualFile> roots = contentRoots(project, originalFile);
        int[] count = new int[]{0};
        for (VirtualFile root : roots) {
            Path rootPath = Path.of(root.getPath());
            try {
                Files.walkFileTree(rootPath, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                        if (dir.equals(rootPath)) {
                            return FileVisitResult.CONTINUE;
                        }
                        if (count[0] >= MAX_DIRS + MAX_FILES) {
                            return FileVisitResult.TERMINATE;
                        }
                        String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                        if (EXCLUDE_DIRS.contains(name)) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        String rel = rootPath.relativize(dir).toString().replace('\\', '/') + "/";
                        out.dirs.add(new DirEntry(rel, dir.toString()));
                        count[0]++;
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        if (!attrs.isRegularFile() || count[0] >= MAX_DIRS + MAX_FILES) {
                            return count[0] >= MAX_DIRS + MAX_FILES
                                    ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
                        }
                        String rel = rootPath.relativize(file).toString().replace('\\', '/');
                        VirtualFile vf = root.findFileByRelativePath(rel);
                        out.files.add(new FileEntry(rel, file.toString(), vf));
                        count[0]++;
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException exc) {
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (Exception ignore) {
            }
            if (count[0] >= MAX_DIRS + MAX_FILES) {
                break;
            }
        }
        return out;
    }

    /** 解析路径为文件或目录（目录也会返回）。 */
    static VirtualFile resolveTargetPath(Project project, PsiFile originalFile, String pathPart) {
        if (pathPart == null) {
            return null;
        }
        String p = pathPart.trim().replace('\\', '/');
        if (p.isEmpty()) {
            return null;
        }
        if (p.startsWith("./") || p.startsWith("../") || p.equals(".") || p.equals("..")) {
            VirtualFile base = originalFile != null ? originalFile.getVirtualFile() : null;
            if (base == null) {
                return null;
            }
            VirtualFile cur = base.getParent();
            for (String seg : p.split("/")) {
                if (seg.isEmpty() || ".".equals(seg)) {
                    continue;
                }
                if ("..".equals(seg)) {
                    if (cur != null) {
                        cur = cur.getParent();
                    }
                } else if (cur != null) {
                    cur = cur.findChild(seg);
                }
                if (cur == null) {
                    return null;
                }
            }
            return cur;
        }
        String lookup = p;
        while (lookup.endsWith("/") && lookup.length() > 1) {
            lookup = lookup.substring(0, lookup.length() - 1);
        }
        for (VirtualFile root : contentRoots(project, originalFile)) {
            VirtualFile vf = root.findFileByRelativePath(lookup);
            if (vf != null) {
                return vf;
            }
        }
        return null;
    }

    static VirtualFile resolveTargetFile(Project project, PsiFile originalFile, String pathPart) {
        VirtualFile target = resolveTargetPath(project, originalFile, pathPart);
        return target != null && !target.isDirectory() ? target : null;
    }

    /** 列出目录下（递归）的 Python 文件，按相对路径排序，最多 MAX_DIR_FILES 个。 */
    static List<VirtualFile> pythonFilesUnder(VirtualFile dir) {
        List<VirtualFile> out = new ArrayList<>();
        if (dir == null || !dir.isDirectory()) {
            return out;
        }
        ArrayDeque<VirtualFile> queue = new ArrayDeque<>();
        queue.add(dir);
        while (!queue.isEmpty() && out.size() < MAX_DIR_FILES) {
            VirtualFile d = queue.removeFirst();
            VirtualFile[] children = d.getChildren();
            Arrays.sort(children, Comparator.comparing(VirtualFile::getName, String.CASE_INSENSITIVE_ORDER));
            for (VirtualFile c : children) {
                if (c.is(VFileProperty.SYMLINK)) {
                    continue;
                }
                if (c.isDirectory()) {
                    if (!EXCLUDE_DIRS.contains(c.getName())) {
                        queue.addLast(c);
                    }
                    continue;
                }
                String ext = c.getExtension();
                if (ext != null && PY_EXTS.contains(ext.toLowerCase(Locale.ROOT))) {
                    out.add(c);
                    if (out.size() >= MAX_DIR_FILES) {
                        break;
                    }
                }
            }
        }
        out.sort(Comparator.comparing(VirtualFile::getPath, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    static List<SymbolEntry> fileSymbols(Project project, VirtualFile file) {
        if (file == null || file.isDirectory()) {
            return List.of();
        }
        String ext = file.getExtension();
        if (ext == null || !PY_EXTS.contains(ext.toLowerCase(Locale.ROOT))) {
            return List.of();
        }
        try {
            PsiFile psi = PsiManager.getInstance(project).findFile(file);
            if (psi == null) {
                return List.of();
            }
            Document doc = PsiDocumentManager.getInstance(project).getDocument(psi);
            if (doc == null) {
                doc = FileDocumentManager.getInstance().getDocument(file);
            }
            List<SymbolEntry> out = collectSymbols(psi, doc, "");
            out.sort(Comparator.comparingInt(s -> s.line));
            return out;
        } catch (Exception ignore) {
            return List.of();
        }
    }

    static List<SymbolEntry> scanWorkspaceSymbols(Project project, PsiFile originalFile, Entries entries) {
        List<VirtualFile> roots = contentRoots(project, originalFile);
        StringBuilder key = new StringBuilder();
        for (VirtualFile r : roots) {
            key.append(r.getPath()).append('|');
        }
        long now = System.currentTimeMillis();
        if (cachedProject == project && cachedRootKey.equals(key.toString()) && now - cachedAt < SYMBOL_CACHE_MS) {
            return cachedSymbols;
        }
        List<SymbolEntry> out = new ArrayList<>();
        Set<String> seenTargets = new HashSet<>();
        int fileCount = 0;
        for (FileEntry fe : entries.files) {
            if (fe.vf == null) {
                continue;
            }
            String ext = fe.vf.getExtension();
            if (ext == null || !PY_EXTS.contains(ext.toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (fileCount++ >= 500) {
                break;
            }
            for (SymbolEntry s : fileSymbols(project, fe.vf)) {
                String target = fe.rel + ":" + s.name;
                if (!seenTargets.add(target)) {
                    continue;
                }
                out.add(new SymbolEntry(s.name, s.kind, s.line, fe.rel, s.preview));
                if (out.size() >= MAX_SYMBOLS) {
                    break;
                }
            }
            if (out.size() >= MAX_SYMBOLS) {
                break;
            }
        }
        cachedProject = project;
        cachedRootKey = key.toString();
        cachedAt = now;
        cachedSymbols = out;
        return out;
    }

    private static List<SymbolEntry> collectSymbols(PsiFile psi, Document doc, String relPath) {
        List<SymbolEntry> out = new ArrayList<>();
        try {
            for (PyClass c : PsiTreeUtil.findChildrenOfType(psi, PyClass.class)) {
                addSymbol(out, doc, relPath, c.getName(), "class", c.getTextOffset());
            }
            for (PyFunction f : PsiTreeUtil.findChildrenOfType(psi, PyFunction.class)) {
                addSymbol(out, doc, relPath, f.getName(), "function", f.getTextOffset());
            }
            for (PyForStatement f : PsiTreeUtil.findChildrenOfType(psi, PyForStatement.class)) {
                addLoop(out, doc, relPath, f.getTextOffset());
            }
            for (PyWhileStatement w : PsiTreeUtil.findChildrenOfType(psi, PyWhileStatement.class)) {
                addLoop(out, doc, relPath, w.getTextOffset());
            }
            for (PyTargetExpression v : PsiTreeUtil.findChildrenOfType(psi, PyTargetExpression.class)) {
                addSymbol(out, doc, relPath, v.getName(), "variable", v.getTextOffset());
            }
        } catch (Exception ignore) {
        }
        return out;
    }

    private static void addSymbol(List<SymbolEntry> out, Document doc, String relPath, String name, String kind, int offset) {
        if (name == null || name.isBlank()) {
            return;
        }
        int line = lineNumber(doc, offset);
        out.add(new SymbolEntry(name, kind, line, relPath, linePreview(doc, line)));
    }

    private static void addLoop(List<SymbolEntry> out, Document doc, String relPath, int offset) {
        int line = lineNumber(doc, offset);
        out.add(new SymbolEntry(String.valueOf(line), "loop", line, relPath, linePreview(doc, line)));
    }

    private static int lineNumber(Document doc, int offset) {
        if (doc == null) {
            return 1;
        }
        try {
            return doc.getLineNumber(Math.max(0, Math.min(offset, doc.getTextLength()))) + 1;
        } catch (Exception ignore) {
            return 1;
        }
    }

    private static String linePreview(Document doc, int line) {
        if (doc == null || line < 1) {
            return "";
        }
        try {
            int start = doc.getLineStartOffset(line - 1);
            int end = doc.getLineEndOffset(line - 1);
            String s = doc.getText().substring(start, end).trim().replace('\t', ' ');
            return s.length() > 120 ? s.substring(0, 120) + "…" : s;
        } catch (Exception ignore) {
            return "";
        }
    }

    static List<String> fileLines(Project project, VirtualFile file) {
        List<String> lines = new ArrayList<>();
        if (file == null || file.isDirectory()) {
            return lines;
        }
        try {
            PsiFile psi = PsiManager.getInstance(project).findFile(file);
            Document doc = null;
            if (psi != null) {
                doc = PsiDocumentManager.getInstance(project).getDocument(psi);
            }
            if (doc == null) {
                doc = FileDocumentManager.getInstance().getDocument(file);
            }
            String text;
            if (doc != null) {
                text = doc.getText();
            } else {
                text = new String(file.contentsToByteArray(), StandardCharsets.UTF_8);
            }
            String[] arr = text.split("\n", -1);
            for (String s : arr) {
                lines.add(s.endsWith("\r") ? s.substring(0, s.length() - 1) : s);
            }
        } catch (Exception ignore) {
        }
        return lines;
    }

    static String kindLabel(String kind) {
        if ("function".equals(kind)) {
            return "函数";
        }
        if ("class".equals(kind)) {
            return "类";
        }
        if ("variable".equals(kind)) {
            return "变量";
        }
        if ("loop".equals(kind)) {
            return "循环";
        }
        return kind == null ? "" : kind;
    }
}