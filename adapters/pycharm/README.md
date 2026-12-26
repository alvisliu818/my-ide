# My PyCharm

`my-ide` 单仓的 PyCharm 适配层：平台无关主代码在 [core](../../core)
（Kotlin Multiplatform，JVM 与 Kotlin/JS 双产物），与 VS Code 扩展共用同一份实现。
本目录只保留 IntelliJ 平台接线（VCS / UI / 设置持久化）与同名文件动作。功能：

1. **`[[` 混排补全** — Markdown（`.md/.markdown/.mdx`）和 Python（`.py/.pyw/.pyi`，含注释/docstring）里输入 `[[` 弹出同一混合列表：工作区文件夹、文件、Python 函数/类/变量、for/while 循环（显示所在行与语句预览，插入 `路径:行号`）和行号；输入 `[[src/` 这类路径前缀列出该路径下文件/文件夹及匹配符号；输入 `[[路径:` 后混排列出该文件内函数、类、变量、循环与行号，路径为目录（如 `[[./:`、`[[src/:`）时递归列出该目录下所有 Python 文件的成员与行号并带相对路径；`[[./`、`[[../`、`[[.`、`[[..` 或行首 `./`、`../a/b/` 按当前文件目录提示相对路径；路径里的 `.` 筛文件（`[[./.`），多余的 `/` 筛文件夹（`[[.//`），同样适用于工作区路径（`[[src/.`、`[[src//`）；目录项带 `/` 尾巴、选中后自动重新弹出下一级补全；回车插入时把光标后的半截词一并替换（扫描排除 `node_modules/.git/__pycache__/.venv/venv/dist/out/tmp/.vs/.idea`，目录上限 800、文件 2000、符号 2500）。
   **`[[路径]]` 跳转** — Markdown、代码注释与 Python docstring/字符串里的 `[[ai-service/atguigu/infrastructure/db.py]]`（也支持 `[[路径:函数名]]` / `[[路径:行号]]`，目录链接定位目录）可 Ctrl+Click 跳转；点击路径任意部分均可，支持完整相对路径、当前文件目录相对路径、项目根/内容根路径与部分路径（`infrastructure/db.py`、`db.py` 后缀匹配或 `ai-service/atguigu/infrast` 前缀匹配）；代码注释/docstring 里的 `[[路径]]` 常驻灰色下划线、Ctrl 悬停只高亮链接本身。
2. **分离 git 仓库绑定** — 自动发现各根目录下 `*-gl.sh` 包装脚本中的 `--git-dir` / `--work-tree`（注释行忽略，纯转发脚本自然跳过），把 `.git` 外迁的仓库接进 PyCharm 版本控制体系：提交面板直接可用（变更列表、差异视图、提交），外加刷新/重新加载绑定/切换分支/推送/拉取/同步/发布分支/管理远程/暂存与放弃（选中或全部）。目录内已有自己的 `.git`（自管仓库）时让给内置 Git 集成。
3. **提交图表工具窗** — 跟随当前编辑器文件所属仓库，`git log --graph -n 300` 渲染（ASCII 图 + 主题 + `短哈希 · 相对时间 · 作者`）；双击提交弹出变更文件列表，选文件查看差异（父提交 ↔ 该提交）。
4. **新建同名 MD 文件** — 项目视图/编辑器右键，在同目录创建 `<base>.md`（已存在则直接打开）并跳转。
5. **新建同名其他文件** — 项目视图/编辑器右键，弹框预填 `<base>.`（**光标已停在点号后**，整名可自由修改），手动补全扩展名即创建；同名已存在时自动取最小未占用序号（`foo.md` → `foo_0.md` → `foo_1.md`…），同目录创建空文件并打开。
6. **生成同名文件** — 项目视图/编辑器右键，在同目录生成 `<base>_<序号>.<ext>`（取最小未占用序号：`test.py` → `test_0.py` → `test_1.py`…）并打开；设置里可选「复制原文件内容」，默认创建空文件。
7. **生成同名数据文件** — 项目视图/编辑器右键，在同目录生成 `<base>_data.<ext>`（`test.py` → `test_data.py`）；已存在则取最小未占用序号（`test_data_0.py` → `test_data_1.py`…），同目录创建空文件并打开（不复制原内容）。
8. **按配置生成同名文件（配置即 action）** — 设置页里增删改规则，每条规则自动变成右键子菜单里的一个动作；改完点 Apply/OK 立即生效，**不用改 `plugin.xml`、不用重新打包、不用重启 IDE**。详见下方「配置」段。
9. **大纲跳转树工具窗** — 右侧「TOC」工具窗（`MyPycharmToc`）：扫描项目内容根下文本文件里的定义 `(toc:1.2:节点名)`（`1.2` = 树中位置，第一层第 1 个、第二层第 2 个；每段可为整数，支持 0 和负数；节点名可含空格；Markdown 里围栏代码块、行内代码、HTML 注释不识别，HTML/XML/SVG 只识别 `<!-- -->` 注释里的定义）；Markdown 跳转链接 `[节点名](toc:1.2)` 只用于跳转、不建节点（图片语法不算），跨文件汇总成一棵树，同层按数字大小排序（`1.9` 在 `1.10` 前）；节点行显示为 `1.2 节点名`（不显示图标），右侧显示 `相对项目基目录路径:行号`；单击节点打开定义所在文件并定位到对应行且保持树焦点与选中（双击或回车把焦点移到编辑器）。缺父节点自动补占位节点（不可点击），同一位置号重复出现以红色「位置重复 ×N」提示（点击主节点跳到第一处），并自动展开把其余几处定义以灰色「同位置」子项全部列出，每条均可单独点击跳转（不参与缩进/拖拽）；`<pre>` 代码片段中的同名文本不计入也不改写；Markdown 里 Ctrl+Click `[节点名](toc:1.2)` 的链接文字或目标可直接跳到写入定义 `(toc:1.2:节点名)` 的文件对应行，代码注释里写 `[节点名](toc:1.2)` 也可 Ctrl+Click 直接跳到定义所在文件对应行，且插件抑制 Markdown 检查对该链接的 `Cannot resolve file 'toc:1.2'` 提示；扫描排除 `node_modules/.git/build/dist/out/.venv` 等目录与二进制/超过 2MB 的文件；编辑（含未保存）/保存/增删文件以及工具窗重新显示时自动防抖重扫，树右键菜单可手动刷新；标题栏「定位」按钮：编辑器有焦点时按当前光标行定位所属 TOC 节点（同文件内行号不超过当前行的最后一个定义，包含同位置重复项；在当前文件首个定义之前时取第一个定义），未在编辑器内编辑时按激活文件可视区域顶部定位对应节点，自动展开并选中滚动到该节点。支持多选（Ctrl/Shift 点击），按 `Tab` / `Shift+Tab`（或右键「缩进 / 取消缩进」）调整层级，也可拖拽节点排序（行间插入为同级前后排序，拖到节点上成为其子节点）；每次调整保留各层原起始号与空号（同层纯排序沿用原槽位，节点移出保留其余编号且原位置留空，节点移入优先沿用旧末段号，其次用空位，无空位才顺移后面同级节点并保持彼此间距，原本无子节点的层默认从 1 开始），并自动改写所有受影响文件里的 Markdown 定义 `(toc:旧序号:节点名)` 与跳转链接目标 `](toc:旧序号)`（保留其余内容与节点名，可 Ctrl+Z 撤销）；右键「下移并空出序号…」可输入 N，把节点及后续同级节点（含双方全部后代）序号统一加 N、中间空出 N 个空号并保留已有空号，同步改写对应定义；右键「改序号…」可只修改选中节点的同级序号（支持 0 和负数，只改末段，同层其它节点与空号保持不动，后代前缀与定义/跳转链接同步改写，序号已被同级节点占用时提示并拒绝）；右键「重新编号（从 1 开始）」把整棵树按当前顺序逐层连续重编号（不保留空号/负数）；在 Markdown、代码注释和 Python docstring/字符串里，只有在 `(toc:`、`[toc:`、`[任意文字](toc:` 的冒号处才自动弹出补全候选（分别补成 `(toc:1.2:节点名)`、`[节点名](toc:1.2)`、只补目标路径并保留已有文字；`](` 与 `toc:` 间不允许空格，`![...](toc:` 图片语法不触发）；冒号后继续输入序号只在已打开列表里实时过滤，不再重复拉起；手动 `Ctrl+Space` 在三种上下文内仍可用；同一位置号在项目内出现多处时，编辑器会在每处 `(toc:...)` 定义上给出重复定义警告并列出全部所在文件与行号。
10. **Markdown 布局** — 打开 `.md/.markdown` 文件时按设置自动应用布局：`仅编辑器`（默认，切到 PyCharm 自带 Markdown 编辑器的 Editor 布局）、`预览在上、编辑在下`（纵向分栏并把预览区放上方、源编辑区放下方，保留内置同步滚动与布局切换按钮）或 `不处理`（保持 PyCharm 原生行为）；也可在编辑器/项目视图右键执行「Markdown：预览在上、编辑在下」手动应用。设置项为 `打开 Markdown 文件时自动应用布局`。
11. **不同项目文件分栏 + 同项目文件同分栏** — 受设置 `不同项目文件在不同分栏打开`（默认开）控制：同一个 IntelliJ 模块（如 `ai-service` / `ai-service-my`）的文件自动在同一个编辑器分栏打开：打开文件后若当前分栏没有同模块的其他文件、而其他分栏已有该模块文件，则自动把刚打开的文件移到那个分栏并保留编辑器状态与焦点；当前分栏已有同模块文件时保持不动；所有分栏都没有该模块、且当前分栏混有其它模块文件时，在当前分栏右侧新拆一栏打开；关闭设置后不再自动调整分栏。**git diff 标签页也适用**：git 变更预览等合成差异虚拟文件（如 `EditorTabDiffPreview$TabPreviewDiffVirtualFile`）会从底层 `Change` / `DiffRequestProducer` / 内容路径反查真实文件所属模块（含已删除文件按模型内容根路径匹配），再按同一规则移动分栏。

## 安装

**方式一（推荐，一次配置以后在线更新）**：仓库已内置 `updatePlugins.xml` 自定义插件仓库——
1. Settings → Plugins → ⚙ → **Manage Plugin Repositories...** → 添加：
   `https://cdn.jsdelivr.net/gh/alvisliu818/pycharm-my-pycharm@main/updatePlugins.xml`
   （jsDelivr CDN，国内可直连无需代理；若连不上再试 raw 备选：`https://raw.githubusercontent.com/alvisliu818/pycharm-my-pycharm/main/updatePlugins.xml`，需要 IDE 配代理）
2. Plugins → Marketplace 页搜 **My PyCharm** → Install → 重启；以后新版本直接在 Updates 里出现。
3. 若之前用磁盘方式装过：先卸载旧的再从 Marketplace 装（只这一次）。

> 提示：若添加仓库时报连接错误，多半是 IDE 没走代理。备选方案：Settings → Appearance & Behavior → System Settings → HTTP Proxy → Manual → Host `127.0.0.1` Port `7897` → Check connection 验证 `https://raw.githubusercontent.com/` 通过后再用 raw 地址。

**方式二（磁盘安装）**：Settings → Plugins → ⚙ → **Install Plugin from Disk...** → 选 `my-pycharm-1.0.0.zip`，重启；若已装同版本再装会弹「Cannot update plugin」，卸载重启后重装即可。

目标平台：PyCharm 2026.3（build 263+）。2026.3 起平台类是 Java 25 字节码，插件随平台要求编译为 release 25。

## 配置

设置 → Tools → **My PyCharm**：

- `自动发现`（对应 myVscode.autoDiscover，默认开）：解析项目基目录与各内容根下 `*-gl.sh`；
- `不同项目文件在不同分栏打开`（默认开）：同一模块文件自动归到同一分栏，不同模块文件自动在不同分栏打开（当前分栏混有其它模块文件时自动向右新拆一栏）；关闭后不自动调整分栏，恢复 PyCharm 默认打开行为；
- `新建同名 MD 文件后在下方分栏打开`（默认开）：右键新建同名 MD 后，若当前有编辑器则在编辑器下方分栏打开新 MD（无编辑器时回退普通打开）；关闭则保持普通打开；
- `打开 Markdown 文件时自动应用布局`（三态，默认 `仅编辑器`）：可选 `仅编辑器`、`预览在上、编辑在下`、`不处理（保持 PyCharm 默认）`；选「预览在上、编辑在下」打开时把自带分栏编辑器调整为预览在上、编辑在下；选「不处理」保持 PyCharm 原生打开行为；右键「Markdown：预览在上、编辑在下」仍可随时手动应用；旧版布尔设置 `markdownPreviewTopOnOpen` 会自动迁移为对应选项；
- `生成同名文件时复制原文件内容`（默认关）：开启后右键生成同名文件会带上原文件内容，关闭则创建空文件；
- 绑定表格（对应 myVscode.bindings）：工作树 / git 目录 / 名称 / 强制接管（force：跳过自管检测强制接管）。
- **自定义同名文件规则表格**（配置即 action）：

  | 列 | 说明 |
  | --- | --- |
  | 菜单文本 | 必填，右键「按配置生成同名文件」子菜单里显示的名字 |
  | 文件名后缀 | 必填，插在 `<base>` 与扩展名之间，如 `_data`（`test.py` → `test_data.py`）、`.spec`（→ `test.spec.py`）；不能含 `\ / : * ? " < > \|` 与空白 |
  | 初始内容模板 | 选填；`\n` 转换行，支持 `{{source}}`（源文件名）、`{{base}}`（源文件名去扩展名）、`{{target}}`（实际生成的文件名） |
  | 复制源内容 | 勾选则忽略模板、直接复制源文件内容 |

  点「添加规则」会预填一条可用示例（`生成同名数据文件` / `_data`）。菜单文本或后缀为空、后缀含非法字符的行会被忽略。目标文件已存在时与其他同名动作一致，取最小未占用序号（`test_data.py` → `test_data_0.py` → `test_data_1.py`…），大小写不敏感、上限 10000。

  实现上只静态注册了一个 `DefaultActionGroup`，`getChildren()` 每次菜单弹出都重新读取项目设置生成子动作，所以规则改动即时生效；规则为空时子菜单显示一条可点击的提示，直接跳到本设置页。规则是**项目级**配置，随 `MyPycharmSettings.xml` 持久化，换项目各自独立。

设置持久化在项目级 `MyPycharmSettings.xml`。动作入口：VCS 菜单 → My Pycharm 分组；暂存/取消暂存/放弃更改在提交面板右键菜单；同名文件系列、「按配置生成同名文件」与「Markdown：预览在上、编辑在下」在项目视图/编辑器右键。

## 构建

### Gradle（首选，已打通）

在单仓根目录执行（Gradle 用户目录固定为 `E:\HOME\Runtime\gradle-myide`）：

```powershell
$env:GRADLE_USER_HOME = 'E:\HOME\Runtime\gradle-myide'
.\gradlew.bat :adapters:pycharm:compileJava   # 或 :adapters:pycharm:selfTest / :adapters:pycharm:buildPlugin
```

- 工具链：Java 25 = 本机 `JAVA_HOME`（mise 25.0.3）；平台 jar 是 class 69，`--release 25` 必写；
- `repositories { intellijPlatform { defaultRepositories() } }` **必写**——其中 `localPlatformArtifacts()` 注册的本地 Ivy 仓库负责解析 `localIde:<产品>:<版本>`；漏写时解析回落到全局 init.gradle 的远程镜像并 404（首次失败的原因）；
- 2.20.1 对 2026.3 新布局的缺口：`local()` 的平台 classpath 剔除了 lib 下四个 `intellij.platform.vcs.*.jar`，而 bundledPlugin 描述符只涵盖插件自己的 lib/modules —— 已用 `compileOnly(files(...))` 显式补回（不入产物）；
- `local()` 指向 `D:/programs/PyCharm2026.3`（无空格 junction，带空格路径会让 localIvy 解析异常）；
- 产物：`adapters/pycharm/build/distributions/my-pycharm-1.0.0.zip`（含 searchable options 与 `kotlin-stdlib`）。
- **Kotlin stdlib**：PyCharm 2026.3 的 `lib/` 不含 kotlin-stdlib，`gradle.properties` 里
  `org.jetbrains.intellij.platform.useDefaultSandboxExclusions=false` 关闭默认排除，
  让 core 所需的 stdlib 随插件打包；
- **plugin.xml 的 `icon="AllIcons.X.Y"` 是运行期反射解析**（编译、打包都不校验）：字段写错时 IDE 启动不报错，直到右键菜单弹出才抛 `PluginException: Icon cannot be found`。改图标必须核对本机 `lib/intellij.platform.icons.jar` 里的资源与 `AllIcons$X` 的字段（0.2.5 误用不存在的 `AllIcons.FileTypes.Any`，0.2.6 改为 `AllIcons.Actions.AddFile`）。

### 脚本（免 Gradle 备选）

单仓化后统一走 Gradle；旧的 `tools/` 脚本已移除。

## 验证状态

- **实机验证通过**（沙箱 PyCharm 2026.3 + 隔离 config/plugins，idea.log 断言；脚本构建与 Gradle 构建两种产物各验一轮）：插件加载、`*-gl.sh` 绑定发现、自管过滤、目录映射（`VCS Root: [my-pycharm]`）、ChangeProvider 被平台调度并跑通 `git status --porcelain -z -b` 解析；无插件异常栈、无扩展点注册错误。
- **纯逻辑测试移至 core 单一实现**：`adapters/pycharm/src/main/java/.../PureSelfTest.java`（`:adapters:pycharm:selfTest`）
  与 VS Code 的 `adapters/vscode/test/smoke.mjs`（`npm test`）跑同一套语义断言；
  真实包装脚本解析、Code 根全部 gl 脚本发现、合成 status 解析、真实分离仓只读探测、
  同名文件系列命名/序号/模板、补全上下文、提交图解析、TOC 标记解析与大纲树组装（数字排序/缺父节点占位/位置重复）。
- **不同项目文件分栏设置已用独立测试项目实测通过**（隔离 config/plugins 的 PyCharm 2026.3 实例跑在专用虚拟桌面，测试项目含 `mod-a` / `mod-b` 两个模块：默认开启时先开 `a1.py` 后开 `b1.py` 自动在右侧新拆一栏打开 `b1.py`，在右栏开 `a2.py` 自动移到左栏成 `[a1.py,a2.py]`，在左栏开 `b2.py` 自动移到右栏成 `[b1.py,b2.py]`；关闭 `differentProjectSplit` 后在右栏打开 `mod-a/a3.py` 不再自动调整、留在右栏，断言 `RESULT=PASS`）。
- **git diff 标签页同项目分栏已用独立测试项目实测通过**（同样隔离实例 + 隐藏虚拟桌面，驱动打开真实 `EditorTabDiffPreview$TabPreviewDiffVirtualFile`：左栏 `mod-a` 的 `a1.py`、右栏 `mod-b` 的 `b1.py` 时，左栏打开 `mod-b/b1.py` 差异标签页自动移到右栏、右栏打开 `mod-a/a1.py` 差异标签页自动移到左栏、左栏打开已删除文件 `mod-b/deleted.py` 差异标签页按删除前路径移到右栏、同模块 `a1.py` 差异标签页留在左栏；移动后 `isValid`/预览打开/编辑器数量均断言通过，`RESULT=PASS`）。
- **冒号/中括号触发补全已用独立测试项目实测通过**（隔离实例 + 隐藏虚拟桌面，驱动真实输入：Markdown 正文与 Python 注释里的普通冒号、普通 `[` 都不弹出补全；`(toc:` 的冒号弹出 TOC 定义候选 `(toc:1:首页)`；`[[mod/a.py:` 的冒号弹出成员候选 `mod/a.py:foo` 等；`[[` 仍正常弹出路径补全，断言 `RESULT=PASS`）。
- **未逐项点验**（编译期已对 2026.3 真实 API 签名校验，但无 GUI 交互验证）：提交面板点击提交、补全弹出交互、图表双击差异、远程管理弹窗链、「下方分栏打开」的交互效果（`EditorWindow.split(JSplitPane.VERTICAL_SPLIT, ...)` 已按 2026.3 源码语义接入，分栏代码随 0.2.1 实机加载验证无异常）、「新建同名其他文件」弹框的光标落在点号后（`DialogWrapper` + `JBTextField.setCaretPosition`，纯逻辑的默认输入与序号生成已有冒烟断言覆盖）、「生成同名数据文件」右键菜单的创建/打开流程、设置页规则表格编辑与动态子菜单的实时刷新（文件名/序号/模板已有冒烟断言覆盖，`DefaultActionGroup.getChildren()` 按平台语义每次弹出重算）、TOC 工具窗的多选/拖拽/快捷键交互（core 的缩进/取消缩进/拖拽重排/环形改序号/重复与单行多标记文本改写已有两端冒烟断言覆盖）。如遇问题看 idea.log 里 `[my-pycharm]` 前缀日志。

## 与 VS Code 适配层的对照

两端共用 `core`（状态解析、补全判定、提交图解析、同名文件命名规则），差异只在平台接口：

| my-vscode | My PyCharm |
| --- | --- |
| `myVscode.autoDiscover` / `myVscode.bindings` | 设置页同义配置（`MyPycharmSettings.xml`） |
| SCM 面板（暂存/更改两组、输入框提交） | 平台提交工具窗（变更列表 + 提交；选中即暂存语义） |
| `myVscode.commit/commitAll` | 提交面板 Commit（CheckinEnvironment：勾选即暂存后 commit） |
| stage/unstage/stageAll/unstageAll/discard(discardAll) | 提交面板右键动作 + VCS 菜单全部动作（discard=clean+checkout，先确认） |
| checkout/push/pull/sync/publish/remotes | VCS → My Pycharm 同名动作（git CLI，120~180s 超时，通知回显） |
| quickDiff（HEAD:g 内容 URI） | DiffProvider（HEAD 内容）+ ChangeProvider BeforeRevision 差异 |
| 提交图表 TreeView | 提交图表工具窗（JBList 渲染，双击→文件列表→diff） |
| 大纲跳转树 TreeView（`toc.ts`） | 大纲跳转树工具窗（`MyTocPanel`，JTree 渲染，单击/回车跳转对应文件行） |
| `myVscode.newSameNameMd` | ProjectView/Editor 右键同名动作 |
| —（插件独有） | 右键「新建同名其他文件」（弹框预填 `<base>.`、光标在点号后、整名可改，同名自动加序号） |
| —（插件独有） | 右键「生成同名文件」（`_0`/`_1`… 序号拼接，可设置复制原内容，默认空文件） |
| —（插件独有） | 右键「生成同名数据文件」（`<base>_data.<ext>`，已存在加最小序号，空文件） |
| —（插件独有） | 设置页规则表格 → 右键「按配置生成同名文件」动态子菜单（改配置即时生效） |
| 输出通道日志 | idea.log（`[my-pycharm]` 前缀）+ 气泡通知 |

差异说明：VSCode 的「暂存/工作树」两组在 IntelliJ 里表现为同一变更列表（勾选提交=暂存并提交）；状态栏分支/同步按钮由 VCS 菜单与工具窗承担。
