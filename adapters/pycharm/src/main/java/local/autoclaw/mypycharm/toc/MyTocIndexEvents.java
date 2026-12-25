package local.autoclaw.mypycharm.toc;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManagerListener;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** 在文件保存或 VFS 结构变化（新建/删除/移动）时让项目级 TOC 索引失效，下次补全/检查自动重建。 */
public final class MyTocIndexEvents {
    public static void install(@NotNull Project project) {
        ApplicationManager.getApplication().getMessageBus()
                .connect(project)
                .subscribe(VirtualFileManager.VFS_CHANGES, new BulkFileListener() {
                    @Override
                    public void after(@NotNull List<? extends VFileEvent> events) {
                        if (!events.isEmpty()) {
                            MyTocLinkResolver.invalidateIndex();
                        }
                    }
                });
        ApplicationManager.getApplication().getMessageBus()
                .connect(project)
                .subscribe(FileDocumentManagerListener.TOPIC, new FileDocumentManagerListener() {
                    @Override
                    public void afterDocumentSaved(@NotNull Document document) {
                        MyTocLinkResolver.invalidateIndex();
                    }
                });
    }

    private MyTocIndexEvents() {
    }
}