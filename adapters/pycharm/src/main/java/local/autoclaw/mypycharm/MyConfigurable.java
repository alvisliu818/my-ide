package local.autoclaw.mypycharm;

import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.util.ui.JBUI;
import local.autoclaw.core.NamingKt;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/** 全局设置页（applicationConfigurable，对齐 myVscode.autoDiscover / myVscode.bindings 配置项 + 自定义同名文件规则）。 */
public final class MyConfigurable implements Configurable {
    private static final String[] MARKDOWN_LAYOUT_LABELS = {
            "仅编辑器",
            "预览在上、编辑在下",
            "不处理（保持 PyCharm 默认）",
    };
    private static final String[] BREADCRUMB_SIBLING_LABELS = {
            "同缩进的函数/方法/类（默认）",
            "同缩进的同类型",
            "同缩进的所有内容",
    };

    private JCheckBox autoDiscover;
    private JCheckBox differentProjectSplit;
    private JCheckBox openMdInSplitDown;
    private JComboBox<String> markdownLayoutCombo;
    private JComboBox<String> breadcrumbSiblingCombo;
    private JCheckBox sameNameFileCopyContent;
    private DefaultTableModel model;
    private JTable table;
    private DefaultTableModel ruleModel;
    private JTable ruleTable;
    private JTextField presetRootsField;
    private JPanel page;
    private boolean modified;

    public MyConfigurable() {
    }

    @Override
    public String getDisplayName() {
        return "My PyCharm";
    }

    @Override
    public @Nullable String getHelpTopic() {
        return null;
    }

    @Override
    public @Nullable JComponent createComponent() {
        MySettings st = MySettings.getInstance();
        autoDiscover = new JCheckBox("自动解析各根目录下 *-gl.sh 包装脚本中的 --git-dir / --work-tree", st.getState().autoDiscover);
        autoDiscover.addActionListener(l -> modified = true);
        differentProjectSplit = new JCheckBox("不同项目文件在不同分栏打开", st.getState().differentProjectSplit);
        differentProjectSplit.setToolTipText("开启后：同一模块的文件自动归到同一分栏，不同模块的文件自动在不同分栏打开（必要时新建分栏）；关闭后不自动调整分栏");
        differentProjectSplit.addActionListener(l -> modified = true);
        openMdInSplitDown = new JCheckBox("新建同名 MD 文件后在下方分栏打开", st.getState().openMdInSplitDown);
        openMdInSplitDown.addActionListener(l -> modified = true);
        markdownLayoutCombo = new JComboBox<>(MARKDOWN_LAYOUT_LABELS);
        markdownLayoutCombo.setSelectedIndex(markdownLayoutIndex(st.getMarkdownOpenLayout()));
        markdownLayoutCombo.addActionListener(l -> modified = true);
        breadcrumbSiblingCombo = new JComboBox<>(BREADCRUMB_SIBLING_LABELS);
        breadcrumbSiblingCombo.setSelectedIndex(breadcrumbSiblingIndex(st.getBreadcrumbSiblingScope()));
        breadcrumbSiblingCombo.setToolTipText("鼠标悬浮在编辑器顶部代码面包屑上时展开的同级列表范围（都只列与当前项同缩进的内容）");
        breadcrumbSiblingCombo.addActionListener(l -> modified = true);
        sameNameFileCopyContent = new JCheckBox("生成同名文件时复制原文件内容（关闭则创建空文件）", st.getState().sameNameFileCopyContent);
        sameNameFileCopyContent.addActionListener(l -> modified = true);

        presetRootsField = new JTextField(st.getPresetCodeRoots(), 32);
        presetRootsField.setToolTipText("应用全局预设时扫描这些目录下的 .idea 与 Python 模块 .iml（多个用 ; 或 , 分隔）");
        presetRootsField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                modified = true;
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                modified = true;
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                modified = true;
            }
        });
        JButton applyPresetButton = new JButton("应用全局预设");
        applyPresetButton.setToolTipText("把 presets/pycharm 的全局预设（代码样式 Default、检查 profile、Docstring 默认格式、外部工具）"
                + "写入本机 PyCharm，并更新各项目 Python 模块的 docstring 设置；代码样式/检查/外部工具重启 PyCharm 后生效");
        applyPresetButton.addActionListener(l -> applyPresets());
        JPanel presetRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        presetRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        presetRow.add(new JLabel("全局预设扫描根目录："));
        presetRow.add(presetRootsField);
        presetRow.add(applyPresetButton);

        model = new DefaultTableModel(new Object[]{"工作树", "git 目录", "名称", "强制接管"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return true;
            }

            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 3 ? Boolean.class : String.class;
            }
        };
        table = new JTable(model);
        table.setRowHeight(26);
        for (MySettings.BindingDef d : st.getState().bindings) {
            model.addRow(new Object[]{d.workTree, d.gitDir, d.label, d.force});
        }
        model.addTableModelListener(l -> modified = true);

        JButton add = new JButton("添加");
        add.addActionListener(l -> model.addRow(new Object[]{"", "", "", Boolean.FALSE}));
        JButton remove = new JButton("删除选中");
        remove.addActionListener(l -> {
            int[] rows = table.getSelectedRows();
            for (int i = rows.length - 1; i >= 0; i--) {
                model.removeRow(table.convertRowIndexToModel(rows[i]));
            }
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        buttons.add(add);
        buttons.add(remove);

        // 每条规则 = 右键「按配置生成同名文件」子菜单里的一个动态动作
        ruleModel = new DefaultTableModel(new Object[]{"菜单文本", "文件名后缀", "初始内容模板", "复制源内容"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return true;
            }

            @Override
            public Class<?> getColumnClass(int columnIndex) {
                return columnIndex == 3 ? Boolean.class : String.class;
            }
        };
        ruleTable = new JTable(ruleModel);
        ruleTable.setRowHeight(26);
        for (MySettings.CustomFileRule r : st.getState().customFileRules) {
            ruleModel.addRow(new Object[]{r.label, r.suffix, r.template, r.copyContent});
        }
        ruleModel.addTableModelListener(l -> modified = true);

        JButton ruleAdd = new JButton("添加规则");
        ruleAdd.addActionListener(l -> ruleModel.addRow(new Object[]{"生成同名数据文件", "_data", "", Boolean.FALSE}));
        JButton ruleRemove = new JButton("删除选中");
        ruleRemove.addActionListener(l -> {
            int[] rows = ruleTable.getSelectedRows();
            for (int i = rows.length - 1; i >= 0; i--) {
                ruleModel.removeRow(ruleTable.convertRowIndexToModel(rows[i]));
            }
        });
        JPanel ruleButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        ruleButtons.add(ruleAdd);
        ruleButtons.add(ruleRemove);
        JLabel ruleHint = new JLabel("后缀如 _data（test.py → test_data.py）；模板支持 \\n 换行与 {{source}} {{base}} {{target}}；保存后立即生效");
        ruleHint.setEnabled(false);
        JPanel ruleSouth = new JPanel();
        ruleSouth.setLayout(new BoxLayout(ruleSouth, BoxLayout.Y_AXIS));
        ruleButtons.setAlignmentX(Component.LEFT_ALIGNMENT);
        ruleHint.setAlignmentX(Component.LEFT_ALIGNMENT);
        ruleSouth.add(ruleButtons);
        ruleSouth.add(ruleHint);

        JPanel bindingsPanel = new JPanel(new BorderLayout(0, 4));
        bindingsPanel.setMinimumSize(new Dimension(0, 140));
        bindingsPanel.add(new JLabel("分离 git 仓库绑定（工作树 / git 目录必填）"), BorderLayout.NORTH);
        bindingsPanel.add(new JScrollPane(table), BorderLayout.CENTER);
        bindingsPanel.add(buttons, BorderLayout.SOUTH);

        JPanel rulesPanel = new JPanel(new BorderLayout(0, 4));
        rulesPanel.setMinimumSize(new Dimension(0, 140));
        rulesPanel.add(new JLabel("自定义同名文件规则 → 右键「按配置生成同名文件」（菜单文本 / 后缀必填）"), BorderLayout.NORTH);
        rulesPanel.add(new JScrollPane(ruleTable), BorderLayout.CENTER);
        rulesPanel.add(ruleSouth, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, bindingsPanel, rulesPanel);
        split.setResizeWeight(0.5);

        JPanel markdownLayoutRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        markdownLayoutRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        markdownLayoutRow.add(new JLabel("打开 Markdown 文件时自动应用布局："));
        markdownLayoutRow.add(markdownLayoutCombo);

        JPanel breadcrumbSiblingRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        breadcrumbSiblingRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        breadcrumbSiblingRow.add(new JLabel("代码面包屑悬浮展开同级列表："));
        breadcrumbSiblingRow.add(breadcrumbSiblingCombo);

        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setBorder(JBUI.Borders.empty(8));
        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        autoDiscover.setAlignmentX(Component.LEFT_ALIGNMENT);
        differentProjectSplit.setAlignmentX(Component.LEFT_ALIGNMENT);
        openMdInSplitDown.setAlignmentX(Component.LEFT_ALIGNMENT);
        markdownLayoutRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        breadcrumbSiblingRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        sameNameFileCopyContent.setAlignmentX(Component.LEFT_ALIGNMENT);
        north.add(autoDiscover);
        north.add(differentProjectSplit);
        north.add(openMdInSplitDown);
        north.add(markdownLayoutRow);
        north.add(breadcrumbSiblingRow);
        north.add(sameNameFileCopyContent);
        north.add(presetRow);
        panel.add(north, BorderLayout.NORTH);
        panel.add(split, BorderLayout.CENTER);
        this.page = panel;
        return panel;
    }

    @Override
    public boolean isModified() {
        return modified;
    }

    @Override
    public void apply() {
        MySettings st = MySettings.getInstance();
        st.getState().autoDiscover = autoDiscover.isSelected();
        st.getState().differentProjectSplit = differentProjectSplit.isSelected();
        st.getState().openMdInSplitDown = openMdInSplitDown.isSelected();
        st.getState().markdownOpenLayout = markdownLayoutValue(markdownLayoutCombo.getSelectedIndex());
        st.getState().markdownPreviewTopOnOpen = null;
        st.getState().breadcrumbSiblingScope = breadcrumbSiblingValue(breadcrumbSiblingCombo.getSelectedIndex());
        st.getState().sameNameFileCopyContent = sameNameFileCopyContent.isSelected();
        st.getState().presetCodeRoots = presetRootsField.getText().trim();
        List<MySettings.BindingDef> defs = new ArrayList<>();
        for (int i = 0; i < model.getRowCount(); i++) {
            String wt = str(model.getValueAt(i, 0));
            String gd = str(model.getValueAt(i, 1));
            if (wt.isBlank() || gd.isBlank()) {
                continue;
            }
            Object f = model.getValueAt(i, 3);
            defs.add(new MySettings.BindingDef(wt.trim(), gd.trim(), str(model.getValueAt(i, 2)),
                    Boolean.TRUE.equals(f)));
        }
        st.getState().bindings = defs;

        List<MySettings.CustomFileRule> rules = new ArrayList<>();
        for (int i = 0; i < ruleModel.getRowCount(); i++) {
            String label = str(ruleModel.getValueAt(i, 0)).trim();
            String suffix = str(ruleModel.getValueAt(i, 1)).trim();
            // 菜单文本/后缀为空或后缀含非法字符的行忽略（不生成对应动作）
            if (label.isEmpty() || !NamingKt.isValidCustomSuffix(suffix)) {
                continue;
            }
            rules.add(new MySettings.CustomFileRule(label, suffix,
                    str(ruleModel.getValueAt(i, 2)), Boolean.TRUE.equals(ruleModel.getValueAt(i, 3))));
        }
        st.getState().customFileRules = rules;
        modified = false;
        // 设置是应用级全局的：对所有已打开项目重新加载绑定并应用目录映射
        Project[] projects = ProjectManager.getInstance().getOpenProjects();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            for (Project p : projects) {
                if (!p.isDisposed()) {
                    MyReposService.getInstance(p).reload();
                }
            }
            ApplicationManager.getApplication().invokeLater(() -> {
                for (Project p : projects) {
                    if (!p.isDisposed()) {
                        MyReposService.getInstance(p).applyDirectoryMappings();
                    }
                }
            });
        });
    }

    @Override
    public void reset() {
        MySettings st = MySettings.getInstance();
        autoDiscover.setSelected(st.getState().autoDiscover);
        differentProjectSplit.setSelected(st.getState().differentProjectSplit);
        openMdInSplitDown.setSelected(st.getState().openMdInSplitDown);
        markdownLayoutCombo.setSelectedIndex(markdownLayoutIndex(st.getMarkdownOpenLayout()));
        breadcrumbSiblingCombo.setSelectedIndex(breadcrumbSiblingIndex(st.getBreadcrumbSiblingScope()));
        sameNameFileCopyContent.setSelected(st.getState().sameNameFileCopyContent);
        presetRootsField.setText(st.getPresetCodeRoots());
        model.setRowCount(0);
        for (MySettings.BindingDef d : st.getState().bindings) {
            model.addRow(new Object[]{d.workTree, d.gitDir, d.label, d.force});
        }
        ruleModel.setRowCount(0);
        for (MySettings.CustomFileRule r : st.getState().customFileRules) {
            ruleModel.addRow(new Object[]{r.label, r.suffix, r.template, r.copyContent});
        }
        modified = false;
    }

    /** 应用全局预设：后台线程写本机全局配置 + 扫描项目 .iml 的 docstring 格式，完成后回到 EDT 同步内存并弹结果。 */
    private void applyPresets() {
        String rootsText = presetRootsField.getText();
        MySettings.getInstance().getState().presetCodeRoots = rootsText.trim();
        List<java.nio.file.Path> roots = MyPresetApplier.parseRoots(rootsText);
        JComponent parent = page;
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            MyPresetFiles.Result result = MyPresetApplier.applyToDisk(roots);
            ApplicationManager.getApplication().invokeLater(() -> {
                String memNote;
                try {
                    int n = MyPresetApplier.syncDocstringInMemory(result.docstringFormat);
                    memNote = "已同步 IDE 内存中的 Docstring 设置：应用级默认 + 已打开项目的 " + n + " 个 Python 模块";
                } catch (Throwable t) {
                    memNote = "同步 IDE 内存中的 Docstring 设置失败（重启后会按已写入的配置生效）：" + t.getMessage();
                }
                JOptionPane.showMessageDialog(parent, buildPresetResultMessage(result, memNote), "应用全局预设",
                        JOptionPane.INFORMATION_MESSAGE);
            });
        });
    }

    private static String buildPresetResultMessage(MyPresetFiles.Result r, String memNote) {
        StringBuilder sb = new StringBuilder();
        sb.append("全局配置文件：更新 ").append(r.globalChanged.size()).append(" 个");
        if (!r.globalChanged.isEmpty()) {
            sb.append("（").append(String.join("、", r.globalChanged)).append("）");
        }
        sb.append("，已一致 ").append(r.globalSame.size()).append(" 个");
        if (!r.globalMissing.isEmpty()) {
            sb.append("，预设缺失：").append(String.join("、", r.globalMissing));
        }
        sb.append('\n').append("Python 模块 .iml：共 ").append(r.imlTotal).append(" 个，写入 docstring=")
                .append(r.docstringFormat).append(" 的 ").append(r.imlChanged.size()).append(" 个");
        if (!r.warnings.isEmpty()) {
            sb.append('\n').append("警告：");
            for (String w : r.warnings) {
                sb.append('\n').append("  · ").append(w);
            }
        }
        if (memNote != null && !memNote.isEmpty()) {
            sb.append('\n').append(memNote);
        }
        sb.append("\n\n代码样式 / 检查 profile / 外部工具等全局配置文件重启 PyCharm 后生效。");
        return sb.toString();
    }

    private static int markdownLayoutIndex(String layout) {
        if (MySettings.MARKDOWN_LAYOUT_PREVIEW_TOP.equals(layout)) {
            return 1;
        }
        if (MySettings.MARKDOWN_LAYOUT_NONE.equals(layout)) {
            return 2;
        }
        return 0;
    }

    private static String markdownLayoutValue(int index) {
        if (index == 1) {
            return MySettings.MARKDOWN_LAYOUT_PREVIEW_TOP;
        }
        if (index == 2) {
            return MySettings.MARKDOWN_LAYOUT_NONE;
        }
        return MySettings.MARKDOWN_LAYOUT_EDITOR_ONLY;
    }

    private static int breadcrumbSiblingIndex(String scope) {
        if (MySettings.BREADCRUMB_SIBLING_SAME_TYPE.equals(scope)) {
            return 1;
        }
        if (MySettings.BREADCRUMB_SIBLING_ALL.equals(scope)) {
            return 2;
        }
        return 0;
    }

    private static String breadcrumbSiblingValue(int index) {
        if (index == 1) {
            return MySettings.BREADCRUMB_SIBLING_SAME_TYPE;
        }
        if (index == 2) {
            return MySettings.BREADCRUMB_SIBLING_ALL;
        }
        return MySettings.BREADCRUMB_SIBLING_FUNCTIONS_CLASSES;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}
