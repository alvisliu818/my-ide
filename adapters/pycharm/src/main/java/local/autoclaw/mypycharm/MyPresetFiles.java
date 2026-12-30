package local.autoclaw.mypycharm;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * PyCharm 全局配置预设（仓库 presets/pycharm，打进插件资源）的本机应用逻辑。
 * 纯 JDK，不依赖 IntelliJ 平台类，便于在 PureSelfTest 里冒烟测试；与 scripts/apply-pycharm-presets.ps1 行为一致：
 * ① 把预设文件写到 IDE 配置目录对应位置（内容不同时先备份为 {@code <原文件>.bak-<时间戳>}）；
 * ② 扫描代码根目录下的 .idea 与 Python 模块 .iml，把 PyDocumentationSettings.format 写成预设格式（默认 NUMPY）。
 */
public final class MyPresetFiles {
    /** 插件资源里预设的根路径（Gradle processResources 从仓库 presets/pycharm 打包）。 */
    public static final String PRESET_RESOURCE_ROOT = "/presets/pycharm/";
    /** 需要写入 IDE 配置目录的预设文件（相对路径，与 presets/pycharm 及 PyCharm 配置目录一致）。 */
    public static final List<String> PRESET_FILES = List.of(
            "codestyles/Default.xml",
            "inspection/Default.xml",
            "options/PyDocumentationSettings.xml",
            "tools/External Tools.xml");
    /** 提供 docstring 全局默认格式的预设文件。 */
    public static final String DOCSTRING_PRESET_FILE = "options/PyDocumentationSettings.xml";
    /** 预设缺失时的 docstring 格式兜底。 */
    public static final String DEFAULT_DOCSTRING_FORMAT = "NUMPY";

    /** 一次应用的结果。 */
    public static final class Result {
        /** 内容不同已覆盖写入的全局预设文件（相对路径）。 */
        public final List<String> globalChanged = new ArrayList<>();
        /** 内容已与预设一致、跳过的全局预设文件。 */
        public final List<String> globalSame = new ArrayList<>();
        /** 预设里缺失的文件。 */
        public final List<String> globalMissing = new ArrayList<>();
        /** 被写入 docstring 格式的 Python 模块 .iml。 */
        public final List<String> imlChanged = new ArrayList<>();
        /** 扫描到的 Python 模块 .iml 总数。 */
        public int imlTotal;
        /** 从预设读到的 docstring 格式（DocStringFormat 名称，如 NUMPY）。 */
        public String docstringFormat = DEFAULT_DOCSTRING_FORMAT;
        /** 读写失败等警告。 */
        public final List<String> warnings = new ArrayList<>();
    }

    private MyPresetFiles() {
    }

    /**
     * 应用预设。
     *
     * @param presetLoader 按相对路径取预设内容（不存在返回 null）
     * @param configDir    IDE 配置目录（如 %APPDATA%\JetBrains\PyCharm2026.3）
     * @param codeRoots    扫描项目 .idea / .iml 的根目录
     * @param globalOnly   true 时只写全局文件，不动项目 .iml
     * @param timestamp    备份后缀用的时间戳（yyyyMMdd-HHmmss）
     */
    public static Result apply(Function<String, byte[]> presetLoader, Path configDir, List<Path> codeRoots,
                               boolean globalOnly, String timestamp) {
        Result r = new Result();
        for (String rel : PRESET_FILES) {
            byte[] preset = presetLoader.apply(rel);
            if (preset == null) {
                r.globalMissing.add(rel);
                continue;
            }
            Path dst = configDir.resolve(rel.replace('/', File.separatorChar));
            try {
                if (Files.isRegularFile(dst) && Arrays.equals(Files.readAllBytes(dst), preset)) {
                    r.globalSame.add(rel);
                    continue;
                }
                if (Files.isRegularFile(dst)) {
                    Files.copy(dst, dst.resolveSibling(dst.getFileName() + ".bak-" + timestamp),
                            StandardCopyOption.REPLACE_EXISTING);
                }
                if (dst.getParent() != null) {
                    Files.createDirectories(dst.getParent());
                }
                Files.write(dst, preset, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE);
                r.globalChanged.add(rel);
            } catch (IOException e) {
                r.warnings.add("写入失败: " + dst + " (" + e.getMessage() + ")");
            }
        }

        byte[] docPreset = presetLoader.apply(DOCSTRING_PRESET_FILE);
        if (docPreset != null) {
            r.docstringFormat = parseDocstringFormat(new String(docPreset, StandardCharsets.UTF_8));
        }

        if (!globalOnly) {
            List<Path> imls = findPythonModuleImls(codeRoots, r.warnings);
            r.imlTotal = imls.size();
            for (Path iml : imls) {
                try {
                    if (setDocstringFormat(iml, r.docstringFormat)) {
                        r.imlChanged.add(iml.toString());
                    }
                } catch (IOException | RuntimeException e) {
                    r.warnings.add("更新失败: " + iml + " (" + e.getMessage() + ")");
                }
            }
        }
        return r;
    }

    /** 从 docstring 全局默认预设 XML 里读 format 值（AppPyDocumentationSettings/option[@name='format']）。 */
    static String parseDocstringFormat(String presetXml) {
        Matcher m = Pattern.compile("<option\\s+name=\"format\"\\s+value=\"([^\"]+)\"").matcher(presetXml);
        return m.find() ? m.group(1) : DEFAULT_DOCSTRING_FORMAT;
    }

    /** 收集代码根目录下的 Python 模块 .iml（深度 ≤ 4 找 .idea，排除 node_modules 与 _ 开头的路径）。 */
    static List<Path> findPythonModuleImls(List<Path> roots, List<String> warnings) {
        TreeSet<Path> set = new TreeSet<>();
        for (Path root : roots) {
            if (root == null) {
                continue;
            }
            if (!Files.isDirectory(root)) {
                warnings.add("跳过不存在的目录: " + root);
                continue;
            }
            List<Path> ideaDirs = new ArrayList<>();
            try (Stream<Path> walk = Files.walk(root, 4)) {
                walk.filter(Files::isDirectory)
                        .filter(p -> p.getFileName() != null && ".idea".equals(p.getFileName().toString()))
                        .forEach(p -> {
                            String norm = p.toAbsolutePath().toString().replace('\\', '/');
                            if (!norm.contains("/node_modules/") && !norm.contains("/_")) {
                                ideaDirs.add(p);
                            }
                        });
            } catch (IOException | UncheckedIOException e) {
                warnings.add("扫描目录失败: " + root + " (" + e.getMessage() + ")");
            }
            for (Path idea : ideaDirs) {
                Path projRoot = idea.getParent();
                Path modsXml = idea.resolve("modules.xml");
                List<Path> imlPaths = new ArrayList<>();
                if (Files.isRegularFile(modsXml)) {
                    try {
                        Document doc = newDocumentBuilder().parse(modsXml.toFile());
                        NodeList nl = doc.getElementsByTagName("module");
                        for (int i = 0; i < nl.getLength(); i++) {
                            if (nl.item(i) instanceof Element el) {
                                String fp = el.getAttribute("filepath");
                                if (fp == null || fp.isEmpty()) {
                                    continue;
                                }
                                if (fp.startsWith("$PROJECT_DIR$")) {
                                    fp = projRoot + fp.substring("$PROJECT_DIR$".length());
                                }
                                imlPaths.add(Path.of(fp));
                            }
                        }
                    } catch (Exception e) {
                        warnings.add("解析 modules.xml 失败: " + modsXml + " (" + e.getMessage() + ")");
                    }
                } else {
                    try (Stream<Path> list = Files.list(idea)) {
                        list.filter(p -> p.getFileName() != null && p.getFileName().toString().endsWith(".iml"))
                                .forEach(imlPaths::add);
                    } catch (IOException e) {
                        warnings.add("列出 .idea 目录失败: " + idea + " (" + e.getMessage() + ")");
                    }
                }
                for (Path iml : imlPaths) {
                    try {
                        if (Files.isRegularFile(iml)
                                && Files.readString(iml, StandardCharsets.UTF_8).contains("type=\"PYTHON_MODULE\"")) {
                            set.add(iml.toAbsolutePath().normalize());
                        }
                    } catch (IOException ignored) {
                        // 读取失败的 .iml 跳过
                    }
                }
            }
        }
        return new ArrayList<>(set);
    }

    /**
     * 把单个 .iml 的 PyDocumentationSettings.format 写成指定格式（保持原换行符；写前校验 XML 合法）。
     *
     * @return true 表示内容有改动并已写回
     */
    static boolean setDocstringFormat(Path iml, String format) throws IOException {
        String raw = Files.readString(iml, StandardCharsets.UTF_8);
        String eol = raw.contains("\r\n") ? "\r\n" : "\n";
        String updated = rewriteDocstringFormat(raw, format, eol);
        if (updated == null || updated.equals(raw)) {
            return false;
        }
        validateXml(updated, iml);
        Files.writeString(iml, updated, StandardCharsets.UTF_8);
        return true;
    }

    /** 纯文本改写：已有 format 改值 / 空组件展开 / 有组件无 format 插入 / 无组件在 &lt;/module&gt; 前插入。 */
    static String rewriteDocstringFormat(String raw, String format, String eol) {
        // 1) 已有 format 选项：改值（组件名保证唯一）
        Matcher m1 = Pattern.compile(
                "(<component name=\"PyDocumentationSettings\">[\\s\\S]*?<option name=\"format\" value=\")[^\"]*(\")")
                .matcher(raw);
        if (m1.find()) {
            return m1.replaceFirst("$1" + Matcher.quoteReplacement(format) + "$2");
        }
        // 2) 空组件：展开成带 format 的组件（保留原缩进）
        Matcher m2 = Pattern.compile("(?m)^([ \\t]*)<component name=\"PyDocumentationSettings\"[ \\t]*/>").matcher(raw);
        if (m2.find()) {
            String ind = m2.group(1);
            String rep = ind + "<component name=\"PyDocumentationSettings\">" + eol
                    + ind + "  <option name=\"format\" value=\"" + format + "\" />" + eol
                    + ind + "</component>";
            return replaceMatch(raw, m2, rep);
        }
        // 3) 有组件但没有 format 选项
        String open = "<component name=\"PyDocumentationSettings\">";
        int idx = raw.indexOf(open);
        if (idx >= 0) {
            int at = idx + open.length();
            return raw.substring(0, at) + eol
                    + "    <option name=\"format\" value=\"" + format + "\" />"
                    + raw.substring(at);
        }
        // 4) 没有组件：在 </module> 前插入
        Matcher m4 = Pattern.compile("(?m)^[ \\t]*</module>").matcher(raw);
        if (m4.find()) {
            String rep = "  <component name=\"PyDocumentationSettings\">" + eol
                    + "    <option name=\"format\" value=\"" + format + "\" />" + eol
                    + "  </component>" + eol + "</module>";
            return replaceMatch(raw, m4, rep);
        }
        return null;
    }

    private static String replaceMatch(String raw, Matcher m, String rep) {
        StringBuilder sb = new StringBuilder(raw.length() + rep.length());
        sb.append(raw, 0, m.start());
        sb.append(rep);
        sb.append(raw, m.end(), raw.length());
        return sb.toString();
    }

    private static void validateXml(String xml, Path file) throws IOException {
        try {
            newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        } catch (Exception e) {
            throw new IOException("生成的 .iml 不是合法 XML（未写入 " + file.getFileName() + "）: " + e.getMessage());
        }
    }

    private static DocumentBuilder newDocumentBuilder() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature("http://xml.org/sax/features/external-general-entities", false);
        f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        DocumentBuilder b = f.newDocumentBuilder();
        b.setErrorHandler(new DefaultHandler() {
            @Override
            public void error(SAXParseException e) throws SAXException {
                throw e;
            }

            @Override
            public void fatalError(SAXParseException e) throws SAXException {
                throw e;
            }
        });
        return b;
    }
}
