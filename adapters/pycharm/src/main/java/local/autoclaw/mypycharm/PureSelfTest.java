package local.autoclaw.mypycharm;

import local.autoclaw.core.CompletionKt;
import local.autoclaw.core.CodeSymbol;
import local.autoclaw.core.GraphCommit;
import local.autoclaw.core.GraphKt;
import local.autoclaw.core.NamingKt;
import local.autoclaw.core.ParsedStatus;
import local.autoclaw.core.RelPathMatch;
import local.autoclaw.core.StatusEntry;
import local.autoclaw.core.StatusKt;
import local.autoclaw.core.TocDefinitionSpan;
import local.autoclaw.core.TocEditPlan;
import local.autoclaw.core.TocKt;
import local.autoclaw.core.TocLocateResult;
import local.autoclaw.core.TocMarker;
import local.autoclaw.core.TocNode;
import local.autoclaw.core.TocPathChange;
import local.autoclaw.core.TocTextEdit;
import local.autoclaw.core.WikiLink;
import local.autoclaw.core.WikiMatch;
import local.autoclaw.core.WikiPathQuery;
import local.autoclaw.core.WikiTarget;
import local.autoclaw.core.WrapperMatch;
import local.autoclaw.core.WrapperScriptKt;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 适配层 + Kotlin core 的冒烟测试，对齐 adapters/vscode 的 test/smoke.mjs：
 * ① 真实包装脚本解析（myobsidian-gl.sh 命中、gl.sh 转发脚本跳过）；
 * ② 合成 status 解析（中文路径/重命名/双状态/删除）；
 * ③ 真实分离仓库只读探测（与运行时完全一致的命令）；
 * ④ 同名文件系列 / 补全上下文 / 提交图解析断言。
 * 直接 `java local.autoclaw.mypycharm.PureSelfTest [codeRoot]` 运行。
 */
public final class PureSelfTest {
    private static int failures = 0;

    public static void main(String[] args) {
        String code = args.length > 0 ? args[0] : "E:/HOME/Code";

        // 1) 真实包装脚本解析
        try {
            String my = Files.readString(Path.of(code, "myobsidian-gl.sh"));
            WrapperMatch m = WrapperScriptKt.parseWrapperScript(my);
            eq(m.getGitDir(), "E:/HOME/Code/obsidian-my-obsidian-git", "myobsidian gitDir");
            eq(m.getWorkTree(), "E:/HOME/Code/obsidian/obsidian-my-obsidian", "myobsidian workTree");
            String fwd = Files.readString(Path.of(code, "gl.sh"));
            WrapperMatch f = WrapperScriptKt.parseWrapperScript(fwd);
            check(f.getGitDir() == null && f.getWorkTree() == null, "转发脚本（gl.sh）应被自然跳过");
            System.out.println("OK myobsidian-gl.sh 解析正确；gl.sh 转发脚本被跳过");
            System.out.println("  — Code 根目录全部 gl 脚本的发现结果 —");
            try (var s = Files.list(Path.of(code))) {
                s.map(p -> p.getFileName().toString())
                        .filter(WrapperScriptKt::isWrapperScriptName)
                        .sorted()
                        .forEach(name -> {
                            try {
                                WrapperMatch w = WrapperScriptKt.parseWrapperScript(Files.readString(Path.of(code, name)));
                                System.out.println("  " + name + " → "
                                        + (w.getGitDir() != null ? w.getWorkTree() + " ⇄ " + w.getGitDir() : "(转发/无绑定，跳过)"));
                            } catch (Exception e) {
                                System.out.println("  " + name + " → (读取失败: " + e.getMessage() + ")");
                            }
                        });
            }
        } catch (Exception e) {
            fail("真实包装脚本解析失败: " + e);
        }

        // 2) 合成 status：中文路径 + 重命名 + 暂存后又修改 + 删除 + 未跟踪
        String z = "## main...origin/main [ahead 1, behind 2]\0MM 工作/文件.md\0R  新位置/新名.md\0旧位置/旧名.md\0?? 未跟踪 新文件.md\0 D 删了.md\0";
        ParsedStatus parsed = StatusKt.parseStatus(z);
        eq(parsed.getBranch(), "main", "branch");
        eq(parsed.getUpstream(), "origin/main", "upstream");
        eq(String.valueOf(parsed.getAhead()), "1", "ahead");
        eq(String.valueOf(parsed.getBehind()), "2", "behind");
        eq(String.valueOf(parsed.getEntries().length), "4", "entries");
        var g = StatusKt.splitGroups(parsed.getEntries());
        check(g.getIndex().length == 2, "index 组应为 MM + R，实际 " + g.getIndex().length);
        check(g.getWorktree().length == 3, "worktree 组应为 MM + ?? + D，实际 " + g.getWorktree().length);
        StatusEntry ren = null;
        for (StatusEntry e : parsed.getEntries()) {
            if (e.getX().equals("R")) {
                ren = e;
                break;
            }
        }
        check(ren != null && "旧位置/旧名.md".equals(ren.getOrigPath()), "重命名原路径解析");
        System.out.println("OK status 解析（中文路径/重命名/双状态/删除）正确");

        // 3) 真实分离仓库只读探测：与插件运行时的命令完全一致
        try {
            GitCmd.Result r = GitCmd.git(
                    "E:/HOME/Code/obsidian-my-obsidian-git",
                    List.of("status", "--porcelain", "-z", "-b", "--untracked-files=normal"),
                    "E:/HOME/Code/obsidian/obsidian-my-obsidian", 30000);
            if (r.code == 0) {
                ParsedStatus real = StatusKt.parseStatus(r.stdout);
                System.out.println("OK 真实 myobsidian 仓库只读探测：分支 " + real.getBranch()
                        + "，变更条目 " + real.getEntries().length);
            } else {
                System.out.println("（提示）真实仓库探测未成功（git 不可用或路径变化）：" + r.firstStderrLine());
            }
        } catch (Exception e) {
            System.out.println("（提示）真实仓库探测异常：" + e);
        }

        // 补充：补全上下文检测（对齐 completion.ts：[[ 可在行中；./ 需在行首）
        String doc = "text = \"[[src/ma";
        completionCtxCheck(doc, doc.length(), "src/ma", false);
        doc = "./sub/";
        completionCtxCheck(doc, doc.length(), "./sub/", true);
        WikiTarget wt = CompletionKt.parseWikiTarget("src/app.py:ru");
        eq(wt.getPathPart(), "src/app.py", "wiki 成员路径");
        eq(wt.getMemberPart(), "ru", "wiki 成员查询");
        eq(String.valueOf(wt.getHasMember()), "true", "wiki 成员模式");
        WikiTarget relTarget = CompletionKt.parseWikiTarget("../a/b/");
        eq(String.valueOf(relTarget.getDirPart()), "../a/b/", "wiki 相对目录前缀");
        WikiPathQuery pqDot = CompletionKt.parsePathQuery("./.");
        eq(pqDot.getDirPart(), "./", "路径过滤 . 目录前缀");
        eq(pqDot.getMode(), "files", "路径中的点筛文件");
        eq(String.valueOf(pqDot.getRelative()), "true", "路径过滤 . 为相对目录");
        WikiPathQuery pqSlash = CompletionKt.parsePathQuery(".//");
        eq(pqSlash.getDirPart(), "./", "路径过滤 // 目录前缀");
        eq(pqSlash.getMode(), "dirs", "路径中的斜杠筛文件夹");
        WikiPathQuery pqDotQuery = CompletionKt.parsePathQuery("./.py");
        eq(pqDotQuery.getMode(), "files", "./.py 筛文件");
        eq(pqDotQuery.getFilter(), "py", "./.py 过滤词");
        WikiPathQuery pqNested = CompletionKt.parsePathQuery("./sub//src");
        eq(pqNested.getDirPart(), "./sub/", "./sub//src 目录前缀");
        eq(pqNested.getMode(), "dirs", "./sub//src 筛文件夹");
        eq(pqNested.getFilter(), "src", "./sub//src 过滤词");
        WikiPathQuery pqWorkspace = CompletionKt.parsePathQuery("src/.");
        eq(pqWorkspace.getDirPart(), "src/", "工作区路径过滤目录前缀");
        eq(pqWorkspace.getMode(), "files", "工作区路径点筛文件");
        eq(String.valueOf(pqWorkspace.getRelative()), "false", "工作区路径过滤非相对");
        WikiPathQuery pqWorkspaceSlash = CompletionKt.parsePathQuery("src//");
        eq(pqWorkspaceSlash.getMode(), "dirs", "工作区路径斜杠筛文件夹");
        WikiLink[] wikiLinks = CompletionKt.scanWikiLinks(
                "见 [[ai-service/atguigu/infrastructure/db.py]]、[[pkg/app.py:handle]] 以及 [[a [b]]]");
        eq(String.valueOf(wikiLinks.length), "2", "wiki 链接扫描数量");
        eq(wikiLinks[0].getPathPart(), "ai-service/atguigu/infrastructure/db.py", "wiki 链接路径");
        eq(String.valueOf(wikiLinks[0].getHasMember()), "false", "wiki 链接无成员");
        eq(wikiLinks[1].getPathPart(), "pkg/app.py", "wiki 成员链接路径");
        eq(wikiLinks[1].getMemberPart(), "handle", "wiki 成员链接成员");
        CodeSymbol[] syms = CompletionKt.scanPythonSymbols(
                "class Foo:\n    def bar(self):\n        for i in range(3):\n            x = i\nwhile x:\n    x -= 1\n");
        Map<String, String> symKinds = new HashMap<>();
        for (CodeSymbol s : syms) {
            symKinds.put(s.getName() + ":" + s.getLine(), s.getKind());
        }
        eq(symKinds.get("Foo:1"), "class", "扫描 Python 类");
        eq(symKinds.get("bar:2"), "function", "扫描 Python 函数");
        eq(symKinds.get("3:3"), "loop", "扫描 Python for 循环");
        eq(symKinds.get("5:5"), "loop", "扫描 Python while 循环");
        eq(symKinds.get("x:4"), "variable", "扫描 Python 变量");
        System.out.println("OK 补全上下文与 Python 符号/循环扫描正确");

        // 4) 新建同名其他文件：默认输入（base + 点号）与同名最小序号
        eq(NamingKt.defaultSameNameInput("test.py"), "test.", "默认输入保留 base + 点号");
        eq(NamingKt.defaultSameNameInput("Makefile"), "Makefile.", "无扩展名默认输入");
        eq(NamingKt.defaultSameNameInput("a.b.py"), "a.b.", "多段扩展名默认输入");
        eq(NamingKt.pickSameNameTarget("test.md", arr(), 10000), "test.md", "未占用原样返回");
        eq(NamingKt.pickSameNameTarget(" test.md ", arr(), 10000), "test.md", "输入 trim");
        eq(NamingKt.pickSameNameTarget("test.md", arr("test.md"), 10000), "test_0.md", "同名加序号");
        eq(NamingKt.pickSameNameTarget("test.md", arr("test.md", "test_0.md", "test_2.md"), 10000),
                "test_1.md", "取最小未占用序号（跳过空洞）");
        eq(NamingKt.pickSameNameTarget("bar.txt", arr("bar.txt", "bar_0.txt"), 10000),
                "bar_1.txt", "整名修改后仍按新名加序号");
        eq(NamingKt.pickSameNameTarget("noext", arr("noext"), 10000), "noext_0", "无扩展名也能加序号");
        eq(NamingKt.pickSameNameTarget("TEST.md", arr("test.md"), 10000), "TEST_0.md", "大小写不敏感比较、保留原大小写");
        Set<String> full = new HashSet<>();
        full.add("t.md");
        for (int i = 0; i < 10000; i++) {
            full.add("t_" + i + ".md");
        }
        check(NamingKt.pickSameNameTarget("t.md", full.toArray(new String[0]), 10000) == null, "序号用尽返回 null");
        System.out.println("OK 新建同名其他文件：默认输入 + 同名最小序号（含上限）正确");

        // 5) 生成同名数据文件：<base>_data<ext>，已存在取最小未占用序号
        eq(NamingKt.defaultDataFileName("test.py"), "test_data.py", "数据文件基准名");
        eq(NamingKt.defaultDataFileName("a.b.py"), "a.b_data.py", "多段扩展名数据文件名");
        eq(NamingKt.defaultDataFileName("Makefile"), "Makefile_data", "无扩展名数据文件名");
        eq(NamingKt.defaultDataFileName(".gitignore"), ".gitignore_data", "点开头文件名");
        eq(NamingKt.defaultDataFileName(""), "", "空文件名返回空");
        eq(NamingKt.defaultDataFileName(null), "", "null 文件名返回空");
        eq(NamingKt.pickDataFileTarget("test.py", arr(), 10000), "test_data.py", "未占用原样返回基准名");
        eq(NamingKt.pickDataFileTarget("test.py", arr("test.py"), 10000), "test_data.py", "源文件自身不占用目标名");
        eq(NamingKt.pickDataFileTarget("test.py", arr("test_data.py"), 10000),
                "test_data_0.py", "数据文件已存在加序号");
        eq(NamingKt.pickDataFileTarget("test.py", arr("test_data.py", "test_data_0.py", "test_data_2.py"), 10000),
                "test_data_1.py", "取最小未占用序号（跳过空洞）");
        eq(NamingKt.pickDataFileTarget("TEST.py", arr("test_data.py"), 10000),
                "TEST_data_0.py", "大小写不敏感比较、保留原大小写");
        eq(NamingKt.pickDataFileTarget("Makefile", arr("makefile_data"), 10000),
                "Makefile_data_0", "无扩展名数据文件也能加序号");
        Set<String> dataFull = new HashSet<>();
        dataFull.add("t_data.py");
        for (int i = 0; i < 10000; i++) {
            dataFull.add("t_data_" + i + ".py");
        }
        check(NamingKt.pickDataFileTarget("t.py", dataFull.toArray(new String[0]), 10000) == null, "数据文件序号用尽返回 null");
        System.out.println("OK 生成同名数据文件：基准名 + 最小未占用序号（含上限）正确");

        // 6) 配置生成的自定义同名文件规则：后缀校验 / 目标名 / 模板渲染
        check(NamingKt.isValidCustomSuffix("_data"), "合法后缀");
        check(NamingKt.isValidCustomSuffix(".data"), "允许含点号后缀");
        check(!NamingKt.isValidCustomSuffix(""), "空后缀非法");
        check(!NamingKt.isValidCustomSuffix(null), "null 后缀非法");
        check(!NamingKt.isValidCustomSuffix("a/b"), "含斜杠后缀非法");
        check(!NamingKt.isValidCustomSuffix("a b"), "含空白后缀非法");
        eq(NamingKt.customRuleBaseName("test.py", "_data"), "test_data.py", "规则基准名");
        eq(NamingKt.customRuleBaseName("a.b.py", ".spec"), "a.b.spec.py", "多段扩展名规则基准名");
        eq(NamingKt.customRuleBaseName("Makefile", "_cfg"), "Makefile_cfg", "无扩展名规则基准名");
        eq(NamingKt.customRuleBaseName("test.py", "a/b"), "", "非法后缀返回空");
        eq(NamingKt.pickCustomRuleTarget("test.py", "_data", arr(), 10000),
                "test_data.py", "规则未占用原样返回");
        eq(NamingKt.pickCustomRuleTarget("test.py", "_data", arr("test_data.py"), 10000),
                "test_data_0.py", "规则已存在加序号");
        eq(NamingKt.pickCustomRuleTarget("test.py", "_data", arr("test_data.py", "test_data_0.py", "test_data_2.py"), 10000),
                "test_data_1.py", "规则取最小未占用序号（跳过空洞）");
        eq(NamingKt.pickCustomRuleTarget("test.py", "a/b", arr(), 10000),
                null, "非法后缀目标名为 null");
        eq(NamingKt.renderCustomTemplate("src={{source}} base={{base}} dst={{target}}\\nend",
                        "test.py", "test_data.py"),
                "src=test.py base=test dst=test_data.py\nend", "模板占位符与换行");
        eq(NamingKt.renderCustomTemplate("", "test.py", "test_data.py"), "", "空模板");
        eq(NamingKt.renderCustomTemplate(null, "test.py", "test_data.py"), "", "null 模板");
        System.out.println("OK 配置生成规则：后缀校验 + 目标名 + 模板渲染正确");

        // 7) 提交图解析（core 单一实现，两端共用）
        String logLine = "* \u0001abc\u001fp1 p2\u001fabc123\u001fAnn\u001f1700000000\u001fsubject\u001f";
        GraphCommit[] commits = GraphKt.parseGraphLog(logLine);
        check(commits.length == 1, "提交图应解析出 1 条");
        if (commits.length == 1) {
            eq(commits[0].getId(), "abc", "提交 id");
            eq(String.valueOf(commits[0].getParents().length), "2", "父提交数");
            eq(commits[0].getShortId(), "abc123", "短哈希");
            eq(String.valueOf(commits[0].getTime()), "1.7E9", "提交时间");
        }
        System.out.println("OK 提交图解析正确");

        // 8) TOC 大纲标记解析 + 树组装（core 单一实现，两端共用）
        String tocText = "\uFEFF# (toc:1:总览)\r\n"
                + "// (toc:1.2:配置说明)\r\n"
                + "<!-- (toc:1.10:第十项) -->\n"
                + "* (toc:1.9:第九项)\n"
                + "x = 1  # (toc:2:常见问题) (toc:2.1:启动失败) (toc:2.1:重复的启动失败)\n"
                + "# (toc:-:非法序号) (toc:1.a:非法位置) (toc:3:) (toc:4:   ) (toc:3.2:缺父节点)\n"
                + "# toc[9][旧语法不再识别]\n"
                + "# 普通注释没有标记\n";
        TocMarker[] tocMarkers = TocKt.scanToc(tocText, "docs/demo.py");
        eq(tocMarkers.length, 8, "toc 标记数");
        eq(tocMarkers[0].getPath(), "1", "toc 第一条位置");
        eq(tocMarkers[0].getTitle(), "总览", "toc 第一条节点名");
        eq(tocMarkers[0].getFile(), "docs/demo.py", "toc 第一条文件");
        eq(tocMarkers[0].getLine(), 1, "toc 第一条行号");
        eq(tocMarkers[1].getPath(), "1.2", "toc 第二条位置");
        eq(tocMarkers[1].getLine(), 2, "toc 第二条行号");
        eq(tocMarkers[2].getPath(), "1.10", "toc 1.10 位置");
        eq(tocMarkers[3].getPath(), "1.9", "toc 1.9 位置");
        eq(tocMarkers[4].getTitle(), "常见问题", "toc 2 节点名");
        eq(tocMarkers[5].getPath(), "2.1", "toc 2.1 位置");
        eq(tocMarkers[7].getPath(), "3.2", "toc 缺父节点的 3.2");

        TocNode[] tocRoots = TocKt.buildTocTree(tocMarkers);
        eq(tocRoots.length, 3, "toc 顶层节点数");
        TocNode t1 = tocRoots[0];
        eq(t1.getPath(), "1", "toc 顶层 1");
        eq(t1.getTitle(), "总览", "toc 顶层 1 标题");
        check(!t1.getPlaceholder(), "toc 顶层 1 非占位");
        eq(t1.getDuplicates(), 0, "toc 顶层 1 无重复");
        eq(t1.getChildren().length, 3, "toc 1 的子节点数");
        eq(t1.getChildren()[0].getPath(), "1.2", "toc 数字排序第 1 个");
        eq(t1.getChildren()[1].getPath(), "1.9", "toc 数字排序 1.9 在 1.10 前");
        eq(t1.getChildren()[2].getPath(), "1.10", "toc 数字排序 1.10 最后");
        TocNode t2 = tocRoots[1];
        eq(t2.getPath(), "2", "toc 顶层 2");
        eq(t2.getChildren().length, 1, "toc 2 的子节点数");
        eq(t2.getChildren()[0].getPath(), "2.1", "toc 2.1");
        eq(t2.getChildren()[0].getDuplicates(), 1, "toc 位置重复计数");
        eq(t2.getChildren()[0].getOccurrences().length, 2, "toc 重复位置保留全部标记用于展示");
        eq(t2.getChildren()[0].getOccurrences()[0].getTitle(), "启动失败", "toc 重复位置第一条节点名");
        eq(t2.getChildren()[0].getOccurrences()[1].getTitle(), "重复的启动失败", "toc 重复位置第二条节点名");
        eq(t2.getChildren()[0].getOccurrences()[1].getFile(), "docs/demo.py", "toc 重复位置文件");
        eq(t2.getChildren()[0].getOccurrences()[1].getLine(), 5, "toc 重复位置行号");
        eq(t1.getOccurrences().length, 1, "toc 唯一位置只有一条 occurrence");
        TocNode t3 = tocRoots[2];
        eq(t3.getPath(), "3", "toc 顶层 3");
        check(t3.getPlaceholder(), "toc 缺父节点占位");
        eq(t3.getTitle(), "未命名", "toc 占位节点名");
        check(t3.getFile() == null, "toc 占位节点 file 为 null");
        eq(t3.getLine(), 0, "toc 占位节点行号 0");
        eq(t3.getChildren().length, 1, "toc 占位节点子节点数");
        eq(t3.getChildren()[0].getTitle(), "缺父节点", "toc 3.2 标题");
        eq(t3.getChildren()[0].getLine(), 6, "toc 3.2 行号");
        eq(t3.getOccurrences().length, 0, "toc 占位节点没有 occurrence");
        // 同一批标记重复传入（重复收录同一文件）不应误报位置重复
        TocMarker[] tocDoubled = new TocMarker[tocMarkers.length * 2];
        System.arraycopy(tocMarkers, 0, tocDoubled, 0, tocMarkers.length);
        System.arraycopy(tocMarkers, 0, tocDoubled, tocMarkers.length, tocMarkers.length);
        TocNode[] tocDedupRoots = TocKt.buildTocTree(tocDoubled);
        eq(tocDedupRoots.length, 3, "toc 重复收录后顶层节点数不变");
        eq(tocDedupRoots[0].getDuplicates(), 0, "toc 完全相同标记去重后不报重复");
        eq(tocDedupRoots[1].getChildren()[0].getDuplicates(), 1, "toc 不同标题的同位置仍报重复");
        // HTML 文档里的源码片段（<pre> 内）不是注释，不能算 toc 标记，也不能被改写
        String tocHtml = "<html>\n<pre>\n  (toc:1:入口) toc[9][旧语法]\n</pre>\n<!-- (toc:2:说明) -->\n</html>\n";
        TocMarker[] tocHtmlMarkers = TocKt.scanToc(tocHtml, "docs/demo.html");
        eq(tocHtmlMarkers.length, 1, "html 只扫描注释内的 toc 标记");
        eq(tocHtmlMarkers[0].getPath(), "2", "html 注释标记位置");
        eq(tocHtmlMarkers[0].getLine(), 5, "html 注释标记行号");
        TocTextEdit[] tocHtmlEdits = TocKt.computeTocTextEditsForFile(tocHtml, "docs/demo.html",
                new TocPathChange[]{new TocPathChange("2", "3")});
        eq(tocHtmlEdits.length, 1, "html 只改写注释内标记");
        eq(applyTocEdits(tocHtml, tocHtmlEdits),
                "<html>\n<pre>\n  (toc:1:入口) toc[9][旧语法]\n</pre>\n<!-- (toc:3:说明) -->\n</html>\n",
                "html 注释外片段保持不变");
        String oldSyntaxText = "# toc[1][A]\n";
        eq(TocKt.scanToc(oldSyntaxText, "docs/old.py").length, 0, "旧 toc[...] 语法不再识别");
        eq(TocKt.computeTocTextEditsForFile(oldSyntaxText, "docs/old.md",
                new TocPathChange[]{new TocPathChange("1", "2")}).length, 0, "旧 toc[...] 语法不再改写");
        // 定义范围（供编辑器重复定义告警使用）：行号、UTF-16 列区间与遮罩规则必须和 scanToc 一致
        TocDefinitionSpan[] tocSpans = TocKt.scanTocDefinitionSpans(tocText, "docs/demo.py");
        eq(tocSpans.length, 8, "toc 定义范围数量");
        String firstTocLine = tocText.split("\n", -1)[0];
        eq(tocSpans[0].getPath(), "1", "toc 定义范围位置");
        eq(tocSpans[0].getLine(), 1, "toc 定义范围行号");
        eq(tocSpans[0].getStartColumn(), firstTocLine.indexOf("(toc:1:总览)"), "toc 定义范围起始列");
        eq(tocSpans[0].getEndColumn(), firstTocLine.indexOf("(toc:1:总览)") + "(toc:1:总览)".length(), "toc 定义范围结束列");
        long line5Spans = java.util.Arrays.stream(tocSpans).filter(s -> s.getLine() == 5).count();
        eq((int) line5Spans, 3, "toc 单行多定义范围都返回");
        TocDefinitionSpan[] tocHtmlSpans = TocKt.scanTocDefinitionSpans(tocHtml, "docs/demo.html");
        eq(tocHtmlSpans.length, 1, "html 定义范围只含注释内标记");
        eq(tocHtmlSpans[0].getLine(), 5, "html 定义范围行号");
        eq(tocHtmlSpans[0].getStartColumn(), 5, "html 定义范围起始列");
        System.out.println("OK TOC 标记解析 + 大纲树组装（数字排序/占位/重复）正确");

        // 9) TOC 树编辑：缩进 / 取消缩进 / 拖拽排序自动改序号 + 文本改写（含环形编号交换/重复标记/单行多标记）
        String editBase = "# (toc:1:总览)\n# (toc:1.1:配置)\n# (toc:2:常见问题)\n# (toc:2.1:启动失败)\n";
        TocNode[] editRoots = TocKt.buildTocTree(TocKt.scanToc(editBase, "doc.py"));
        TocEditPlan indentPlan = TocKt.editTocIndent(editRoots, arr("2"));
        check(indentPlan.getChanged(), "TOC 缩进应发生变化");
        eq(indentPlan.getRoots().length, 1, "TOC 缩进后顶层只剩 1 个");
        eq(indentPlan.getRoots()[0].getChildren().length, 2, "TOC 缩进后 1 有 2 个子节点");
        eq(indentPlan.getRoots()[0].getChildren()[1].getPath(), "1.2", "TOC 缩进后新路径 1.2");
        eq(indentPlan.getRoots()[0].getChildren()[1].getTitle(), "常见问题", "TOC 缩进后 1.2 标题");
        eq(indentPlan.getRoots()[0].getChildren()[1].getChildren()[0].getPath(), "1.2.1", "TOC 缩进后代跟着改序号");
        Map<String, String> indentMap = tocChangeMap(indentPlan.getChanges());
        eq(indentMap.get("2"), "1.2", "TOC 缩进映射 2→1.2");
        eq(indentMap.get("2.1"), "1.2.1", "TOC 缩进映射 2.1→1.2.1");
        TocTextEdit[] indentEdits = TocKt.computeTocTextEdits(editBase, indentPlan.getChanges());
        eq(indentEdits.length, 2, "TOC 缩进文本替换数");
        eq(applyTocEdits(editBase, indentEdits),
                "# (toc:1:总览)\n# (toc:1.1:配置)\n# (toc:1.2:常见问题)\n# (toc:1.2.1:启动失败)\n",
                "TOC 缩进文本改写结果");

        TocEditPlan firstIndent = TocKt.editTocIndent(editRoots, arr("1"));
        check(!firstIndent.getChanged(), "TOC 第一个节点不能缩进");
        check(firstIndent.getMessage() != null && !firstIndent.getMessage().isEmpty(), "TOC 不能缩进应带提示");
        TocEditPlan firstOutdent = TocKt.editTocOutdent(editRoots, arr("1"));
        check(!firstOutdent.getChanged(), "TOC 顶层节点不能取消缩进");

        // 环形编号交换（一次性匹配原文本，不能顺序替换互相覆盖）
        String swapText = "# (toc:1:A)\n# (toc:2:B)\n# (toc:3:C)\n";
        TocNode[] swapRoots = TocKt.buildTocTree(TocKt.scanToc(swapText, "swap.py"));
        TocEditPlan swapPlan = TocKt.editTocMoveBefore(swapRoots, arr("3"), "1");
        check(swapPlan.getChanged(), "TOC 拖动 C 到 A 前应变化");
        eq(swapPlan.getRoots()[0].getTitle(), "C", "TOC 拖动后顶层第一个是 C");
        eq(swapPlan.getRoots()[1].getTitle(), "A", "TOC 拖动后顶层第二个是 A");
        eq(swapPlan.getRoots()[2].getTitle(), "B", "TOC 拖动后顶层第三个是 B");
        Map<String, String> swapMap = tocChangeMap(swapPlan.getChanges());
        eq(swapMap.get("1"), "2", "TOC 环形映射 1→2");
        eq(swapMap.get("2"), "3", "TOC 环形映射 2→3");
        eq(swapMap.get("3"), "1", "TOC 环形映射 3→1");
        TocTextEdit[] swapEdits = TocKt.computeTocTextEdits(swapText, swapPlan.getChanges());
        eq(swapEdits.length, 3, "TOC 环形文本替换数");
        eq(applyTocEdits(swapText, swapEdits), "# (toc:2:A)\n# (toc:3:B)\n# (toc:1:C)\n", "TOC 环形改序号结果");

        // 多选连续块缩进 / 取消缩进
        String blockText = "# (toc:1:A)\n# (toc:2:B)\n# (toc:3:C)\n# (toc:4:D)\n";
        TocNode[] blockRoots = TocKt.buildTocTree(TocKt.scanToc(blockText, "block.py"));
        TocEditPlan blockIndent = TocKt.editTocIndent(blockRoots, arr("2", "3"));
        check(blockIndent.getChanged(), "TOC 多选缩进应变化");
        eq(blockIndent.getRoots().length, 2, "TOC 多选缩进后顶层 2 个");
        eq(blockIndent.getRoots()[0].getChildren().length, 2, "TOC 多选缩进后 A 下 2 个节点");
        eq(blockIndent.getRoots()[0].getChildren()[0].getTitle(), "B", "TOC 多选缩进 B 在前");
        eq(blockIndent.getRoots()[0].getChildren()[1].getTitle(), "C", "TOC 多选缩进 C 在后");
        eq(blockIndent.getRoots()[1].getPath(), "4", "TOC 多选缩进后 D 保持 4（移出的空号保留）");
        eq(blockIndent.getRoots()[1].getTitle(), "D", "TOC 多选缩进后 D 标题");
        TocEditPlan blockOutdent = TocKt.editTocOutdent(blockIndent.getRoots(), arr("1.1", "1.2"));
        check(blockOutdent.getChanged(), "TOC 多选取消缩进应变化");
        eq(blockOutdent.getRoots().length, 4, "TOC 多选取消缩进恢复顶层 4 个");
        String blockIndentedText = applyTocEdits(blockText,
                TocKt.computeTocTextEdits(blockText, blockIndent.getChanges()));
        eq(blockIndentedText, "# (toc:1:A)\n# (toc:1.1:B)\n# (toc:1.2:C)\n# (toc:4:D)\n", "TOC 多选缩进文本改写结果");
        eq(applyTocEdits(blockIndentedText,
                        TocKt.computeTocTextEdits(blockIndentedText, blockOutdent.getChanges())), blockText,
                "TOC 缩进再取消缩进后文本恢复原序号");

        // 占位父节点：子节点取消缩进后空占位被清理
        String phText = "# (toc:1:A)\n# (toc:3.1:C)\n";
        TocNode[] phRoots = TocKt.buildTocTree(TocKt.scanToc(phText, "ph.py"));
        TocEditPlan phOutdent = TocKt.editTocOutdent(phRoots, arr("3.1"));
        check(phOutdent.getChanged(), "TOC 占位下子节点取消缩进应变化");
        eq(phOutdent.getRoots().length, 2, "TOC 占位清理后顶层 2 个");
        eq(phOutdent.getRoots()[0].getTitle(), "A", "TOC 占位清理后第 1 个 A");
        eq(phOutdent.getRoots()[1].getTitle(), "C", "TOC 占位清理后第 2 个 C");
        eq(phOutdent.getRoots()[1].getPath(), "2", "TOC 占位清理后 C 变 2");
        eq(applyTocEdits(phText, TocKt.computeTocTextEdits(phText, phOutdent.getChanges())),
                "# (toc:1:A)\n# (toc:2:C)\n", "TOC 占位清理文本改写");

        // 拖到节点上：同父级越过目标重排；跨父级挂到目标末尾；禁止拖到自身/子节点下
        String dropText = "# (toc:1:A)\n# (toc:1.1:A1)\n# (toc:2:B)\n";
        TocNode[] dropRoots = TocKt.buildTocTree(TocKt.scanToc(dropText, "drop.py"));
        TocEditPlan dropCross = TocKt.editTocDropOn(dropRoots, arr("2"), "1.1");
        check(dropCross.getChanged(), "TOC 拖到其他父级节点应变化");
        eq(dropCross.getRoots().length, 1, "TOC 跨父级拖放后只剩 1 个顶层");
        eq(dropCross.getRoots()[0].getChildren()[0].getChildren()[0].getPath(), "1.1.1", "TOC 跨父级拖放成为目标子节点");
        eq(dropCross.getRoots()[0].getChildren()[0].getChildren()[0].getTitle(), "B", "TOC 跨父级拖放节点 B");
        TocEditPlan dropSame = TocKt.editTocDropOn(dropRoots, arr("2"), "1");
        check(dropSame.getChanged(), "TOC 同父级越过目标重排应变化");
        eq(dropSame.getRoots()[0].getTitle(), "B", "TOC 同父级拖到前一个节点上后 B 在前");
        eq(dropSame.getRoots()[1].getTitle(), "A", "TOC 同父级重排后 A 在后");
        TocEditPlan dropSelf = TocKt.editTocDropOn(dropRoots, arr("1"), "1.1");
        check(!dropSelf.getChanged(), "TOC 不能把父节点拖进自己的子节点");
        TocEditPlan dropOnSelf = TocKt.editTocDropOn(dropRoots, arr("1"), "1");
        check(!dropOnSelf.getChanged(), "TOC 不能拖到自身");

        // 同位置重复标记都要同步改写；单行多标记与非法标记互不影响
        String dupText = "# (toc:1:A)\n# (toc:2:B)\n# (toc:2:B2)\n";
        TocNode[] dupRoots = TocKt.buildTocTree(TocKt.scanToc(dupText, "dup.py"));
        TocEditPlan dupPlan = TocKt.editTocIndent(dupRoots, arr("2"));
        eq(dupPlan.getRoots()[0].getChildren()[0].getOccurrences().length, 2,
                "TOC 结构调整后重复位置的全部标记仍保留");
        eq(dupPlan.getRoots()[0].getChildren()[0].getOccurrences()[1].getTitle(), "B2",
                "TOC 结构调整后 duplicate 节点名保留");
        eq(TocKt.computeTocTextEdits(dupText, dupPlan.getChanges()).length, 2, "TOC 重复标记两处都改写");
        eq(applyTocEdits(dupText, TocKt.computeTocTextEdits(dupText, dupPlan.getChanges())),
                "# (toc:1:A)\n# (toc:1.1:B)\n# (toc:1.1:B2)\n", "TOC 重复标记改写结果");

        // 下移并空出序号：节点及后续同级的后代同步改序号，已有空号也保留
        String shiftText = "# (toc:1:A)\n# (toc:2:B)\n# (toc:2.1:B1)\n# (toc:2.2:B2)\n"
                + "# (toc:3:C)\n# (toc:3.1:C1)\n";
        TocNode[] shiftRoots = TocKt.buildTocTree(TocKt.scanToc(shiftText, "shift.py"));
        TocEditPlan shiftPlan = TocKt.editTocShiftDown(shiftRoots, "2", 2);
        check(shiftPlan.getChanged(), "TOC 下移并空出序号应变化");
        eq(shiftPlan.getRoots().length, 3, "TOC 下移后顶层节点数不变");
        eq(shiftPlan.getRoots()[0].getPath(), "1", "TOC 下移前一个节点不变");
        eq(shiftPlan.getRoots()[1].getPath(), "4", "TOC 下移目标 2→4");
        eq(shiftPlan.getRoots()[1].getChildren()[0].getPath(), "4.1", "TOC 下移目标后代 2.1→4.1");
        eq(shiftPlan.getRoots()[1].getChildren()[1].getPath(), "4.2", "TOC 下移目标后代 2.2→4.2");
        eq(shiftPlan.getRoots()[2].getPath(), "5", "TOC 下移后续同级 3→5");
        eq(shiftPlan.getRoots()[2].getChildren()[0].getPath(), "5.1", "TOC 下移后续同级后代 3.1→5.1");
        Map<String, String> shiftMap = tocChangeMap(shiftPlan.getChanges());
        eq(shiftMap.get("2"), "4", "TOC 下移映射 2→4");
        eq(shiftMap.get("3.1"), "5.1", "TOC 下移映射 3.1→5.1");
        eq(TocKt.computeTocTextEdits(shiftText, shiftPlan.getChanges()).length, 5,
                "TOC 下移改写 5 处标记");
        eq(applyTocEdits(shiftText, TocKt.computeTocTextEdits(shiftText, shiftPlan.getChanges())),
                "# (toc:1:A)\n# (toc:4:B)\n# (toc:4.1:B1)\n# (toc:4.2:B2)\n"
                        + "# (toc:5:C)\n# (toc:5.1:C1)\n",
                "TOC 下移并空出序号文本改写结果");
        // 已经空出过序号的树再次下移，保留已有空号（4→6、5→7）
        TocEditPlan shiftAgain = TocKt.editTocShiftDown(shiftPlan.getRoots(), "4", 2);
        eq(shiftAgain.getRoots()[1].getPath(), "6", "TOC 已有空号时再次下移 4→6");
        eq(shiftAgain.getRoots()[2].getPath(), "7", "TOC 已有空号时后续同级 5→7");
        eq(shiftAgain.getRoots()[1].getChildren()[1].getPath(), "6.2", "TOC 再次下移后代 4.2→6.2");
        // 嵌套节点下移：只影响它的同级与后代
        TocEditPlan nestedShift = TocKt.editTocShiftDown(shiftRoots, "2.1", 2);
        eq(nestedShift.getRoots()[1].getPath(), "2", "TOC 嵌套节点下移时父节点不变");
        eq(nestedShift.getRoots()[1].getChildren()[0].getPath(), "2.3", "TOC 嵌套节点 2.1 下移 2→2.3");
        eq(nestedShift.getRoots()[1].getChildren()[1].getPath(), "2.4", "TOC 嵌套节点后续同级 2.2→2.4");
        eq(nestedShift.getRoots()[2].getPath(), "3", "TOC 嵌套节点下移不影响父级的后续同级");
        // 非法参数与重复标记
        TocEditPlan zeroShift = TocKt.editTocShiftDown(shiftRoots, "2", 0);
        check(!zeroShift.getChanged(), "TOC 下移 0 个序号不生效");
        check(zeroShift.getMessage() != null && !zeroShift.getMessage().isEmpty(), "TOC 下移非法参数带提示");
        String shiftDupText = "# (toc:1:A)\n# (toc:2:B)\n# (toc:2:B2)\n";
        TocNode[] shiftDupRoots = TocKt.buildTocTree(TocKt.scanToc(shiftDupText, "shiftdup.py"));
        TocEditPlan shiftDupPlan = TocKt.editTocShiftDown(shiftDupRoots, "2", 2);
        eq(shiftDupPlan.getRoots()[1].getOccurrences().length, 2, "TOC 下移后重复位置的全部标记仍保留");
        eq(TocKt.computeTocTextEdits(shiftDupText, shiftDupPlan.getChanges()).length, 2,
                "TOC 下移时重复位置两处标记都改写");
        eq(applyTocEdits(shiftDupText, TocKt.computeTocTextEdits(shiftDupText, shiftDupPlan.getChanges())),
                "# (toc:1:A)\n# (toc:4:B)\n# (toc:4:B2)\n", "TOC 下移重复标记改写结果");
        String inlineText = "x = 1  # (toc:1:A) (toc:2:B)\n# (toc:-:bad) (toc:3:C)\n";
        TocNode[] inlineRoots = TocKt.buildTocTree(TocKt.scanToc(inlineText, "inline.py"));
        TocEditPlan inlinePlan = TocKt.editTocMoveBefore(inlineRoots, arr("3"), "1");
        eq(applyTocEdits(inlineText, TocKt.computeTocTextEdits(inlineText, inlinePlan.getChanges())),
                "x = 1  # (toc:2:A) (toc:3:B)\n# (toc:-:bad) (toc:1:C)\n", "TOC 单行多标记同步改写");
        System.out.println("OK TOC 缩进/取消缩进/拖拽排序 + 自动改序号（环形/重复/占位/单行多标记）正确");

        // 10) Markdown 定义 (toc:2.3:节点名) + 跳转链接 [节点名](toc:2.3)：只有定义建树，链接只用于跳转与随序号改写
        String tocMd = "(toc:1:总览)\n"
                + "(toc:2.3:后置 校验 v2)\n"
                + "(toc:2:第二章)\n"
                + "<!-- toc[2.3][旧语法不再识别] -->\n"
                + "行内示例 `(toc:2.3:行内代码里的定义)` 与 `[代码里的](toc:2.3)` 不算\n"
                + "```md\n"
                + "(toc:2.3:围栏里的定义)\n"
                + "[围栏里的](toc:2.3)\n"
                + "```\n"
                + "![图片](toc:2.3)\n"
                + "[另一个](toc:2.3)\n"
                + "(toc:2.3:重复的定义)\n"
                + "<!-- (toc:2.3:注释里的定义) [注释里的](toc:2.3) -->\n"
                + "[总览](toc:1)\n"
                + "(toc:3:   ) (toc:-:非法序号)\n";
        TocMarker[] mdMarkers = TocKt.scanToc(tocMd, "docs/demo.md");
        eq(mdMarkers.length, 4, "markdown 定义标记数（跳转链接与旧语法不建节点）");
        eq(mdMarkers[0].getPath(), "1", "markdown 定义位置");
        eq(mdMarkers[0].getTitle(), "总览", "markdown 定义标题");
        eq(mdMarkers[0].getLine(), 1, "markdown 定义行号");
        eq(mdMarkers[1].getPath(), "2.3", "markdown 带空格标题位置");
        eq(mdMarkers[1].getTitle(), "后置 校验 v2", "markdown 带空格标题保留");
        eq(mdMarkers[1].getLine(), 2, "markdown 定义行号 2");
        eq(mdMarkers[2].getPath(), "2", "markdown 定义第二章位置");
        eq(mdMarkers[2].getTitle(), "第二章", "markdown 定义第二章标题");
        eq(mdMarkers[2].getLine(), 3, "markdown 定义第二章行号");
        eq(mdMarkers[3].getPath(), "2.3", "markdown 重复位置定义");
        eq(mdMarkers[3].getTitle(), "重复的定义", "markdown 重复位置定义标题");
        eq(mdMarkers[3].getLine(), 12, "markdown 重复位置定义行号");
        TocMarker[] mdNormMarkers = TocKt.scanToc("(toc:02.3:前导零)\n", "docs/demo.markdown");
        eq(mdNormMarkers.length, 1, "markdown 位置号规范化条数");
        eq(mdNormMarkers[0].getPath(), "2.3", "markdown 位置号规范化");
        TocNode[] mdRoots = TocKt.buildTocTree(mdMarkers);
        eq(mdRoots.length, 2, "markdown 顶层数");
        eq(mdRoots[1].getPath(), "2", "markdown 第二章");
        eq(mdRoots[1].getChildren().length, 1, "markdown 2.3 唯一子节点");
        TocNode md23 = mdRoots[1].getChildren()[0];
        eq(md23.getPath(), "2.3", "markdown 2.3 节点");
        eq(md23.getDuplicates(), 1, "markdown 2.3 重复计数");
        eq(md23.getOccurrences().length, 2, "markdown 2.3 全部同位置定义");
        eq(md23.getOccurrences()[0].getTitle(), "后置 校验 v2", "markdown 2.3 主定义标题");
        eq(md23.getOccurrences()[1].getTitle(), "重复的定义", "markdown 2.3 重复定义标题");
        TocEditPlan mdPlan = TocKt.editTocIndent(mdRoots, arr("2"));
        check(mdPlan.getChanged(), "markdown 定义节点缩进应变化");
        eq(mdPlan.getRoots().length, 1, "markdown 缩进后顶层 1 个");
        eq(mdPlan.getRoots()[0].getChildren()[0].getPath(), "1.1", "markdown 缩进后第二章变 1.1");
        eq(mdPlan.getRoots()[0].getChildren()[0].getTitle(), "第二章", "markdown 缩进后 1.1 标题");
        eq(mdPlan.getRoots()[0].getChildren()[0].getChildren()[0].getPath(), "1.1.3",
                "markdown 缩进后 2.3 保持原末段 3（前缀变 1.1）");
        TocTextEdit[] mdEdits = TocKt.computeTocTextEditsForFile(tocMd, "docs/demo.md", mdPlan.getChanges());
        eq(mdEdits.length, 4, "markdown 改写三处定义 + 一处跳转链接共 4 处（旧语法不改写）");
        eq(applyTocEdits(tocMd, mdEdits),
                "(toc:1:总览)\n"
                        + "(toc:1.1.3:后置 校验 v2)\n"
                        + "(toc:1.1:第二章)\n"
                        + "<!-- toc[2.3][旧语法不再识别] -->\n"
                        + "行内示例 `(toc:2.3:行内代码里的定义)` 与 `[代码里的](toc:2.3)` 不算\n"
                        + "```md\n"
                        + "(toc:2.3:围栏里的定义)\n"
                        + "[围栏里的](toc:2.3)\n"
                        + "```\n"
                        + "![图片](toc:2.3)\n"
                        + "[另一个](toc:1.1.3)\n"
                        + "(toc:1.1.3:重复的定义)\n"
                        + "<!-- (toc:2.3:注释里的定义) [注释里的](toc:2.3) -->\n"
                        + "[总览](toc:1)\n"
                        + "(toc:3:   ) (toc:-:非法序号)\n",
                "markdown 自动改序号结果（定义与跳转链接同步改写；旧语法/代码/图片/注释内保持不变）");
        // 只在跳转链接引用节点、自身没有定义的文件，改序号时也要同步改写链接目标
        String onlyRefMd = "见 [见后置校验](toc:2.3)\n";
        TocTextEdit[] onlyRefEdits = TocKt.computeTocTextEditsForFile(onlyRefMd, "docs/ref.md", mdPlan.getChanges());
        eq(onlyRefEdits.length, 1, "只含跳转链接的文件也改写 1 处");
        eq(applyTocEdits(onlyRefMd, onlyRefEdits), "见 [见后置校验](toc:1.1.3)\n",
                "只含跳转链接的文件自动改序号结果");
        System.out.println("OK Markdown 定义 (toc:2.3:节点名) 建树 + 跳转链接 [节点名](toc:2.3) 自动改序号正确");

        // 11) TOC 序号支持 0 和负数（定义/跳转/排序/规范化/占位/下移/文本改写全链路）
        String signedText = "(toc:-1:前导)\n"
                + "(toc:0:起始)\n"
                + "(toc:1:正文)\n"
                + "(toc:1.0:子起始)\n"
                + "(toc:1.-2:子前置)\n"
                + "(toc:1.2:子正文)\n"
                + "[前导](toc:-1)\n"
                + "[子前置](toc:1.-2)\n"
                + "(toc:00.-0:规范化)\n";
        TocMarker[] signedMarkers = TocKt.scanToc(signedText, "docs/signed.md");
        eq(signedMarkers.length, 7, "含 0 与负数的定义都识别（- 单独一段仍非法）");
        eq(signedMarkers[0].getPath(), "-1", "负数顶层位置保留");
        eq(signedMarkers[1].getPath(), "0", "零顶层位置保留");
        eq(signedMarkers[4].getPath(), "1.-2", "负数子位置保留");
        eq(signedMarkers[6].getPath(), "0.0", "0/负数前导零与 -0 规范化");
        TocNode[] signedRoots = TocKt.buildTocTree(signedMarkers);
        eq(signedRoots.length, 3, "含 0/负数的顶层节点数");
        eq(signedRoots[0].getPath(), "-1", "负数排在 0 前面");
        eq(signedRoots[1].getPath(), "0", "0 排在正数前面");
        eq(signedRoots[1].getChildren()[0].getPath(), "0.0", "0 的子节点 0.0 保留");
        eq(signedRoots[2].getPath(), "1", "正数 1 排第三");
        TocNode signed1 = signedRoots[2];
        eq(signed1.getChildren().length, 3, "1 下包含负数、0、正数子节点");
        eq(signed1.getChildren()[0].getPath(), "1.-2", "子节点 -2 排最前");
        eq(signed1.getChildren()[1].getPath(), "1.0", "子节点 0 排中间");
        eq(signed1.getChildren()[2].getPath(), "1.2", "子节点 2 排最后");
        TocTextEdit[] signedLinkEdits = TocKt.computeTocTextEditsForFile(signedText, "docs/signed.md",
                new TocPathChange[]{new TocPathChange("-1", "3"), new TocPathChange("1.-2", "1.0")});
        eq(signedLinkEdits.length, 4, "负数定义的链接与定义同步改写（共 4 处）");
        eq(applyTocEdits(signedText, signedLinkEdits),
                "(toc:3:前导)\n"
                        + "(toc:0:起始)\n"
                        + "(toc:1:正文)\n"
                        + "(toc:1.0:子起始)\n"
                        + "(toc:1.0:子前置)\n"
                        + "(toc:1.2:子正文)\n"
                        + "[前导](toc:3)\n"
                        + "[子前置](toc:1.0)\n"
                        + "(toc:00.-0:规范化)\n",
                "含 0/负数的定义与跳转链接同步改写结果（未变化的保留原样）");
        TocEditPlan signedShift = TocKt.editTocShiftDown(signedRoots, "0", 1);
        check(signedShift.getChanged(), "0 位置节点也支持下移空号");
        eq(signedShift.getRoots()[0].getPath(), "-1", "0 下移时负数前节点不变");
        eq(signedShift.getRoots()[1].getPath(), "1", "0 下移 1 位变 1");
        eq(signedShift.getRoots()[2].getPath(), "2", "正数 1 随下移变 2");
        eq(signedShift.getRoots()[2].getChildren()[0].getPath(), "2.-2", "正数节点下负数子序号同步改前缀");
        System.out.println("OK TOC 序号支持 0 与负数（解析/排序/规范化/链接改写/下移）正确");

        // 12) 结构编辑保留各层起始号与原有空号；冲突时优先用空位，无空位才顺移后续同级；重新编号从 1 开始
        String gapText = "(toc:0:A)\n"
                + "(toc:2:B)\n"
                + "(toc:2.0:B0)\n"
                + "(toc:2.5:B5)\n"
                + "(toc:5:C)\n";
        TocNode[] gapRoots = TocKt.buildTocTree(TocKt.scanToc(gapText, "docs/gap.md"));
        // 同层纯排序：沿用原编号集合 [0,2,5]，空号 1,3,4 保留
        TocEditPlan gapReorder = TocKt.editTocMoveBefore(gapRoots, arr("5"), "0");
        check(gapReorder.getChanged(), "TOC 空号树同层排序应变化");
        eq(gapReorder.getRoots()[0].getTitle(), "C", "空号树排序后 C 在前");
        eq(gapReorder.getRoots()[0].getPath(), "0", "空号树排序沿用首槽位 0");
        eq(gapReorder.getRoots()[1].getTitle(), "A", "空号树排序后 A 居中");
        eq(gapReorder.getRoots()[1].getPath(), "2", "空号树排序沿用槽位 2（空号 1 保留）");
        eq(gapReorder.getRoots()[2].getTitle(), "B", "空号树排序后 B 在后");
        eq(gapReorder.getRoots()[2].getPath(), "5", "空号树排序沿用槽位 5（空号 3/4 保留）");
        eq(gapReorder.getRoots()[2].getChildren()[0].getPath(), "5.0", "排序只改父级前缀，子末段 0 不变");
        eq(gapReorder.getRoots()[2].getChildren()[1].getPath(), "5.5", "排序只改父级前缀，子末段 5 不变");
        eq(applyTocEdits(gapText, TocKt.computeTocTextEditsForFile(gapText, "docs/gap.md", gapReorder.getChanges())),
                "(toc:2:A)\n(toc:5:B)\n(toc:5.0:B0)\n(toc:5.5:B5)\n(toc:0:C)\n",
                "空号树同层排序文本改写结果");
        // 取消缩进插入到同级中间：优先用空位 3，原 0/2/5 与空号 1/4 保留
        TocEditPlan gapOutdent = TocKt.editTocOutdent(gapRoots, arr("2.5"));
        check(gapOutdent.getChanged(), "TOC 空号树取消缩进应变化");
        eq(gapOutdent.getRoots().length, 4, "空号树取消缩进后顶层 4 个");
        eq(gapOutdent.getRoots()[2].getTitle(), "B5", "取消缩进的 B5 排在父节点后");
        eq(gapOutdent.getRoots()[2].getPath(), "3", "插入到 2 与 5 之间优先使用空位 3");
        eq(gapOutdent.getRoots()[3].getPath(), "5", "后面的 C 保持 5 不被压缩");
        eq(gapOutdent.getRoots()[1].getChildren().length, 1, "B 移出 B5 后只剩 B0");
        eq(gapOutdent.getRoots()[1].getChildren()[0].getPath(), "2.0", "留下的 B0 保持 2.0");
        // 前插：保持该层起始号 0，原成员整体顺移并保持彼此间距（0→1、3→4、5→6）
        String frontText = "(toc:0:A)\n"
                + "(toc:3:B)\n"
                + "(toc:5:C)\n"
                + "(toc:5.7:X)\n";
        TocNode[] frontRoots = TocKt.buildTocTree(TocKt.scanToc(frontText, "docs/front.md"));
        TocEditPlan frontPlan = TocKt.editTocMoveBefore(frontRoots, arr("5.7"), "0");
        check(frontPlan.getChanged(), "TOC 前插应变化");
        eq(frontPlan.getRoots()[0].getTitle(), "X", "前插节点在最前");
        eq(frontPlan.getRoots()[0].getPath(), "0", "前插后该层仍从起始号 0 开始");
        eq(frontPlan.getRoots()[1].getPath(), "1", "原首节点 0 顺移为 1");
        eq(frontPlan.getRoots()[2].getPath(), "4", "原 3 顺移为 4（间距 3 保留）");
        eq(frontPlan.getRoots()[3].getPath(), "6", "原 5 顺移为 6（间距 2 保留）");
        eq(applyTocEdits(frontText, TocKt.computeTocTextEditsForFile(frontText, "docs/front.md", frontPlan.getChanges())),
                "(toc:1:A)\n(toc:4:B)\n(toc:6:C)\n(toc:0:X)\n",
                "前插顺移文本改写结果");
        // 中间无空号：顺移后面同级节点腾位，保留原有间距
        String tightText = "(toc:0:A)\n"
                + "(toc:4:B)\n"
                + "(toc:4.9:X)\n"
                + "(toc:5:C)\n"
                + "(toc:7:D)\n";
        TocNode[] tightRoots = TocKt.buildTocTree(TocKt.scanToc(tightText, "docs/tight.md"));
        TocEditPlan tightPlan = TocKt.editTocMoveBefore(tightRoots, arr("4.9"), "5");
        eq(tightPlan.getRoots().length, 5, "无空位中间插入后顶层 5 个");
        eq(applyTocEdits(tightText, TocKt.computeTocTextEditsForFile(tightText, "docs/tight.md", tightPlan.getChanges())),
                "(toc:0:A)\n(toc:4:B)\n(toc:5:X)\n(toc:6:C)\n(toc:8:D)\n",
                "无空位中间插入顺移后续同级并保持间距 2");
        // 右键「重新编号」：全树从 1 开始逐层连续编号
        String renumberText = "(toc:-1:前导)\n"
                + "(toc:0:起始)\n"
                + "(toc:0.-2:子前置)\n"
                + "(toc:3.2:子缺父)\n"
                + "[前导](toc:-1)\n";
        TocNode[] renumberRoots = TocKt.buildTocTree(TocKt.scanToc(renumberText, "docs/renumber.md"));
        TocEditPlan renumberPlan = TocKt.renumberTocFromOne(renumberRoots);
        check(renumberPlan.getChanged(), "TOC 重新编号应变化");
        eq(renumberPlan.getRoots().length, 3, "重新编号后顶层 3 个（含占位父节点）");
        eq(renumberPlan.getRoots()[0].getPath(), "1", "重新编号顶层从 1 开始");
        eq(renumberPlan.getRoots()[0].getTitle(), "前导", "重新编号保留顺序与标题");
        eq(renumberPlan.getRoots()[1].getPath(), "2", "重新编号第二层根 2");
        eq(renumberPlan.getRoots()[1].getChildren()[0].getPath(), "2.1", "重新编号子层从 1 开始（负数 -2→1）");
        eq(renumberPlan.getRoots()[2].getPath(), "3", "重新编号占位根 3");
        eq(renumberPlan.getRoots()[2].getChildren()[0].getPath(), "3.1", "重新编号占位下子节点 2→1");
        TocTextEdit[] renumberEdits = TocKt.computeTocTextEditsForFile(
                renumberText, "docs/renumber.md", renumberPlan.getChanges());
        eq(renumberEdits.length, 5, "重新编号改写 4 处定义 + 1 处跳转链接");
        eq(applyTocEdits(renumberText, renumberEdits),
                "(toc:1:前导)\n(toc:2:起始)\n(toc:2.1:子前置)\n(toc:3.1:子缺父)\n[前导](toc:1)\n",
                "重新编号文本改写结果");
        TocEditPlan renumberAgain = TocKt.renumberTocFromOne(renumberPlan.getRoots());
        check(!renumberAgain.getChanged(), "已是 1 开始的连续编号时不再改写");
        check(renumberAgain.getMessage() != null && !renumberAgain.getMessage().isEmpty(),
                "已连续编号应给出提示");
        System.out.println("OK TOC 结构编辑保留起始号/空号 + 冲突顺移 + 从 1 重新编号正确");

        // 12.1) 右键「改序号…」：只改当前层末段，同步后代前缀与跳转链接；冲突拒绝；支持 0/负数/占位
        String setNumberText = "(toc:1:A)\n"
                + "(toc:1.1:A1)\n"
                + "(toc:2:B)\n"
                + "(toc:2.-1:B前)\n"
                + "(toc:5:C)\n"
                + "[B](toc:2)\n"
                + "[B前](toc:2.-1)\n"
                + "[A1](toc:1.1)\n";
        TocNode[] setNumberRoots = TocKt.buildTocTree(TocKt.scanToc(setNumberText, "docs/setnumber.md"));
        TocEditPlan setB = TocKt.editTocSetNumber(setNumberRoots, "2", 4);
        check(setB.getChanged(), "TOC 改序号应变化");
        eq(setB.getRoots().length, 3, "改序号后顶层仍 3 个");
        eq(setB.getRoots()[0].getPath(), "1", "改序号后 A 仍为 1");
        eq(setB.getRoots()[1].getPath(), "4", "改序号后 B 变为 4");
        eq(setB.getRoots()[1].getTitle(), "B", "改序号后 B 顺序位置随数字移动");
        eq(setB.getRoots()[1].getChildren()[0].getPath(), "4.-1", "改序号后子节点前缀同步 4.-1");
        eq(setB.getRoots()[2].getPath(), "5", "改序号后 C 保持 5 空号保留");
        eq(applyTocEdits(setNumberText, TocKt.computeTocTextEditsForFile(setNumberText, "docs/setnumber.md", setB.getChanges())),
                "(toc:1:A)\n(toc:1.1:A1)\n(toc:4:B)\n(toc:4.-1:B前)\n(toc:5:C)\n[B](toc:4)\n[B前](toc:4.-1)\n[A1](toc:1.1)\n",
                "改序号文本改写结果（定义/子节点/链接同步，未变节点不动）");
        TocEditPlan setA1 = TocKt.editTocSetNumber(setNumberRoots, "1.1", -3);
        check(setA1.getChanged(), "TOC 子节点改负数序号应变化");
        eq(setA1.getRoots()[0].getChildren()[0].getPath(), "1.-3", "子节点改序号为 1.-3");
        eq(applyTocEdits(setNumberText, TocKt.computeTocTextEditsForFile(setNumberText, "docs/setnumber.md", setA1.getChanges())),
                "(toc:1:A)\n(toc:1.-3:A1)\n(toc:2:B)\n(toc:2.-1:B前)\n(toc:5:C)\n[B](toc:2)\n[B前](toc:2.-1)\n[A1](toc:1.-3)\n",
                "子节点改负数序号文本改写结果");
        TocEditPlan setC = TocKt.editTocSetNumber(setNumberRoots, "5", 0);
        eq(setC.getRoots()[0].getPath(), "0", "改序号为 0 后排到最前");
        eq(setC.getRoots()[0].getTitle(), "C", "改序号为 0 的节点是 C");
        eq(setC.getRoots()[2].getPath(), "2", "其余同级保持原序号");
        TocEditPlan setConflict = TocKt.editTocSetNumber(setNumberRoots, "2", 1);
        check(!setConflict.getChanged(), "改序号与同级冲突应拒绝");
        check(setConflict.getMessage().contains("占用"), "冲突提示应说明序号被占用");
        eq(setConflict.getChanges().length, 0, "冲突拒绝时不应产生改写");
        TocEditPlan setSame = TocKt.editTocSetNumber(setNumberRoots, "2", 2);
        check(!setSame.getChanged(), "改成原序号不产生变化");
        check(setSame.getMessage().contains("没有变化"), "改成原序号应给出提示");
        TocEditPlan setMissing = TocKt.editTocSetNumber(setNumberRoots, "9", 1);
        check(!setMissing.getChanged(), "目标不存在时不产生变化");
        String phSetText = "(toc:3.2:子缺父)\n";
        TocNode[] phSetRoots = TocKt.buildTocTree(TocKt.scanToc(phSetText, "docs/phset.md"));
        TocEditPlan phSet = TocKt.editTocSetNumber(phSetRoots, "3", 7);
        check(phSet.getChanged(), "占位节点也可改序号");
        eq(phSet.getRoots()[0].getPath(), "7", "占位节点改序号后为 7");
        eq(phSet.getRoots()[0].getChildren()[0].getPath(), "7.2", "占位节点子定义前缀同步 7.2");
        eq(applyTocEdits(phSetText, TocKt.computeTocTextEditsForFile(phSetText, "docs/phset.md", phSet.getChanges())),
                "(toc:7.2:子缺父)\n", "占位节点改序号只改写子定义");
        System.out.println("OK TOC 节点右键改序号（只改末段、同步后代/链接、支持 0/负数/占位、冲突拒绝）正确");

        // 13) 定位：当前光标/可视行所属节点（含同位置重复定义、首个定义之前回退）
        String locA = "# 头部正文\n(toc:1:第一章)\n正文\n(toc:1.1:小节)\n正文\n(toc:2:第二章)\n";
        String locB = "(toc:1.1:重复小节)\n";
        List<TocMarker> locMarkers = new ArrayList<>();
        locMarkers.addAll(Arrays.asList(TocKt.scanToc(locA, "docs/a.md")));
        locMarkers.addAll(Arrays.asList(TocKt.scanToc(locB, "docs/b.md")));
        TocNode[] locRoots = TocKt.buildTocTree(locMarkers.toArray(new TocMarker[0]));
        TocLocateResult locBefore = TocKt.locateTocNode(locRoots, "docs/a.md", 1);
        check(locBefore != null, "定位：第一个定义之前应回退到该文件第一个节点");
        eq(locBefore.getPath(), "1", "定位：首个定义之前回退到 1");
        eq(locBefore.getLine(), 2, "定位：首个定义之前回退到定义所在行 2");
        eq(locBefore.getOccurrenceIndex(), 0, "定位：主定义 occurrenceIndex=0");
        TocLocateResult locAfterRoot = TocKt.locateTocNode(locRoots, "docs/a.md", 3);
        eq(locAfterRoot.getPath(), "1", "定位：第 3 行归属上一节点 1（第一章）");
        TocLocateResult locExact = TocKt.locateTocNode(locRoots, "docs/a.md", 4);
        eq(locExact.getPath(), "1.1", "定位：第 4 行命中定义行 1.1");
        TocLocateResult locSection = TocKt.locateTocNode(locRoots, "docs/a.md", 5);
        eq(locSection.getPath(), "1.1", "定位：第 5 行仍归属 1.1 小节");
        eq(locSection.getLine(), 4, "定位：归属节点定义行 4");
        TocLocateResult locSecond = TocKt.locateTocNode(locRoots, "docs/a.md", 6);
        eq(locSecond.getPath(), "2", "定位：第 6 行命中第二章");
        TocLocateResult locTail = TocKt.locateTocNode(locRoots, "docs/a.md", 100);
        eq(locTail.getPath(), "2", "定位：末尾行归属最后一个节点 2");
        TocLocateResult locDup = TocKt.locateTocNode(locRoots, "docs/b.md", 1);
        check(locDup != null, "定位：重复定义文件应命中所属路径");
        eq(locDup.getPath(), "1.1", "定位：重复定义归属同一路径 1.1");
        eq(locDup.getOccurrenceIndex(), 1, "定位：命中的是同位置重复项索引 1");
        eq(locDup.getFile(), "docs/b.md", "定位：保留重复定义所在文件");
        eq(locDup.getLine(), 1, "定位：保留重复定义所在行");
        check(TocKt.locateTocNode(locRoots, "docs/none.md", 10) == null, "定位：无 TOC 文件返回空");
        System.out.println("OK TOC 定位当前行所属节点（含同位置重复项与首定义前回退）正确");

        try {
            local.autoclaw.mypycharm.toc.TocCompletionSelfTest.run();
        } catch (Throwable t) {
            fail("TOC 补全冒号触发测试失败: " + t.getMessage());
        }

        check(!local.autoclaw.mypycharm.completion.CompletionAutoPopupRules.isAutoPopupTriggerChar(':'),
                "普通冒号不应触发补全自动弹出");
        check(!local.autoclaw.mypycharm.completion.CompletionAutoPopupRules.isAutoPopupTriggerChar('['),
                "普通 `[` 不应触发补全自动弹出（`[[` 由上下文处理器触发）");
        check(local.autoclaw.mypycharm.completion.CompletionAutoPopupRules.isAutoPopupTriggerChar('.'), "`.` 应保留自动弹出触发");
        check(local.autoclaw.mypycharm.completion.CompletionAutoPopupRules.isAutoPopupTriggerChar('/'), "`/` 应保留自动弹出触发");
        check(local.autoclaw.mypycharm.completion.CompletionAutoPopupRules.isAutoPopupTriggerChar('\\'), "`\\` 应保留自动弹出触发");

        try {
            presetFilesSelfTest();
        } catch (Throwable t) {
            fail("PyCharm 全局预设应用测试失败: " + t);
        }

        if (failures > 0) {
            System.out.println(failures + " 项断言失败");
            System.exit(1);
        }
        System.out.println("全部冒烟测试通过");
    }

    private static void presetFilesSelfTest() throws Exception {
        Path repoRoot = Path.of("").toAbsolutePath();
        Path presetDir = repoRoot.resolve("presets").resolve("pycharm");
        check(Files.isDirectory(presetDir), "仓库 presets/pycharm 目录应存在（selfTest 工作目录为仓库根）: " + presetDir);
        java.util.function.Function<String, byte[]> loader = rel -> {
            try {
                Path p = presetDir.resolve(rel.replace('/', java.io.File.separatorChar));
                return Files.isRegularFile(p) ? Files.readAllBytes(p) : null;
            } catch (Exception e) {
                return null;
            }
        };

        Path tmp = Files.createTempDirectory("mypycharm-preset-test-");
        try {
            Path cfg = tmp.resolve("cfg");
            Path code = tmp.resolve("code");
            Path idea = code.resolve("proj1").resolve(".idea");
            Files.createDirectories(idea);
            Files.writeString(idea.resolve("p1.iml"),
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<module type=\"PYTHON_MODULE\" version=\"4\">\n  <component name=\"NewModuleRootManager\" />\n  <component name=\"PyDocumentationSettings\" />\n</module>\n");
            Files.writeString(idea.resolve("p2.iml"),
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\r\n<module type=\"PYTHON_MODULE\" version=\"4\">\r\n  <component name=\"NewModuleRootManager\" />\r\n</module>\r\n");
            Files.writeString(idea.resolve("p3.iml"),
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<module type=\"PYTHON_MODULE\" version=\"4\">\n  <component name=\"PyDocumentationSettings\">\n    <option name=\"format\" value=\"REST\" />\n  </component>\n</module>\n");
            Files.writeString(idea.resolve("p4.iml"),
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<module type=\"JAVA_MODULE\" version=\"4\">\n</module>\n");
            StringBuilder mods = new StringBuilder(
                    "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<project version=\"4\">\n  <component name=\"ProjectModuleManager\">\n    <modules>\n");
            for (String n : new String[]{"p1", "p2", "p3", "p4"}) {
                mods.append("      <module fileurl=\"file://$PROJECT_DIR$/.idea/").append(n)
                        .append(".iml\" filepath=\"$PROJECT_DIR$/.idea/").append(n).append(".iml\" />\n");
            }
            mods.append("    </modules>\n  </component>\n</project>\n");
            Files.writeString(idea.resolve("modules.xml"), mods.toString());

            List<Path> roots = List.of(code);
            MyPresetFiles.Result r1 = MyPresetFiles.apply(loader, cfg, roots, false, "20261230-000001");
            eq(r1.globalChanged.size(), 4, "首次应用：应写入 4 个全局预设文件");
            eq(r1.imlTotal, 3, "首次应用：应扫描到 3 个 Python 模块 .iml（排除 JAVA_MODULE）");
            eq(r1.imlChanged.size(), 3, "首次应用：3 个 Python 模块 .iml 应写入 docstring 格式");
            eq(r1.docstringFormat, "NUMPY", "docstring 格式取自预设（NUMPY）");
            check(r1.warnings.isEmpty(), "首次应用不应有警告: " + r1.warnings);
            String p1 = Files.readString(idea.resolve("p1.iml"));
            check(p1.contains("<component name=\"PyDocumentationSettings\">")
                    && p1.contains("<option name=\"format\" value=\"NUMPY\" />"), "空组件应展开为 NUMPY");
            check(!p1.contains("\r\n"), "p1 原为 LF，应保持 LF");
            String p2 = Files.readString(idea.resolve("p2.iml"));
            check(p2.contains("value=\"NUMPY\""), "无组件 .iml 应在 </module> 前插入 NUMPY");
            check(p2.contains("\r\n") && !p2.replace("\r\n", "").contains("\n"), "p2 原为 CRLF，应保持 CRLF");
            String p3 = Files.readString(idea.resolve("p3.iml"));
            check(p3.contains("value=\"NUMPY\"") && !p3.contains("REST"), "已有 format 应改为 NUMPY");
            eq(Files.readString(idea.resolve("p4.iml")).contains("PyDocumentationSettings"), false, "非 Python 模块 .iml 不应改动");

            MyPresetFiles.Result r2 = MyPresetFiles.apply(loader, cfg, roots, false, "20261230-000002");
            eq(r2.globalChanged.size(), 0, "再次应用：全局文件应为 0 改动");
            eq(r2.globalSame.size(), 4, "再次应用：4 个全局文件已一致");
            eq(r2.imlChanged.size(), 0, "再次应用：.iml 应为 0 改动（幂等）");

            Path style = cfg.resolve("codestyles").resolve("Default.xml");
            Files.writeString(style, "<code_scheme/>");
            MyPresetFiles.Result r3 = MyPresetFiles.apply(loader, cfg, roots, true, "20261230-000003");
            eq(r3.globalChanged.size(), 1, "globalOnly：应只更新被改坏的 1 个全局文件");
            eq(r3.imlTotal, 0, "globalOnly：不应扫描项目 .iml");
            check(Files.isRegularFile(cfg.resolve("codestyles").resolve("Default.xml.bak-20261230-000003")),
                    "覆盖前应备份为 .bak-时间戳");
            check(Files.readString(style).contains("RIGHT_MARGIN"), "覆盖后应恢复预设内容");
            System.out.println("OK PyCharm 全局预设应用（写全局文件/备份/.iml docstring/幂等）正确");
        } finally {
            try (java.util.stream.Stream<Path> s = Files.walk(tmp)) {
                s.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                        // 清临时目录失败忽略
                    }
                });
            }
        }
    }

    private static String[] arr(String... values) {
        return values;
    }

    private static void completionCtxCheck(String docText, int offset, String expectQuery, boolean expectRelative) {
        int lineStart = docText.lastIndexOf('\n', Math.max(0, offset - 1)) + 1;
        String before = docText.substring(lineStart, offset);
        String query;
        boolean relative;
        WikiMatch w = CompletionKt.findWikiPrefix(before);
        if (w != null) {
            query = w.getQuery();
            relative = CompletionKt.relDirPart(query) != null;
        } else {
            RelPathMatch r = CompletionKt.matchRelPath(before);
            if (r == null) {
                fail("补全上下文未命中: " + before);
                return;
            }
            query = r.getTyped();
            relative = true;
        }
        eq(query, expectQuery, "query（" + before + "）");
        eq(String.valueOf(relative), String.valueOf(expectRelative), "relative（" + before + "）");
    }

    private static Map<String, String> tocChangeMap(TocPathChange[] changes) {
        Map<String, String> map = new HashMap<>();
        for (TocPathChange c : changes) {
            map.put(c.getOldPath(), c.getNewPath());
        }
        return map;
    }

    private static String applyTocEdits(String text, TocTextEdit[] edits) {
        String[] lines = text.split("\n", -1);
        List<List<TocTextEdit>> byLine = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            byLine.add(new ArrayList<>());
        }
        for (TocTextEdit e : edits) {
            int idx = e.getLine() - 1;
            if (idx >= 0 && idx < byLine.size()) {
                byLine.get(idx).add(e);
            }
        }
        for (int i = 0; i < lines.length; i++) {
            List<TocTextEdit> lineEdits = byLine.get(i);
            if (lineEdits.isEmpty()) {
                continue;
            }
            lineEdits.sort(Comparator.comparingInt(TocTextEdit::getStartColumn).reversed());
            StringBuilder sb = new StringBuilder(lines[i]);
            for (TocTextEdit e : lineEdits) {
                sb.replace(e.getStartColumn(), e.getEndColumn(), e.getNewText());
            }
            lines[i] = sb.toString();
        }
        return String.join("\n", lines);
    }

    private static void eq(Object actual, Object expect, String what) {
        boolean ok = actual == null ? expect == null : String.valueOf(actual).equals(String.valueOf(expect));
        check(ok, what + " 期望 [" + expect + "] 实际 [" + actual + "]");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("FAIL " + what);
        }
    }

    private static void fail(String msg) {
        failures++;
        System.out.println("FAIL " + msg);
    }

    private PureSelfTest() {
    }
}
