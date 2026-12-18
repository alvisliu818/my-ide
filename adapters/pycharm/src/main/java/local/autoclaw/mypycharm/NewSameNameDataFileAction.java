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
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 右键「生成同名数据文件」：在同目录生成 &lt;base&gt;_data&lt;ext&gt;（test.py → test_data.py）；
 * 已存在则取最小未占用序号（test_data_0.py → test_data_1.py…），
 * 大小写不敏感比对（Windows）。创建空文件后直接打开。
 * 与「生成同名文件」的差别：基准名固定带 _data、首次生成不加序号、不复制原内容。
 */
public final class NewSameNameDataFileAction extends AnAction {
    private static final int MAX_SEQ = 10000;

    public NewSameNameDataFileAction() {
        super("生成同名数据文件");
    }

    @Override
    public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        VirtualFile f = e.getData(CommonDataKeys.VIRTUAL_FILE);
        e.getPresentation().setEnabledAndVisible(f != null && !f.isDirectory());
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        VirtualFile f = e.getData(CommonDataKeys.VIRTUAL_FILE);
        Project project = e.getProject();
        if (f == null || project == null) {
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
        String target = NamingKt.pickDataFileTarget(f.getName(), taken.toArray(new String[0]), MAX_SEQ);
        if (target == null) {
            MyUi.error(project, "My Pycharm：无法从文件名 " + f.getName() + " 生成数据文件名，或序号已达上限（"
                    + MAX_SEQ + "）。");
            return;
        }
        String targetName = target;
        WriteCommandAction.runWriteCommandAction(project, () -> {
            try {
                dir.createChildData(this, targetName);
            } catch (IOException ex) {
                MyUi.error(project, "My Pycharm：创建 " + targetName + " 失败：" + ex.getMessage());
            }
        });
        VirtualFile created = dir.findChild(targetName);
        if (created != null) {
            MyUi.info(project, "My Pycharm：已生成同名数据文件 " + targetName + "（空文件）。");
            new OpenFileDescriptor(project, created).navigate(true);
        }
    }
}
