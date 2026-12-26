package local.autoclaw.mypycharm.toc;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.VisualPosition;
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
import com.intellij.openapi.ui.Messages;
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
import local.autoclaw.core.TocEditPlan;
import local.autoclaw.core.TocKt;
import local.autoclaw.core.TocLocateResult;
import local.autoclaw.core.TocMarker;
import local.autoclaw.core.TocNode;
import local.autoclaw.core.TocOccurrence;
import local.autoclaw.core.TocPathChange;
import local.autoclaw.core.TocTextEdit;
import local.autoclaw.mypycharm.MyUi;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.DropMode;
import javax.swing.JComponent;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.Component;
import java.awt.KeyboardFocusManager;
import java.awt.Rectangle;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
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
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 大纲跳转树面板：扫描工作区文件里的 toc 定义 `(toc:1.2:节点名)`，
 * 按位置号组装成树（对齐 VS Code 适配层的 toc.ts，解析/排序/占位/编辑逻辑都在 core 的 Toc.kt）。
 * Markdown 跳转链接 `[节点名](toc:1.2)` 只用于跳转与随序号改写，不产生节点。
 * 点击节点打开定义所在文件并定位到对应行（单击保持树焦点与选中，双击/回车把焦点移到编辑器）。
 * 支持多选、Tab/Shift+Tab 缩进/取消缩进、拖拽排序，并自动改写所有受影响定义与 Markdown 跳转链接的序号。
 */
public final class MyTocPanel extends SimpleToolWindowPanel implements Disposable {
    private static final Logger LOG = Logger.getInstance(MyTocPanel.class);

    /** 扫描时排除的目录（与 VS Code 适配层保持一致）。 */
    static final Set<String> EXCLUDED_DIRS = new HashSet<>(Arrays.asList(
            "node_modules", ".git", "__pycache__", ".venv", "venv", "dist", "out", "tmp",
            ".vs", "build", ".gradle", ".idea", ".kotlin", ".intellijPlatform", "target",
            "coverage", ".next", ".nuxt"));
    static final long MAX_FILE_BYTES = 2L * 1024 * 1024;
    private static final String TOC_DRAG_PREFIX = "my-pycharm-toc:";

    private final Project project;
    private final DefaultMutableTreeNode root = new DefaultMutableTreeNode();
    private final DefaultTreeModel model = new DefaultTreeModel(root);
    private final JTree tree = new JTree(model);
    private final Alarm refreshAlarm = new Alarm(Alarm.ThreadToUse.SWING_THREAD, this);
    private volatile int scanSeq = 0;
    /** 最近一次扫描/调整后的树与文件映射（只在 EDT 读用于编辑） */
    private TocNode[] currentRoots = new TocNode[0];
    private Map<String, VirtualFile> currentFileMap = new HashMap<>();
    /** 结构调整后要在重建树时选中的新位置号列表 */
    private List<String> pendingSelection;
    private boolean initialized = false;

    public MyTocPanel(Project project, ToolWindow toolWindow) {
        super(true, true);
        this.project = project;

        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);
        tree.setFocusTraversalKeysEnabled(false);
        tree.setCellRenderer(new Renderer());
        tree.setDragEnabled(true);
        tree.setDropMode(DropMode.ON_OR_INSERT);
        tree.setTransferHandler(new TocTransferHandler());
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) {
                    return;
                }
                // Ctrl/Shift 点击用于多选，不跳转
                if (e.isControlDown() || e.isShiftDown() || e.isMetaDown()) {
                    return;
                }
                if (e.getClickCount() > 2) {
                    return;
                }
                TreePath path = tree.getPathForLocation(e.getX(), e.getY());
                if (path == null) {
                    return;
                }
                Object last = path.getLastPathComponent();
                if (last instanceof TocOccurrenceNode occurrenceNode) {
                    openOccurrence(occurrenceNode, e.getClickCount() >= 2);
                    return;
                }
                if (!(last instanceof TocTreeNode tn)) {
                    return;
                }
                // 点在展开/折叠箭头上时不跳转，交给 JTree 自己处理
                Rectangle bounds = tree.getPathBounds(path);
                if (bounds != null && tn.getChildCount() > 0 && e.getX() < bounds.x + 16) {
                    return;
                }
                // 单击跳转但不抢走树焦点（选中保持，可继续 Tab/Shift+Tab/拖拽）；双击把焦点移到编辑器
                openNode(tn, e.getClickCount() >= 2);
            }
        });
        tree.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                int code = e.getKeyCode();
                if (code == KeyEvent.VK_TAB) {
                    e.consume();
                    if (e.isShiftDown()) {
                        outdentSelected();
                    } else {
                        indentSelected();
                    }
                    return;
                }
                if (code == KeyEvent.VK_ENTER) {
                    TreePath[] paths = tree.getSelectionPaths();
                    if (paths != null) {
                        for (TreePath path : paths) {
                            Object last = path.getLastPathComponent();
                            if (last instanceof TocOccurrenceNode occurrenceNode) {
                                openOccurrence(occurrenceNode, true);
                                break;
                            }
                            if (last instanceof TocTreeNode tn
                                    && tn.node != null && !tn.node.getPlaceholder()) {
                                openNode(tn, true);
                                break;
                            }
                        }
                    }
                    e.consume();
                }
            }
        });

        // 定位按钮由工具窗放到标题栏（上面一栏）；刷新、缩进/取消缩进等编辑入口在树右键菜单里（Tab/Shift+Tab 快捷键直接操作）
        DefaultActionGroup popupGroup = new DefaultActionGroup();
        popupGroup.add(new IndentAction());
        popupGroup.add(new OutdentAction());
        popupGroup.add(new ShiftDownAction());
        popupGroup.add(new SetNumberAction());
        popupGroup.add(new RenumberAction());
        popupGroup.addSeparator();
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
                    if (text == null || !text.contains("toc:")) {
                        continue;
                    }
                    TocMarker[] found = TocKt.scanToc(text, fe.rel());
                    if (found.length > 0) {
                        markers.addAll(Arrays.asList(found));
                    }
                    // 跳转链接所在文件即使没有定义也要纳入改写范围（改序号时同步更新链接目标）
                    fileMap.put(fe.rel(), fe.file());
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
        // 记录当前选中/展开状态（或有结构调整后的新选中位置号）
        List<String> desiredSelection;
        if (pendingSelection != null) {
            desiredSelection = new ArrayList<>(pendingSelection);
            pendingSelection = null;
        } else {
            desiredSelection = selectedPaths();
        }
        Set<String> expanded = new LinkedHashSet<>();
        if (initialized) {
            Enumeration<TreePath> en = tree.getExpandedDescendants(new TreePath(root));
            if (en != null) {
                while (en.hasMoreElements()) {
                    TreePath tp = en.nextElement();
                    Object last = tp.getLastPathComponent();
                    if (last instanceof TocTreeNode tn && tn.node != null) {
                        expanded.add(tn.node.getPath());
                    }
                }
            }
        }

        currentRoots = treeRoots;
        currentFileMap = fileMap;
        root.removeAllChildren();
        for (TocNode n : treeRoots) {
            root.add(buildNode(n, fileMap));
        }
        model.nodeStructureChanged(root);

        if (!initialized) {
            // 首次扫描默认展开第一层
            for (int i = 0; i < root.getChildCount(); i++) {
                Object c = root.getChildAt(i);
                if (c instanceof TocTreeNode tn && tn.node != null) {
                    expanded.add(tn.node.getPath());
                }
            }
            initialized = true;
        }
        // 位置重复的节点自动展开，把每一处「同位置」标记都展示出来
        collectDuplicatePaths(treeRoots, expanded);
        // 选中节点的所有祖先路径都展开，保证选中项可见
        for (String p : desiredSelection) {
            int dot = p.indexOf('.');
            while (dot > 0) {
                expanded.add(p.substring(0, dot));
                dot = p.indexOf('.', dot + 1);
            }
        }
        for (String ep : expanded) {
            DefaultMutableTreeNode dn = findNodeByPath(ep);
            if (dn != null) {
                tree.expandPath(new TreePath(dn.getPath()));
            }
        }
        List<TreePath> selection = new ArrayList<>();
        for (String p : desiredSelection) {
            DefaultMutableTreeNode dn = findNodeByPath(p);
            if (dn != null) {
                selection.add(new TreePath(dn.getPath()));
            }
        }
        if (!selection.isEmpty()) {
            tree.setSelectionPaths(selection.toArray(new TreePath[0]));
            tree.scrollPathToVisible(selection.get(0));
        } else {
            tree.clearSelection();
        }
    }

    private static DefaultMutableTreeNode buildNode(TocNode n, Map<String, VirtualFile> fileMap) {
        TocTreeNode tn = new TocTreeNode(n, n.getFile() != null ? fileMap.get(n.getFile()) : null);
        // 位置重复时把其余几处标记作为可点击的「同位置」子项展示（第一条就是主节点本身）
        TocOccurrence[] occurrences = n.getOccurrences();
        if (occurrences != null) {
            for (int i = 1; i < occurrences.length; i++) {
                TocOccurrence occ = occurrences[i];
                tn.add(new TocOccurrenceNode(n.getPath(), occ, fileMap.get(occ.getFile())));
            }
        }
        for (TocNode child : n.getChildren()) {
            tn.add(buildNode(child, fileMap));
        }
        return tn;
    }

    private static void collectDuplicatePaths(TocNode[] nodes, Set<String> out) {
        for (TocNode n : nodes) {
            if (n.getDuplicates() > 0) {
                out.add(n.getPath());
            }
            collectDuplicatePaths(n.getChildren(), out);
        }
    }

    @Nullable
    private static TocTreeNode firstTocChildFrom(DefaultMutableTreeNode parent, int from) {
        for (int i = Math.max(0, from); i < parent.getChildCount(); i++) {
            if (parent.getChildAt(i) instanceof TocTreeNode tn) {
                return tn;
            }
        }
        return null;
    }

    @Nullable
    private DefaultMutableTreeNode findNodeByPath(String path) {
        for (int i = 0; i < root.getChildCount(); i++) {
            DefaultMutableTreeNode found = findNodeByPath((DefaultMutableTreeNode) root.getChildAt(i), path);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @Nullable
    private static DefaultMutableTreeNode findNodeByPath(DefaultMutableTreeNode node, String path) {
        if (node instanceof TocTreeNode tn && tn.node != null && tn.node.getPath().equals(path)) {
            return node;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            DefaultMutableTreeNode found = findNodeByPath((DefaultMutableTreeNode) node.getChildAt(i), path);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private List<String> selectedPaths() {
        List<String> out = new ArrayList<>();
        TreePath[] paths = tree.getSelectionPaths();
        if (paths != null) {
            for (TreePath tp : paths) {
                if (tp.getLastPathComponent() instanceof TocTreeNode tn && tn.node != null) {
                    out.add(tn.node.getPath());
                }
            }
        }
        return out;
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

    /** 工具栏「定位」：在编辑器里时按当前光标行定位所属 TOC 节点；否则按激活文件可视区域顶部定位。 */
    private void locateCurrent() {
        if (project.isDisposed()) {
            return;
        }
        Editor editor = FileEditorManager.getInstance(project).getSelectedTextEditor();
        if (editor == null) {
            MyUi.info(project, "My Pycharm：当前没有激活的文本编辑器");
            return;
        }
        VirtualFile vf = FileDocumentManager.getInstance().getFile(editor.getDocument());
        if (vf == null) {
            MyUi.info(project, "My Pycharm：当前激活的编辑器没有对应文件");
            return;
        }
        String rel = relPathOf(vf, project.getBasePath());
        boolean editing = isEditorFocused(editor);
        int line;
        String mode;
        if (editing) {
            line = editor.getCaretModel().getLogicalPosition().line + 1;
            mode = "光标";
        } else {
            Rectangle area = editor.getScrollingModel().getVisibleArea();
            int visualTop = editor.yToVisualLine(area.y);
            int logicalTop = editor.visualToLogicalPosition(new VisualPosition(Math.max(0, visualTop), 0)).line;
            line = Math.max(1, logicalTop + 1);
            mode = "可视位置";
        }
        TocLocateResult hit = TocKt.locateTocNode(currentRoots, rel, line);
        if (hit == null) {
            MyUi.info(project, "My Pycharm：当前文件里没有可定位的 TOC 节点（" + rel + "）");
            return;
        }
        DefaultMutableTreeNode target = findLocateTarget(hit);
        if (target == null) {
            MyUi.info(project, "My Pycharm：找不到 TOC 节点 " + hit.getPath());
            return;
        }
        TreePath tp = new TreePath(target.getPath());
        tree.makeVisible(tp);
        tree.setSelectionPath(tp);
        tree.scrollPathToVisible(tp);
        LOG.info("[my-pycharm] [TOC] 定位（" + mode + "）" + rel + ":" + line + " -> " + hit.getPath()
                + " " + hit.getTitle() + "（定义 " + hit.getFile() + ":" + hit.getLine() + "）");
    }

    private static boolean isEditorFocused(Editor editor) {
        Component focus = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        return focus != null && SwingUtilities.isDescendingFrom(focus, editor.getContentComponent());
    }

    @Nullable
    private DefaultMutableTreeNode findLocateTarget(TocLocateResult hit) {
        DefaultMutableTreeNode main = findNodeByPath(hit.getPath());
        if (main == null) {
            return null;
        }
        if (hit.getOccurrenceIndex() > 0) {
            for (int i = 0; i < main.getChildCount(); i++) {
                Object child = main.getChildAt(i);
                if (child instanceof TocOccurrenceNode on
                        && on.occurrence.getFile().equals(hit.getFile())
                        && on.occurrence.getLine() == hit.getLine()) {
                    return on;
                }
            }
        }
        return main;
    }

    private void openNode(TocTreeNode tn, boolean focusEditor) {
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
        FileEditorManager.getInstance(project).openTextEditor(
                new OpenFileDescriptor(project, vf, line, 0), focusEditor);
        LOG.info("[my-pycharm] [TOC] 跳转 " + n.getFile() + ":" + n.getLine()
                + " [" + n.getPath() + "] " + n.getTitle() + (focusEditor ? "（聚焦编辑器）" : ""));
    }

    private void openOccurrence(TocOccurrenceNode on, boolean focusEditor) {
        TocOccurrence occ = on.occurrence;
        VirtualFile vf = on.file;
        if (vf == null || !vf.isValid()) {
            MyUi.info(project, "My Pycharm：找不到 TOC 标记所在文件 " + occ.getFile());
            return;
        }
        int line = Math.max(0, occ.getLine() - 1);
        FileEditorManager.getInstance(project).openTextEditor(
                new OpenFileDescriptor(project, vf, line, 0), focusEditor);
        LOG.info("[my-pycharm] [TOC] 跳转同位置 " + occ.getFile() + ":" + occ.getLine()
                + " [" + on.path + "] " + occ.getTitle() + (focusEditor ? "（聚焦编辑器）" : ""));
    }

    // —— 树结构编辑：缩进 / 取消缩进 / 拖拽排序，自动改写标记序号 ——

    private void indentSelected() {
        if (project.isDisposed()) {
            return;
        }
        List<String> selected = selectedPaths();
        if (selected.isEmpty()) {
            return;
        }
        TocEditPlan plan = TocKt.editTocIndent(currentRoots, selected.toArray(new String[0]));
        applyPlan(plan, selected);
    }

    private void outdentSelected() {
        if (project.isDisposed()) {
            return;
        }
        List<String> selected = selectedPaths();
        if (selected.isEmpty()) {
            return;
        }
        TocEditPlan plan = TocKt.editTocOutdent(currentRoots, selected.toArray(new String[0]));
        applyPlan(plan, selected);
    }

    /** 右键「下移并空出序号…」：把当前节点及后续同级节点（含后代）序号整体下移 N，中间空出 N 个空号。 */
    private void shiftDownSelected() {
        if (project.isDisposed()) {
            return;
        }
        List<String> selected = selectedPaths();
        if (selected.isEmpty()) {
            return;
        }
        String target = selected.get(0);
        String input = Messages.showInputDialog(project,
                "往下移几个序号（中间空出同样数量的空号），后面的同级节点及其后代也会同步改序号：",
                "下移并空出序号", Messages.getQuestionIcon(), "1", null);
        if (input == null) {
            return;
        }
        int gap;
        try {
            gap = Integer.parseInt(input.trim());
        } catch (NumberFormatException ex) {
            MyUi.info(project, "My Pycharm：请输入大于 0 的整数");
            return;
        }
        if (gap <= 0) {
            MyUi.info(project, "My Pycharm：请输入大于 0 的整数");
            return;
        }
        TocEditPlan plan = TocKt.editTocShiftDown(currentRoots, target, gap);
        applyPlan(plan, List.of(target));
    }

    /** 右键「改序号…」：输入新的同级序号（支持 0 和负数），只改该节点末段，后代前缀与跳转链接同步改写。 */
    private void setNumberSelected() {
        if (project.isDisposed()) {
            return;
        }
        List<String> selected = selectedPaths();
        if (selected.size() != 1) {
            MyUi.info(project, "My Pycharm：请选择一个要改序号的 TOC 节点");
            return;
        }
        String target = selected.get(0);
        int dot = target.lastIndexOf('.');
        String currentNumber = dot >= 0 ? target.substring(dot + 1) : target;
        String input = Messages.showInputDialog(project,
                "输入新的同级序号（支持 0 和负数，也可填完整位置号；子节点前缀和所有跳转链接会同步改写）：",
                "修改节点序号", Messages.getQuestionIcon(), currentNumber, null);
        if (input == null) {
            return;
        }
        String trimmed = input.trim();
        if (dot >= 0) {
            String parentPrefix = target.substring(0, dot + 1);
            if (trimmed.startsWith(parentPrefix)) {
                trimmed = trimmed.substring(parentPrefix.length());
            }
        }
        int newNumber;
        try {
            newNumber = Integer.parseInt(trimmed);
        } catch (NumberFormatException ex) {
            MyUi.info(project, "My Pycharm：请输入整数（支持 0 和负数）");
            return;
        }
        TocEditPlan plan = TocKt.editTocSetNumber(currentRoots, target, newNumber);
        applyPlan(plan, List.of(target));
    }

    /** 右键「重新编号（从 1 开始）」：整棵树按当前顺序逐层连续重编号。 */
    private void renumberToc() {
        if (project.isDisposed()) {
            return;
        }
        TocEditPlan plan = TocKt.renumberTocFromOne(currentRoots);
        applyPlan(plan, selectedPaths());
    }

    private void applyPlan(TocEditPlan plan, List<String> selectedOldPaths) {
        if (!plan.getChanged()) {
            String msg = plan.getMessage();
            if (msg != null && !msg.isEmpty()) {
                LOG.info("[my-pycharm] [TOC] " + msg);
                MyUi.info(project, "My Pycharm：" + msg);
            }
            return;
        }
        Map<String, String> mapping = new HashMap<>();
        for (TocPathChange c : plan.getChanges()) {
            mapping.put(c.getOldPath(), c.getNewPath());
        }
        List<String> newSelection = new ArrayList<>();
        for (String old : selectedOldPaths) {
            String np = mapping.get(old);
            if (np != null) {
                newSelection.add(np);
            }
        }
        TocPathChange[] changes = plan.getChanges();
        int[] applied = {0};
        try {
            WriteCommandAction.runWriteCommandAction(project, "重排 TOC 大纲", "MyPycharmToc", () -> {
                for (Map.Entry<String, VirtualFile> entry : currentFileMap.entrySet()) {
                    VirtualFile vf = entry.getValue();
                    if (vf == null || !vf.isValid()) {
                        continue;
                    }
                    Document doc = FileDocumentManager.getInstance().getDocument(vf);
                    if (doc == null) {
                        continue;
                    }
                    TocTextEdit[] edits = TocKt.computeTocTextEditsForFile(doc.getText(), entry.getKey(), changes);
                    if (edits.length == 0) {
                        continue;
                    }
                    TocTextEdit[] sorted = edits.clone();
                    Arrays.sort(sorted, Comparator
                            .comparingInt((TocTextEdit e) -> e.getLine())
                            .thenComparingInt(e -> e.getStartColumn())
                            .reversed());
                    int lineCount = doc.getLineCount();
                    for (TocTextEdit e : sorted) {
                        int lineIdx = e.getLine() - 1;
                        if (lineIdx < 0 || lineIdx >= lineCount) {
                            continue;
                        }
                        int lineStart = doc.getLineStartOffset(lineIdx);
                        int lineEnd = doc.getLineEndOffset(lineIdx);
                        int start = lineStart + e.getStartColumn();
                        int end = lineStart + e.getEndColumn();
                        if (start < lineStart || end > lineEnd || start > end) {
                            continue;
                        }
                        doc.replaceString(start, end, e.getNewText());
                        applied[0]++;
                    }
                }
            });
        } catch (Throwable t) {
            LOG.error("[my-pycharm] [TOC] 改写标记失败", t);
            MyUi.error(project, "My Pycharm：改写 TOC 标记失败：" + t.getMessage());
            return;
        }
        LOG.info("[my-pycharm] [TOC] 结构调整完成，改写 " + applied[0] + " 处标记；新选中 " + newSelection);
        // 立即用新树刷新界面并保持选中；取消可能还在进行的旧扫描，稍后再按文档内容防抖重扫
        pendingSelection = newSelection;
        scanSeq++;
        applyTree(plan.getRoots(), currentFileMap);
        scheduleRefresh(120);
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
        scheduleRefresh(800);
    }

    private void scheduleRefresh(int delayMs) {
        if (project.isDisposed() || refreshAlarm.isDisposed()) {
            return;
        }
        refreshAlarm.cancelAllRequests();
        refreshAlarm.addRequest(() -> {
            if (!project.isDisposed()) {
                refresh();
            }
        }, delayMs);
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

    /** 「同位置」重复项：只用于展示和点击跳转，不进入 currentRoots / 结构编辑。 */
    static final class TocOccurrenceNode extends DefaultMutableTreeNode {
        final String path;
        final TocOccurrence occurrence;
        final VirtualFile file;

        TocOccurrenceNode(String path, TocOccurrence occurrence, @Nullable VirtualFile file) {
            this.path = path;
            this.occurrence = occurrence;
            this.file = file;
        }

        @Override
        public String toString() {
            return occurrence != null ? occurrence.getTitle() : "";
        }
    }

    /** 树内拖拽：拖的是选中节点的位置号列表（配合 DropMode.ON_OR_INSERT：行间插入=同级排序，拖到节点上=成为其子节点）。 */
    private final class TocTransferHandler extends TransferHandler {
        @Override
        public int getSourceActions(JComponent c) {
            return MOVE;
        }

        @Override
        protected Transferable createTransferable(JComponent c) {
            List<String> paths = selectedPaths();
            if (paths.isEmpty()) {
                return null;
            }
            return new StringSelection(TOC_DRAG_PREFIX + String.join("\n", paths));
        }

        @Override
        public boolean canImport(TransferSupport support) {
            if (!support.isDrop() || !support.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                return false;
            }
            try {
                Object data = support.getTransferable().getTransferData(DataFlavor.stringFlavor);
                if (!(data instanceof String s) || !s.startsWith(TOC_DRAG_PREFIX)) {
                    return false;
                }
            } catch (Exception ex) {
                return false;
            }
            Object dl = support.getDropLocation();
            if (!(dl instanceof JTree.DropLocation jdl)) {
                return false;
            }
            TreePath path = jdl.getPath();
            if (path != null) {
                Object last = path.getLastPathComponent();
                if (last != root && !(last instanceof TocTreeNode)) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public boolean importData(TransferSupport support) {
            if (!canImport(support)) {
                return false;
            }
            List<String> selected = new ArrayList<>();
            try {
                Object data = support.getTransferable().getTransferData(DataFlavor.stringFlavor);
                if (!(data instanceof String s) || !s.startsWith(TOC_DRAG_PREFIX)) {
                    return false;
                }
                for (String p : s.substring(TOC_DRAG_PREFIX.length()).split("\n")) {
                    if (!p.isEmpty()) {
                        selected.add(p);
                    }
                }
            } catch (Exception ex) {
                return false;
            }
            if (selected.isEmpty()) {
                return false;
            }
            String[] paths = selected.toArray(new String[0]);
            JTree.DropLocation dl = (JTree.DropLocation) support.getDropLocation();
            TreePath path = dl.getPath();
            int childIndex = dl.getChildIndex();
            TocEditPlan plan;
            if (childIndex >= 0) {
                DefaultMutableTreeNode parentNode;
                if (path == null || path.getLastPathComponent() == root) {
                    parentNode = root;
                } else if (path.getLastPathComponent() instanceof TocTreeNode ptn) {
                    parentNode = ptn;
                } else {
                    return false;
                }
                if (parentNode == root) {
                    if (childIndex >= root.getChildCount()) {
                        plan = TocKt.editTocMoveToRoot(currentRoots, paths);
                    } else {
                        Object child = root.getChildAt(childIndex);
                        if (!(child instanceof TocTreeNode target)) {
                            return false;
                        }
                        plan = TocKt.editTocMoveBefore(currentRoots, paths, target.node.getPath());
                    }
                } else {
                    TocTreeNode parent = (TocTreeNode) parentNode;
                    if (childIndex >= parent.getChildCount()) {
                        plan = TocKt.editTocMoveInto(currentRoots, paths, parent.node.getPath());
                    } else {
                        // 跳过排在前面的「同位置」展示子项，找到真正的 TOC 子节点
                        TocTreeNode target = firstTocChildFrom(parent, childIndex);
                        if (target == null) {
                            plan = TocKt.editTocMoveInto(currentRoots, paths, parent.node.getPath());
                        } else {
                            plan = TocKt.editTocMoveBefore(currentRoots, paths, target.node.getPath());
                        }
                    }
                }
            } else if (path == null || path.getLastPathComponent() == root) {
                plan = TocKt.editTocMoveToRoot(currentRoots, paths);
            } else if (path.getLastPathComponent() instanceof TocTreeNode target) {
                plan = TocKt.editTocMoveInto(currentRoots, paths, target.node.getPath());
            } else {
                return false;
            }
            applyPlan(plan, selected);
            return plan.getChanged();
        }
    }

    private abstract class EditSelectedAction extends AnAction {
        protected EditSelectedAction(String text, String description) {
            super(text, description, null);
        }

        @Override
        public ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.EDT;
        }

        @Override
        public void update(@NotNull AnActionEvent e) {
            e.getPresentation().setEnabled(!project.isDisposed() && !selectedPaths().isEmpty());
        }
    }

    private final class IndentAction extends EditSelectedAction {
        IndentAction() {
            super("缩进", "把选中节点缩进为前一个同级节点的子节点（Tab），并自动修改序号");
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            indentSelected();
        }
    }

    private final class OutdentAction extends EditSelectedAction {
        OutdentAction() {
            super("取消缩进", "把选中节点提升为父节点之后的同级节点（Shift+Tab）");
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            outdentSelected();
        }
    }

    private final class ShiftDownAction extends EditSelectedAction {
        ShiftDownAction() {
            super("下移并空出序号…", "让节点往下移几个序号，中间空出对应数量的空号，后续同级节点及其后代同步改序号");
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            shiftDownSelected();
        }
    }

    private final class SetNumberAction extends EditSelectedAction {
        SetNumberAction() {
            super("改序号…", "修改选中节点的同级序号（支持 0 和负数），子节点前缀和跳转链接同步改写");
        }

        @Override
        public void update(@NotNull AnActionEvent e) {
            e.getPresentation().setEnabled(!project.isDisposed() && selectedPaths().size() == 1);
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            setNumberSelected();
        }
    }

    private final class RenumberAction extends AnAction {
        RenumberAction() {
            super("重新编号（从 1 开始）", "按当前树顺序从 1 开始逐层连续重新编号所有 TOC 节点", null);
        }

        @Override
        public ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.EDT;
        }

        @Override
        public void update(@NotNull AnActionEvent e) {
            e.getPresentation().setEnabled(!project.isDisposed() && currentRoots.length > 0);
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            renumberToc();
        }
    }

    /** 供工具窗放到标题栏的定位动作。 */
    AnAction createLocateAction() {
        return new LocateAction();
    }

    private final class LocateAction extends AnAction {
        LocateAction() {
            super("定位", "定位当前光标所在 TOC 节点；未在编辑器内时定位激活文件可视位置对应的节点",
                    AllIcons.General.Locate);
        }

        @Override
        public ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.EDT;
        }

        @Override
        public void update(@NotNull AnActionEvent e) {
            e.getPresentation().setEnabled(!project.isDisposed());
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            locateCurrent();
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
            if (value instanceof TocOccurrenceNode on) {
                TocOccurrence occ = on.occurrence;
                append(on.path + " " + occ.getTitle(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
                append("  " + occ.getFile() + ":" + occ.getLine() + "  同位置",
                        SimpleTextAttributes.GRAYED_ATTRIBUTES);
                setToolTipText("位置 [" + on.path + "] 的同位置重复标记 — "
                        + occ.getTitle() + " — " + occ.getFile() + ":" + occ.getLine());
                return;
            }
            if (!(value instanceof TocTreeNode tn) || tn.node == null) {
                return;
            }
            TocNode n = tn.node;
            if (n.getPlaceholder()) {
                // 节点名前带位置序号（如「3 未命名」）；不显示图标
                append(n.getPath() + " " + n.getTitle(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
                append("  占位（缺少对应定义）", SimpleTextAttributes.GRAYED_ATTRIBUTES);
                setToolTipText("位置 [" + n.getPath() + "] 没有对应的 (toc:" + n.getPath()
                        + ":节点名) 定义");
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