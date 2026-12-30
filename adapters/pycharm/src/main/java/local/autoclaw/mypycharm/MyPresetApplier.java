package local.autoclaw.mypycharm;

import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.jetbrains.python.documentation.PyDocumentationSettings;
import com.jetbrains.python.documentation.docstrings.DocStringFormat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 把仓库 presets/pycharm（由 Gradle processResources 打进插件资源 /presets/pycharm/...）
 * 应用到本机 PyCharm：写全局配置文件 + 扫描项目 .iml 的 docstring 格式，
 * 并把 docstring 格式同步到 IDE 内存（应用级默认与已打开项目模块），避免退出时旧状态回写。
 */
public final class MyPresetApplier {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private MyPresetApplier() {
    }

    /** 读取插件资源里的预设文件；不存在返回 null。 */
    public static byte[] loadPreset(String relativePath) {
        try (InputStream in = MyPresetApplier.class.getResourceAsStream(MyPresetFiles.PRESET_RESOURCE_ROOT + relativePath)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            return null;
        }
    }

    /** 应用预设到本机配置目录（可后台线程调用）：写全局配置文件 + 扫描项目 .iml。 */
    public static MyPresetFiles.Result applyToDisk(List<Path> codeRoots) {
        String stamp = STAMP.format(LocalDateTime.now());
        Path configDir = Path.of(PathManager.getConfigPath());
        return MyPresetFiles.apply(MyPresetApplier::loadPreset, configDir, codeRoots, false, stamp);
    }

    /** 解析 "E:\HOME\Code;D:\proj" 形式的扫描根目录（; 或 , 分隔）。 */
    public static List<Path> parseRoots(String text) {
        List<Path> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String s : text.split("[;,]")) {
            String t = s.trim();
            if (!t.isEmpty()) {
                out.add(Path.of(t));
            }
        }
        return out;
    }

    /**
     * 把 docstring 格式同步到 IDE 内存：应用级默认（AppPyDocumentationSettings）+ 已打开项目的 Python 模块。
     * 须在 EDT 调用；返回更新了内存设置的已打开 Python 模块数。
     */
    public static int syncDocstringInMemory(String formatName) {
        DocStringFormat fmt = DocStringFormat.NUMPY;
        try {
            fmt = DocStringFormat.valueOf((formatName == null ? "NUMPY" : formatName).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            // 非法值按 NUMPY 处理
        }
        int n = 0;
        try {
            PyDocumentationSettings.SERVICE_CLASSES.getAppService().setFormat(fmt);
        } catch (Throwable ignored) {
            // 文件层面的 options/PyDocumentationSettings.xml 已写入，重启后仍生效
        }
        try {
            for (Project p : ProjectManager.getInstance().getOpenProjects()) {
                if (p.isDisposed()) {
                    continue;
                }
                for (Module m : ModuleManager.getInstance(p).getModules()) {
                    try {
                        if (!"PYTHON_MODULE".equals(m.getModuleTypeName())) {
                            continue;
                        }
                        PyDocumentationSettings.getInstance(m).setFormat(fmt);
                        n++;
                    } catch (Throwable ignored) {
                        // 跳过单个模块
                    }
                }
            }
        } catch (Throwable ignored) {
            // 忽略：项目列表获取失败不影响已经写入的磁盘配置
        }
        return n;
    }
}
