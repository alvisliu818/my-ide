package local.autoclaw.mypycharm;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorManagerListener;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.ProjectActivity;
import com.intellij.openapi.vfs.VirtualFile;
import local.autoclaw.mypycharm.toc.MyTocIndexEvents;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import org.jetbrains.annotations.NotNull;

/** 项目启动：后台发现绑定并应用目录映射；订阅 Markdown 编辑器打开事件。 */
public final class MyStartup implements ProjectActivity {
    @Override
    public Object execute(@NotNull Project project, @NotNull Continuation<? super Unit> continuation) {
        MyReposService.getInstance(project).bootstrap();
        MyTocIndexEvents.install(project);
        EditorBreadcrumbSiblingHover.install(project);
        project.getMessageBus()
                .connect(project)
                .subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, new MarkdownEditorListener(project));
        project.getMessageBus()
                .connect(project)
                .subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, new SameProjectSplitListener());
        ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) {
                return;
            }
            for (VirtualFile f : FileEditorManager.getInstance(project).getSelectedFiles()) {
                MarkdownPreviewLayout.scheduleAutoApply(project, f);
            }
        });
        return Unit.INSTANCE;
    }
}
