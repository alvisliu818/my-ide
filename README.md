# my-ide

PyCharm 插件与 VS Code 扩展的单仓：**平台无关主代码只有一份（Kotlin Multiplatform）**，两端只保留适配层。

```
my-ide/
├─ core/                     Kotlin Multiplatform 主代码（唯一事实来源）
│  └─ src/commonMain/kotlin/local/autoclaw/core/
│     ├─ PathUtil.kt         路径归一化
│     ├─ WrapperScript.kt    *-gl.sh 的 --git-dir / --work-tree 解析
│     ├─ Status.kt           git status --porcelain -z 解析 / 暂存-工作树-冲突分组
│     ├─ Completion.kt       [[ 与 ./ 相对路径补全上下文判定
│     ├─ Graph.kt            git log --graph 解析 / 相对时间
│     ├─ Naming.kt           同名文件系列命名规则 / 序号 / 模板渲染
│     └─ Toc.kt              定义 (toc:1.2:节点名) 解析 / 大纲跳转树组装 / 跳转链接改写 / 树编辑重编号
├─ adapters/
│  ├─ pycharm/               IntelliJ 平台适配层（Java，VCS/UI/设置持久化）
│  └─ vscode/                VS Code 适配层（TypeScript，SCM/补全/树视图）
├─ presets/pycharm/          PyCharm 全局配置预设（代码样式/检查/docstring 默认/外部工具），随仓库版本管理
├─ scripts/
│  ├─ build.ps1              一键构建两端产物
│  └─ apply-pycharm-presets.ps1  把 presets/pycharm 应用到本机 PyCharm（全局文件 + 项目 .iml docstring）
└─ gradle.properties         统一 Gradle 属性（含 Kotlin/JS 与 PyCharm 打包开关）
```

## 共享方式

- `core` 同时产出 **JVM jar**（PyCharm 适配层 `implementation(project(":core"))` 直接调用）
  与 **Kotlin/JS CommonJS**（`adapters/vscode` 用 esbuild 打包进扩展）。
- 纯逻辑只写一次；两端适配层不复制算法，只做平台接线：
  - PyCharm：`MyReposService` / `MyChangeProvider` / `MyGraphPanel` / `MyCompletionContributor` / `MyTocPanel` / 同名文件 Actions；
  - VS Code：`binding.ts` / `scm.ts` / `graph.ts` / `completion.ts` / `toc.ts` / 同名文件命令。
- 两端的冒烟测试跑同一套语义断言：
  - PyCharm：`:adapters:pycharm:selfTest`（Java main，直接调用 core jar）；
  - VS Code：`npm test`（Node 加载 core.js）。

## 功能（两端一致）

1. **`[[` 混排补全**（Markdown 与 Python 注释/docstring）：`[[` 弹出同一个混合列表，包含工作区文件夹、文件、Python 函数/类/变量、for/while 循环（显示所在行与语句预览，插入 `路径:行号`）和行号；输入路径前缀（如 `[[src/`）列出该路径下文件/文件夹及匹配符号；输入 `[[路径:` 后混排列出该文件内函数、类、变量、循环和行号，路径为目录（如 `[[./:`、`[[src/:`）时递归列出该目录下所有 Python 文件的成员与行号并带相对路径；`[[./`、`[[../`、`[[.`、`[[..` 或行首 `./`、`../a/b/` 按当前文件目录提示相对路径；路径里的 `.` 筛文件（`[[./.`），多余的 `/` 筛文件夹（`[[.//`），同样适用于工作区路径（`[[src/.`、`[[src//`）；目录带 `/` 尾巴并自动继续下一级；扫描排除 `node_modules/.git/__pycache__/.venv/venv/dist/out/tmp/.vs/.idea`，插入时替换光标后的半截词。
   **`[[路径]]` 跳转**：Markdown、代码注释与 Python docstring/字符串里的 `[[ai-service/atguigu/infrastructure/db.py]]`（也支持 `[[路径:函数名]]` / `[[路径:行号]]`，目录链接打开目录）可按 Ctrl+Click 跳到目标；点击路径任意部分均可，支持完整相对路径、当前文件目录相对路径、项目/工作区根路径，以及部分路径（如 `infrastructure/db.py`、`db.py` 等后缀或 `ai-service/atguigu/infrast` 等前缀）；代码注释/docstring 里的 `[[路径]]` 常驻灰色下划线且 Ctrl 悬停只高亮链接本身。
2. **分离 git 仓库绑定**：自动发现各根目录 `*-gl.sh` 中的 `--git-dir` / `--work-tree`
   （注释行忽略，纯转发脚本跳过），把 `.git` 外迁的仓库接入 IDE 版本控制；目录内已有
   自管 `.git` 时让给内置 Git 集成（可 force 接管）。
3. **提交图表**：`git log --graph -n 300`，跟随当前文件所属仓库；点提交 → 变更文件 → 差异。
4. **新建同名 MD 文件**：同目录创建 `<base>.md`（已存在则直接打开）；PyCharm 可下方分栏，
   VS Code 由 `myVscode.openMdInSplitDown` 控制。
5. **新建同名其他文件**：弹框预填 `<base>.`（光标停在点号后，整名可改），补全扩展名后创建；
   同名已存在取最小未占用序号（`foo.md` → `foo_0.md` → `foo_1.md`…）。
6. **生成同名文件**：`<base>_<n><ext>`（最小未占用序号）；设置可复制源内容，默认空文件。
7. **生成同名数据文件**：`<base>_data<ext>`；已存在取最小序号（`test_data_0.py`…）。
8. **按配置生成同名文件**：设置里维护规则（菜单文本 / 后缀 / 模板 / 复制源内容），
   每条规则即时成为一个动作，无需重装或重启。
9. **大纲跳转树**：写定义 `(toc:1.2:节点名)`，扫描全工作区（排除依赖/构建目录）汇总成一棵树：
   `toc:1.2` 是树中位置（第一个数字 = 第一层第几个，第二个数字 = 其下第二层第几个；每段可为整数，支持 0 和负数，同层按整数大小排序），
   节点名是显示名，节点行显示为 `1.2 节点名`（不显示图标）；点击节点跳转到定义所在文件对应行。
   缺父节点自动补占位节点（不可点击），同一位置号重复出现标红提示（点击主节点跳到排序后的第一处），并自动展开把其余几处定义以「同位置」子项全部列出，每条都可单独点击跳转；
   Markdown 里正文定义 `(toc:1.2:节点名)` 可含空格（围栏代码块/行内代码/HTML 注释不识别），跳转链接 `[节点名](toc:1.2)` 只用于跳转、不建节点；HTML/XML/SVG 只识别 `<!-- -->` 注释里的定义；在 PyCharm 的 Markdown 或代码注释里 Ctrl+Click 跳转链接可直接跳到定义所在文件对应行（VS Code 代码注释里同样支持），且 Markdown 里不会再提示 `Cannot resolve file 'toc:1.2'`；输入 `(toc:`、`[toc:`、`[任意文字](toc:` 会弹出补全候选（分别补成完整定义、完整跳转链接或只补目标路径），继续输入序号实时过滤；同一位置号的定义在项目内出现多处时，编辑器会在每处定义上给出重复警告并列出全部位置；
   编辑/保存/增删文件自动防抖刷新，树右键菜单可手动刷新；工具栏「定位」按钮可定位当前光标所在行所属的 TOC 节点（取当前文件中该行及以上最近的定义，包含同位置重复项；行在首个定义之前时取文件第一个定义，选中并滚动到该节点）；若当前不在编辑器内编辑，则按激活文件可视区域顶部定位可视位置里或以上最近的大纲树节点。右键「下移并空出序号…」可输入 N，把节点及后续同级节点（含双方全部后代）序号一起下移 N，中间空出 N 个空号。点击节点跳转后仍保持选中（不抢树焦点），
   支持多选；按 `Tab` / `Shift+Tab`（或右键菜单「缩进 / 取消缩进」）调整层级，拖拽排序，
   结构编辑时保留各层原起始号与空号（同层纯排序沿用原槽位，节点移出保留其余编号且原位置留空，
   节点移入优先沿用旧末段号，其次用空位，无空位才顺移后面同级节点并保持彼此间距，原本无子节点的层默认从 1 开始）；
   同步改写所有受影响文件里的 `(toc:旧序号:节点名)` 定义与 `](toc:旧序号)` 跳转目标（保留其余内容与节点名）。
   右键「改序号…」可只修改选中节点的同级序号（支持 0 和负数，只改末段，同层其它节点与空号保持不动，后代前缀与定义/跳转链接同步改写，序号与同级节点冲突时拒绝并提示）。
   右键「重新编号（从 1 开始）」可强制把整棵树按当前顺序逐层连续重编号（不保留空号/负数）。
10. **Markdown 布局**：PyCharm 打开 `.md/.markdown` 文件时可自动应用 `仅编辑器`（默认）、`预览在上、编辑在下` 或 `不处理`（设置页三态切换）；选择 `预览在上、编辑在下` 时排成上下分栏——上方为内置 Markdown 预览、下方为源编辑器（滚动同步由 IDE 内置能力保持），也可右键「Markdown：预览在上、编辑在下」手动应用。VS Code 默认自动排成上下分栏，可由 `myVscode.markdownPreviewTopOnOpen` 关闭，也可右键或命令面板执行「Markdown：预览在上、编辑在下」重新应用。
11. **PyCharm 编辑器代码面包屑悬浮同级列表**：鼠标悬浮在编辑器顶部代码面包屑上时，在面包屑正下方展开同级符号列表，点击同级项跳转到对应行（点击面包屑本身仍走 IDE 原有导航）；列表只列与当前项同缩进的内容，默认只显示函数/方法/类（排除导入、赋值等），可在设置页「代码面包屑悬浮展开同级列表」切换为「同缩进的同类型」或「同缩进的所有内容」。

## 构建

前置：JDK 25（本机 `JAVA_HOME` 已指向），Node 18+，PyCharm 2026.3 位于
`D:/programs/PyCharm 2026.3`（构建脚本通过无空格 junction `D:/programs/PyCharm2026.3` 引用）。

Gradle 用户目录固定在 `E:\HOME\Runtime\gradle-myide`（其中 `init.gradle` 配了阿里云镜像，
避开直连 Cloudflare 的慢速；Kotlin 2.5.0 依赖也缓存于此）：

```powershell
# 一键：core → PyCharm 插件 → core.js → 类型检查 → 扩展打包 → 冒烟测试 → VSIX
pwsh scripts\build.ps1
```

分步：

```powershell
$env:GRADLE_USER_HOME = 'E:\HOME\Runtime\gradle-myide'
.\gradlew.bat :core:assemble                 # JVM jar + Kotlin/JS 产物
.\gradlew.bat :adapters:pycharm:selfTest     # core JVM 冒烟测试
.\gradlew.bat :adapters:pycharm:buildPlugin  # adapters/pycharm/build/distributions/my-pycharm-1.0.0.zip

cd adapters\vscode
npm ci
npm run core      # 把 Kotlin/JS 产物摊平成 core/core.js
npm run check     # tsc --noEmit
npm run bundle    # dist/my-vscode.js
npm test          # 同一套语义断言（Node）
npm run package   # my-vscode-1.0.0.vsix
```

## PyCharm 配置预设

`presets/pycharm/` 保存全局（非项目绑定）的 PyCharm 配置，作为唯一来源随 git 版本管理：

- `codestyles/Default.xml`：全局代码样式 `Default` 方案（右边距 88；Python 4 空格、续行缩进 4、保留换行；JS/Vue/JSON/CSS/HTML 2 空格）；
- `inspection/Default.xml`：全局检查 profile（关闭 DuplicatedCode / HttpUrlsUsage / PyBroadException / PyShadowingBuiltins / PyShadowingNames，开启 PyPackageRequirements 并带忽略包名单）；
- `options/PyDocumentationSettings.xml`：Docstring 全局默认格式 `NUMPY`（只影响之后新建的项目/模块）；
- `tools/External Tools.xml`：全局外部工具（Format with Ruff / Format only Ruff，脚本为同目录的 `format_file.ps1` / `format_only.ps1`）。

换机、重装或想复位时，退出 PyCharm 后执行（会先备份被覆盖的旧文件为 `*.bak-<时间戳>`，并同步所有项目 Python 模块 `.iml` 的 docstring 格式）：

```powershell
pwsh scripts\apply-pycharm-presets.ps1           # 应用全局文件 + 扫描 E:\HOME\Code 下项目 .iml
pwsh scripts\apply-pycharm-presets.ps1 -DryRun   # 仅预览
```

说明见 `presets/pycharm/README.md`。项目绑定项（解释器、模块、运行配置、VCS、部署）不在此列。
PyCharm 里也可以直接点：`设置 → Tools → My PyCharm → 「应用全局预设」`（`presets/pycharm` 构建时打进插件 jar；左侧「全局预设扫描根目录」可改扫描目录，默认 `E:\HOME\Code`）。

## 设置对照

| 语义 | PyCharm（Settings → Tools → My PyCharm，应用级全局设置） | VS Code（settings.json） |
| --- | --- | --- |
| 自动发现 `*-gl.sh` | `自动发现`（默认开） | `myVscode.autoDiscover`（默认开） |
| 手动绑定 | 绑定表格（工作树 / git 目录 / 名称 / 强制接管） | `myVscode.bindings` |
| 同名 MD 下方分栏 | `新建同名 MD 文件后在下方分栏打开`（默认开） | `myVscode.openMdInSplitDown`（默认开） |
| 打开 Markdown 自动布局 | `打开 Markdown 文件时自动应用布局`：仅编辑器（默认）/ 预览在上、编辑在下 / 不处理 | `myVscode.markdownPreviewTopOnOpen`（默认开，自动排成预览在上、编辑在下） |
| 代码面包屑悬浮同级列表 | `代码面包屑悬浮展开同级列表`：同缩进的函数/方法/类（默认）/ 同缩进的同类型 / 同缩进的所有内容 | — |
| 生成同名文件复制内容 | `生成同名文件时复制原文件内容`（默认关） | `myVscode.sameNameFileCopyContent`（默认关） |
| 自定义同名文件规则 | 规则表格（菜单文本 / 后缀 / 模板 / 复制源内容） | `myVscode.customFileRules`（数组） |

## 备注

- PyCharm 2026.3 的 `lib/` 不含 `kotlin-stdlib`，因此 `gradle.properties` 关闭了
  IntelliJ Platform Gradle Plugin 的默认沙箱排除，`kotlin-stdlib` 会随插件 zip 一起分发。
- VS Code 的右键菜单是静态贡献，无法像 IntelliJ 那样动态生成子菜单；因此
  「按配置生成同名文件」在 VS Code 里是一个命令 + QuickPick 选择规则，改配置同样即时生效。
- `adapters/pycharm/updatePlugins.xml` 仍指向旧仓库的 0.2.9 发行；发布新仓库 1.0.0 发行时需更新 URL。
