package local.autoclaw.mypycharm;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.Project;

import java.util.ArrayList;
import java.util.List;

/**
 * 设置存储（对齐 myVscode.autoDiscover / myVscode.bindings）：
 * ① 各根目录下 *-gl.sh 包装脚本自动发现（autoDiscover，默认开）；
 * ② 手动绑定补充（bindings 列表）；
 * ③ 自定义同名文件规则（customFileRules）：每条规则在右键「按配置生成同名文件」子菜单里
 *    动态生成一个动作，改完设置即时生效，无需重装/重启。
 */
@Service(Service.Level.PROJECT)
@State(name = "MyPycharmSettings", storages = @Storage("MyPycharmSettings.xml"))
public final class MySettings implements PersistentStateComponent<MySettings.State> {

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
        public boolean markdownPreviewTopOnOpen = true;
        public boolean sameNameFileCopyContent = false;
        public List<BindingDef> bindings = new ArrayList<>();
        public List<CustomFileRule> customFileRules = new ArrayList<>();
    }

    private final State state = new State();

    @Override
    public State getState() {
        return state;
    }

    @Override
    public void loadState(State s) {
        state.autoDiscover = s.autoDiscover;
        state.openMdInSplitDown = s.openMdInSplitDown;
        state.markdownPreviewTopOnOpen = s.markdownPreviewTopOnOpen;
        state.sameNameFileCopyContent = s.sameNameFileCopyContent;
        state.bindings = s.bindings == null ? new ArrayList<>() : s.bindings;
        state.customFileRules = s.customFileRules == null ? new ArrayList<>() : new ArrayList<>(s.customFileRules);
    }

    public static MySettings getInstance(Project project) {
        return project.getService(MySettings.class);
    }
}
