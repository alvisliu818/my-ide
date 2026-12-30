package local.autoclaw.mypycharm;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 设置存储（对齐 myVscode.autoDiscover / myVscode.bindings）：
 * ① 各根目录下 *-gl.sh 包装脚本自动发现（autoDiscover，默认开）；
 * ② 手动绑定补充（bindings 列表）；
 * ③ 自定义同名文件规则（customFileRules）：每条规则在右键「按配置生成同名文件」子菜单里
 *    动态生成一个动作，改完设置即时生效，无需重装/重启。
 * 应用级（全局）存储：持久化在 IDE 配置目录 options/MyPycharmSettings.xml，所有项目共享同一份设置。
 */
@Service(Service.Level.APP)
@State(name = "MyPycharmSettings", storages = @Storage("MyPycharmSettings.xml"))
public final class MySettings implements PersistentStateComponent<MySettings.State> {

    /** Markdown 打开后的自动布局：仅编辑器。 */
    public static final String MARKDOWN_LAYOUT_EDITOR_ONLY = "editorOnly";
    /** Markdown 打开后的自动布局：上下分栏，预览在上、编辑在下。 */
    public static final String MARKDOWN_LAYOUT_PREVIEW_TOP = "previewTop";
    /** Markdown 打开后的自动布局：不处理，保持 PyCharm 自带行为。 */
    public static final String MARKDOWN_LAYOUT_NONE = "none";

    public static String normalizeMarkdownLayout(@Nullable String value) {
        if (MARKDOWN_LAYOUT_PREVIEW_TOP.equals(value)) {
            return MARKDOWN_LAYOUT_PREVIEW_TOP;
        }
        if (MARKDOWN_LAYOUT_NONE.equals(value)) {
            return MARKDOWN_LAYOUT_NONE;
        }
        return MARKDOWN_LAYOUT_EDITOR_ONLY;
    }

    /** 编辑器代码面包屑悬浮同级列表：默认只列同缩进的函数/方法/类。 */
    public static final String BREADCRUMB_SIBLING_FUNCTIONS_CLASSES = "functionsClasses";
    /** 编辑器代码面包屑悬浮同级列表：只列同缩进且同类型（函数/方法、类、控制块各归其类）的项。 */
    public static final String BREADCRUMB_SIBLING_SAME_TYPE = "sameType";
    /** 编辑器代码面包屑悬浮同级列表：列出同缩进的所有内容（含赋值、导入、return 等语句）。 */
    public static final String BREADCRUMB_SIBLING_ALL = "all";

    public static String normalizeBreadcrumbSiblingScope(@Nullable String value) {
        if (BREADCRUMB_SIBLING_SAME_TYPE.equals(value)) {
            return BREADCRUMB_SIBLING_SAME_TYPE;
        }
        if (BREADCRUMB_SIBLING_ALL.equals(value)) {
            return BREADCRUMB_SIBLING_ALL;
        }
        return BREADCRUMB_SIBLING_FUNCTIONS_CLASSES;
    }

    public static final class BindingDef {
        public String workTree;
        public String gitDir;
        public String label;
        public boolean force;

        public BindingDef() {
        }

        public BindingDef(String workTree, String gitDir, String label, boolean force) {
            this.workTree = workTree;
            this.gitDir = gitDir;
            this.label = label;
            this.force = force;
        }
    }

    /** 一条「配置生成 action」规则。 */
    public static final class CustomFileRule {
        /** 右键菜单文本。 */
        public String label = "";
        /** 插在 base 与扩展名之间的后缀，如 _data（test.py → test_data.py）。 */
        public String suffix = "";
        /** 新文件初始内容；\n 转换行，支持 {{source}} / {{base}} / {{target}} 占位符。 */
        public String template = "";
        /** 勾选时复制源文件内容（优先于 template）。 */
        public boolean copyContent = false;

        public CustomFileRule() {
        }

        public CustomFileRule(String label, String suffix, String template, boolean copyContent) {
            this.label = label;
            this.suffix = suffix;
            this.template = template;
            this.copyContent = copyContent;
        }
    }

    public static final class State {
        public boolean autoDiscover = true;
        public boolean openMdInSplitDown = true;
        /** 不同模块（项目）的文件自动在不同分栏打开；同一模块的文件归到同一分栏。关闭后不自动调整分栏。 */
        public boolean differentProjectSplit = true;
        /** 打开 Markdown 文件时自动应用的布局，取值为 MARKDOWN_LAYOUT_* 之一；null 表示尚未配置（按默认仅编辑器，并兼容旧布尔设置迁移）。 */
        @Nullable
        public String markdownOpenLayout;
        /** 面包屑悬浮同级列表范围，取值为 BREADCRUMB_SIBLING_* 之一；默认同缩进的函数/方法/类。 */
        @Nullable
        public String breadcrumbSiblingScope;
        /** 旧版设置：true=自动上下分栏，false=不处理；仅用于迁移旧配置。 */
        @Nullable
        public Boolean markdownPreviewTopOnOpen;
        public boolean sameNameFileCopyContent = false;
        /** 应用全局预设时扫描项目 .idea / .iml 的根目录（; 或 , 分隔）；null/空时用默认 E:\HOME\Code。 */
        @Nullable
        public String presetCodeRoots;
        public List<BindingDef> bindings = new ArrayList<>();
        public List<CustomFileRule> customFileRules = new ArrayList<>();
    }

    /** 应用全局预设的默认扫描根目录。 */
    public static final String DEFAULT_PRESET_CODE_ROOTS = "E:\\HOME\\Code";

    private final State state = new State();

    /** 应用全局预设的扫描根目录（已归一化，空则默认 E:\HOME\Code）。 */
    public String getPresetCodeRoots() {
        if (state.presetCodeRoots == null || state.presetCodeRoots.isBlank()) {
            return DEFAULT_PRESET_CODE_ROOTS;
        }
        return state.presetCodeRoots;
    }

    /** 当前生效的 Markdown 打开布局（已归一化）。 */
    public String getMarkdownOpenLayout() {
        return normalizeMarkdownLayout(state.markdownOpenLayout);
    }

    /** 当前生效的面包屑悬浮同级列表范围（已归一化）。 */
    public String getBreadcrumbSiblingScope() {
        return normalizeBreadcrumbSiblingScope(state.breadcrumbSiblingScope);
    }

    @Override
    public State getState() {
        return state;
    }

    @Override
    public void loadState(State s) {
        state.autoDiscover = s.autoDiscover;
        state.openMdInSplitDown = s.openMdInSplitDown;
        state.differentProjectSplit = s.differentProjectSplit;
        String layout = s.markdownOpenLayout;
        if (layout == null || layout.isEmpty()) {
            // 旧配置只有 markdownPreviewTopOnOpen；按旧值迁移，未配置过则用默认的仅编辑器
            if (s.markdownPreviewTopOnOpen != null) {
                layout = s.markdownPreviewTopOnOpen ? MARKDOWN_LAYOUT_PREVIEW_TOP : MARKDOWN_LAYOUT_NONE;
            } else {
                layout = MARKDOWN_LAYOUT_EDITOR_ONLY;
            }
        }
        state.markdownOpenLayout = normalizeMarkdownLayout(layout);
        state.markdownPreviewTopOnOpen = null;
        state.breadcrumbSiblingScope = normalizeBreadcrumbSiblingScope(s.breadcrumbSiblingScope);
        state.sameNameFileCopyContent = s.sameNameFileCopyContent;
        state.presetCodeRoots = s.presetCodeRoots;
        state.bindings = s.bindings == null ? new ArrayList<>() : s.bindings;
        state.customFileRules = s.customFileRules == null ? new ArrayList<>() : new ArrayList<>(s.customFileRules);
    }

    public static MySettings getInstance() {
        return ApplicationManager.getApplication().getService(MySettings.class);
    }
}
