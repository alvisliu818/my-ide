package local.autoclaw.mypycharm;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import local.autoclaw.core.NamingKt;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 由设置里的一条规则动态生成的动作（不在 plugin.xml 静态注册）：
 * 同目录创建 &lt;base&gt;&lt;suffix&gt;&lt;ext&gt;，已存在则取最小未占用序号；
 * 内容 = 复制源文件内容 或 渲染模板，创建后直接打开。
 */
final class CustomSameNameFileAction extends AnAction {
    private static final int MAX_SEQ = 10000;

    private final String suffix;
    private final String template;
    private final boolean copyContent;

    CustomSameNameFileAction(MySettings.CustomFileRule rule) {
        super(rule.label == null || rule.label.isBlank() ? "生成同名文件" : rule.label.trim());
        this.suffix = rule.suffix;
        this.template = rule.template;
        this.copyContent = rule.copyContent;
    }

    @Override
    public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        VirtualFile f = e.getData(CommonDataKeys.VIRTUAL_FILE);
        e.getPresentation().setEnabledAndVisible(e.getProject() != null && f != null && !f.isDirectory());
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        VirtualFile f = e.getData(CommonDataKeys.VIRTUAL_FILE);
        Project project = e.getProject();
        if (f == null || f.isDirectory() || project == null) {
            return;
        }
        VirtualFile dir = f.getParent();
        if (dir == null) {
            MyUi.error(project, "My Pycharm：无法定位目录。");
            return;
        }
        Set<String> taken = new HashSet<>();
        VirtualFile[] children = dir.getChildren();
        if (children != null) {
            for (VirtualFile child : children) {
                taken.add(child.getName().toLowerCase(Locale.ROOT));
            }
        }
        String target = NamingKt.pickCustomRuleTarget(f.getName(), suffix, taken.toArray(new String[0]), MAX_SEQ);
        if (target == null) {
            MyUi.error(project, "My Pycharm：规则后缀不合法，或序号已达上限（" + MAX_SEQ + "）。");
            return;
        }
        byte[] content;
        if (copyContent) {
            try (InputStream in = f.getInputStream()) {
                content = in.readAllBytes();
            } catch (IOException ex) {
                MyUi.error(project, "My Pycharm：读取 " + f.getName() + " 失败：" + ex.getMessage());
                return;
            }
        } else {
            String text = NamingKt.renderCustomTemplate(template, f.getName(), target);
            content = text.isEmpty() ? new byte[0] : text.getBytes(StandardCharsets.UTF_8);
        }
        byte[] bytes = content;
        String targetName = target;
        WriteCommandAction.runWriteCommandAction(project, () -> {
            try {
                VirtualFile child = dir.createChildData(this, targetName);
                if (bytes.length > 0) {
                    child.setBinaryContent(bytes);
                }
            } catch (IOException ex) {
                MyUi.error(project, "My Pycharm：创建 " + targetName + " 失败：" + ex.getMessage());
            }
        });
        VirtualFile created = dir.findChild(targetName);
        if (created != null) {
            MyUi.info(project, "My Pycharm：已按配置生成 " + targetName + "。");
            new OpenFileDescriptor(project, created).navigate(true);
        }
    }
}
