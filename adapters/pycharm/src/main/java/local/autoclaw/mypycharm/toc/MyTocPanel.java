package local.autoclaw.mypycharm.toc;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileDocumentManagerListener;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.ui.SimpleToolWindowPanel;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.vfs.VFileProperty;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent;
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.ui.ColoredTreeCellRenderer;
import com.intellij.ui.PopupHandler;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.Alarm;
import local.autoclaw.core.TocKt;
import local.autoclaw.core.TocMarker;
import local.autoclaw.core.TocNode;
import local.autoclaw.mypycharm.MyUi;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.Rectangle;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 大纲跳转树面板：扫描工作区注释里的 `toc[1.2][节点名]` 标记，按位置号组装成树
 * （对齐 VS Code 适配层的 toc.ts，解析/排序/占位逻辑都在 core 的 Toc.kt）。
 * 点击节点打开标记所在文件并定位到对应行。
 */
public final class MyTocPanel extends SimpleToolWindowPanel implements Disposable {
    private static final Logger LOG = Logger.getInstance(MyTocPanel.class);

    /** 扫描时排除的目录（与 VS Code 适配层保持一致）。 */
    private static final Set<String> EXCLUDED_DIRS = new HashSet<>(Arrays.asList(
            "node_modules", ".git", "__pycache__", ".venv", "venv", "dist", "out", "tmp",
            ".vs", "build", ".gradle", ".idea", ".kotlin", ".intellijPlatform", "target",
            "coverage", ".next", ".nuxt"));
    private static final long MAX_FILE_BYTES = 2L * 1024 * 1024;

    private final Project project;
    private final DefaultMutableTreeNode root = new DefaultMutableTreeNode();
    private final DefaultTreeModel model = new DefaultTreeModel(root);
    private final JTree tree = new JTree(model);
    private final Alarm refreshAlarm = new Alarm(Alarm.ThreadToUse.SWING_THREAD, this);
    private volatile int scanSeq = 0;

    public MyTocPanel(Project project, ToolWindow toolWindow) {
        super(true, true);
        this.project = project;

        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new Renderer());
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e) || e.getClickCount() != 1) {
                    return;
                }
                TreePath path = tree.getPathForLocation(e.getX(), e.getY());
                if (path == null || !(path.getLastPathComponent() instanceof TocTreeNode tn)) {
                    return;
                }
                // 点在展开/折叠箭头上时不跳转，交给 JTree 自己处理
                Rectangle bounds = tree.getPathBounds(path);
                if (bounds != null && tn.getChildCount() > 0 && e.getX() < bounds.x + 16) {
                    return;
                }
                openNode(tn);
            }
        });
        tree.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_ENTER) {
                    TreePath path = tree.getSelectionPath();
                    if (path != null && path.getLastPathComponent() instanceof TocTreeNode tn) {
                        openNode(tn);
                    }
                }
            }
        });

        // 不放工具栏（刷新入口在树右键菜单里）
        DefaultActionGroup popupGroup = new DefaultActionGroup();
        popupGroup.add(new RefreshAction());
        PopupHandler.installPopupMenu(tree, popupGroup, "MyPycharmTocPopup");
        setContent(new JBScrollPane(tree));

        // 编辑内容（含未保存）后自动刷新
        EditorFactory.getInstance().getEventMulticaster().addDocumentListener(new DocumentListener() {
            @Override
            public void documentChanged(@NotNull DocumentEvent event) {
                if (FileDocumentManager.getInstance().getFile(event.getDocument()) != null) {
                    scheduleRefresh();
                }
            }
        }, this);
        // 工具窗重新显示时自动刷新（切回面板也能看到最新状态）
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentShown(ComponentEvent e) {
                scheduleRefresh();
            }
        });
        // 保存文件后刷新
        project.getMessageBus().connect(this).subscribe(FileDocumentManagerListener.TOPIC,
                new FileDocumentManagerListener() {
                    @Override
                    public void afterDocumentSaved(@NotNull Document document) {
                        scheduleRefresh();
                    }
                });
        // 文件创建/删除/移动后刷新（保存内容变化由上面的 afterDocumentSaved 覆盖）
        project.getMessageBus().connect(this).subscribe(VirtualFileManager.VFS_CHANGES, new BulkFileListener() {
            @Override
            public void after(@NotNull List<? extends VFileEvent> events) {
                for (VFileEvent ev : events) {
                    if (isRelevantEvent(ev)) {
                        scheduleRefresh();
                        return;
                    }
                }
            }
        });

        refresh();
    }

    /** 重新扫描工作区并刷新树（后台执行，结果回到 EDT 更新）。 */
    public void refresh() {
        if (project.isDisposed()) {
            return;
        }
        final int seq = ++scanSeq;
        final String basePath = project.getBasePath();
        ProgressManager.getInstance().run(new Task.Backgroundable(project, "My Pycharm：扫描 TOC 标记", true) {
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                indicator.setIndeterminate(true);
                indicator.setText("枚举项目文件…");
                // 多模块项目的内容根可能互相嵌套（如项目根 + 子模块根），按路径长度取并集：
                // 被其他根包含的根直接跳过，避免同一文件被扫描多次、被误判成「位置重复」
                List<VirtualFile> scanRoots = ApplicationManager.getApplication().runReadAction(
                        (Computable<List<VirtualFile>>) () -> {
                            List<VirtualFile> all = new ArrayList<>(
                                    Arrays.asList(ProjectRootManager.getInstance(project).getContentRoots()));
                            all.sort(Comparator.comparingInt((VirtualFile f) -> f.getPath().length()));
                            List<VirtualFile> kept = new ArrayList<>();
                            List<String> keptPaths = new ArrayList<>();
                            for (VirtualFile r : all) {
                                String p = r.getPath().toLowerCase(Locale.ROOT);
                                boolean nested = false;
                                for (String k : keptPaths) {
                                    if (p.equals(k) || p.startsWith(k + "/")) {
                                        nested = true;
                                        break;
                                    }
                                }
                                if (!nested) {
                                    keptPaths.add(p);
                                    kept.add(r);
                                }
                            }
                            return kept;
                        });
                Set<String> seenFiles = new HashSet<>();
                List<FileEntry> files = new ArrayList<>();
                ApplicationManager.getApplication().runReadAction(() -> {
                    for (VirtualFile r : scanRoots) {
                        if (r.isValid()) {
                            collectFiles(r, files, basePath, seenFiles);
                        }
                    }
                });

                long started = System.currentTimeMillis();
                List<TocMarker> markers = new ArrayList<>();
                Map<String, VirtualFile> fileMap = new HashMap<>();
                for (FileEntry fe : files) {
                    if (indicator.isCanceled() || project.isDisposed() || seq != scanSeq) {
                        return;
                    }
                    String text = readText(fe.file());
                    if (text == null || !text.contains("toc[")) {
                        continue;
                    }
                    TocMarker[] found = TocKt.scanToc(text, fe.rel());
                    if (found.length > 0) {
                        markers.addAll(Arrays.asList(found));
                        fileMap.put(fe.rel(), fe.file());
                    }
                }
                TocNode[] treeRoots = TocKt.buildTocTree(markers.toArray(new TocMarker[0]));
                int fileCount = files.size();
                int markerCount = markers.size();
                int topCount = treeRoots.length;
                long elapsed = System.currentTimeMillis() - started;
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (project.isDisposed() || seq != scanSeq) {
                        return;
                    }
                    applyTree(treeRoots, fileMap);
                    LOG.info("[my-pycharm] [TOC] 扫描 " + fileCount + " 个文件，命中 " + markerCount
                            + " 条标记，顶层节点 " + topCount + " 个（" + elapsed + "ms）");
                });
            }
        });
    }

    private void applyTree(TocNode[] treeRoots, Map<String, VirtualFile> fileMap) {
        root.removeAllChildren();
        for (TocNode n : treeRoots) {
            root.add(buildNode(n, fileMap));
        }
        model.nodeStructureChanged(root);
        // 默认展开第一层
        for (int i = 0; i < root.getChildCount(); i++) {
            tree.expandPath(new TreePath(new Object[]{root, root.getChildAt(i)}));
        }
    }

    private static DefaultMutableTreeNode buildNode(TocNode n, Map<String, VirtualFile> fileMap) {
        TocTreeNode tn = new TocTreeNode(n, n.getFile() != null ? fileMap.get(n.getFile()) : null);
        for (TocNode child : n.getChildren()) {
            tn.add(buildNode(child, fileMap));
        }
        return tn;
    }

    /** 文件 + 相对项目基目录的路径（都在读锁里一次算好，后台线程只读字符串）。 */
    private record FileEntry(VirtualFile file, String rel) {
    }

    private static void collectFiles(VirtualFile dir, List<FileEntry> out, @Nullable String basePath,
                                     Set<String> seenFiles) {
        for (VirtualFile child : dir.getChildren()) {
            if (child.isDirectory()) {
                if (!child.is(VFileProperty.SYMLINK) && !EXCLUDED_DIRS.contains(child.getName())) {
                    collectFiles(child, out, basePath, seenFiles);
                }
            } else if (child.isValid() && !child.getFileType().isBinary() && child.getLength() <= MAX_FILE_BYTES
                    && seenFiles.add(child.getPath())) {
                out.add(new FileEntry(child, relPathOf(child, basePath)));
            }
        }
    }

    @Nullable
    private static String readText(VirtualFile vf) {
        return ApplicationManager.getApplication().runReadAction((Computable<String>) () -> {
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
        });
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

    private void openNode(TocTreeNode tn) {
        TocNode n = tn.node;
        if (n == null || n.getPlaceholder()) {
            return;
        }
        VirtualFile vf = tn.file;
        if (vf == null || !vf.isValid()) {
            MyUi.info(project, "My Pycharm：找不到 TOC 标记所在文件 " + n.getFile());
            return;
        }
        int line = Math.max(0, n.getLine() - 1);
        FileEditorManager.getInstance(project).openTextEditor(new OpenFileDescriptor(project, vf, line, 0), true);
        LOG.info("[my-pycharm] [TOC] 跳转 " + n.getFile() + ":" + n.getLine() + " [" + n.getPath() + "] " + n.getTitle());
    }

    /** 只关心文件创建/删除/移动/改名，且路径不在扫描排除目录里（避免 .git/构建产物抖动触发重扫）。 */
    private static boolean isRelevantEvent(VFileEvent e) {
        boolean kind = e instanceof VFileCreateEvent
                || e instanceof VFileDeleteEvent
                || e instanceof VFileMoveEvent
                || (e instanceof VFilePropertyChangeEvent p && VirtualFile.PROP_NAME.equals(p.getPropertyName()));
        if (!kind) {
            return false;
        }
        for (String part : e.getPath().replace('\\', '/').split("/")) {
            if (EXCLUDED_DIRS.contains(part)) {
                return false;
            }
        }
        return true;
    }

    private void scheduleRefresh() {
        if (project.isDisposed() || refreshAlarm.isDisposed()) {
            return;
        }
        refreshAlarm.cancelAllRequests();
        refreshAlarm.addRequest(() -> {
            if (!project.isDisposed()) {
                refresh();
            }
        }, 800);
    }

    @Override
    public void dispose() {
        scanSeq++;
        refreshAlarm.cancelAllRequests();
    }

    /** 树节点：core 的 TocNode + 扫描时记录的 VirtualFile（占位节点没有）。 */
    static final class TocTreeNode extends DefaultMutableTreeNode {
        final TocNode node;
        final VirtualFile file;

        TocTreeNode(TocNode node, @Nullable VirtualFile file) {
            this.node = node;
            this.file = file;
        }

        @Override
        public String toString() {
            return node != null ? node.getTitle() : "";
        }
    }

    private final class RefreshAction extends AnAction {
        RefreshAction() {
            super("刷新", "重新扫描工作区里的 toc 标记", AllIcons.Actions.Refresh);
        }

        @Override
        public ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void update(@NotNull AnActionEvent e) {
            e.getPresentation().setEnabled(!project.isDisposed());
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            refresh();
        }
    }

    private static final class Renderer extends ColoredTreeCellRenderer {
        @Override
        public void customizeCellRenderer(@NotNull JTree tree, Object value, boolean selected,
                                          boolean expanded, boolean leaf, int row, boolean hasFocus) {
            if (!(value instanceof TocTreeNode tn) || tn.node == null) {
                return;
            }
            TocNode n = tn.node;
            if (n.getPlaceholder()) {
                // 节点名前带位置序号（如「3 未命名」）；不显示图标
                append(n.getPath() + " " + n.getTitle(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
                append("  占位（缺少对应标记）", SimpleTextAttributes.GRAYED_ATTRIBUTES);
                setToolTipText("位置 [" + n.getPath() + "] 没有对应的 toc[" + n.getPath() + "][节点名] 标记");
                return;
            }
            append(n.getPath() + " " + n.getTitle(), SimpleTextAttributes.REGULAR_ATTRIBUTES);
            append("  " + n.getFile() + ":" + n.getLine(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
            if (n.getDuplicates() > 0) {
                append("  位置重复 ×" + (n.getDuplicates() + 1), SimpleTextAttributes.ERROR_ATTRIBUTES);
            }
            setToolTipText("[" + n.getPath() + "] " + n.getTitle() + " — " + n.getFile() + ":" + n.getLine());
        }
    }
}