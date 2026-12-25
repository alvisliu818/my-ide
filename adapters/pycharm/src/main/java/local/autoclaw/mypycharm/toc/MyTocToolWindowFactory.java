package local.autoclaw.mypycharm.toc;

import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentFactory;
import com.intellij.ui.content.ContentManager;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** 大纲跳转树工具窗（对齐 VS Code 适配层的「大纲跳转树」树视图）。 */
public final class MyTocToolWindowFactory implements ToolWindowFactory {
    public static final String ID = "MyPycharmToc";

    @Override
    public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        MyTocPanel panel = new MyTocPanel(project, toolWindow);
        // 单内容工具窗：标题栏显示 TOC 与定位按钮，去掉内容页签的占位文字
        toolWindow.setTitle("");
        toolWindow.setStripeTitle("TOC");
        List<AnAction> titleActions = List.of(panel.createLocateAction());
        toolWindow.setTitleActions(titleActions);
        ContentManager cm = toolWindow.getContentManager();
        Content content = ContentFactory.getInstance().createContent(panel.getComponent(), "", false);
        content.putUserData(ToolWindow.SHOW_CONTENT_TAB_LABEL_TEXT, Boolean.FALSE);
        cm.addContent(content);
        Disposer.register(content, panel);
    }

    @Override
    public boolean shouldBeAvailable(@NotNull Project project) {
        return true;
    }
}