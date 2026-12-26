# My VS Code

把「工作树目录」与「外迁的 `.git` 目录」（分离 git 仓库）直接绑定，在 VSCode
源代码管理面板里原生操作这些仓库 —— **不在项目目录里放任何 `.git` 指针文件**。

本目录是 `my-ide` 单仓的 VS Code 适配层：平台无关逻辑（路径补全判定、status /
包装脚本 / 提交图解析、同名文件命名与模板、toc 标记解析/大纲树组装/结构编辑与自动改序号）全部来自 `core`（Kotlin Multiplatform），
与 PyCharm 插件共用同一份实现。

适用布局（.git 外迁）：

```
E:\HOME\Code                     ← 工作区根（父仓/私有仓，交给内置 git 扩展）
├── myobsidian-gl.sh             ← 绑定来源：--git-dir=… --work-tree=…
├── obsidian-my-obsidian-git/    ← 外迁的 git-dir
└── obsidian/obsidian-my-obsidian/  ← 项目工作树（目录内无有效 .git）
```

## 安装

1. `Extensions: Install from VSIX…`，选择 `my-vscode-<版本>.vsix`
2. Reload Window
3. 打开 `E:\HOME\Code` 作为工作区，源代码管理面板会出现每个分离仓库的分区

## 绑定从哪来

- **自动发现**：扫描工作区根目录下的 `*-gl.sh` / `gl.sh` 包装脚本，解析其中的
  `--git-dir=…` 与 `--work-tree=…`。纯转发脚本（如已并入聚合仓的 `gl.sh`）会被自然跳过。
- **手动配置**：`myVscode.bindings`（工作树、外迁 git-dir、可选显示名）。
- 目录里已有有效 `.git`（含指针文件）的项目会被跳过，交给内置 git 扩展，避免重复条目。

## 功能

- `[[` 混排补全（Markdown 与 Python 注释/docstring）：输入 `[[` 在同一个列表里混合提示工作区
  文件夹、文件、Python 函数/类/变量、for/while 循环（显示所在行与语句预览，插入 `路径:行号`）
  和行号；输入路径前缀（如 `[[src/`）列出该路径下的文件/文件夹及匹配符号；输入 `[[路径:`
  后混排列出该文件内函数、类、变量、循环和行号，路径为目录（如 `[[./:`、`[[src/:`）时递归列出
  该目录下所有 Python 文件的成员与行号并带相对路径；`[[./`、`../` 或单独输入 `./`、`../`
  按当前文件相对路径提示文件/子目录，选中目录后继续下钻；路径里的 `.` 筛文件（`[[./.`），
  多余的 `/` 筛文件夹（`[[.//`），同样适用于工作区路径（`[[src/.`、`[[src//`）；光标移入已有 `[[…]]` 内部、
  字符串/注释里输入、按过 Esc 后继续输入都会自动弹出；选中后替换整个查询词，不自动补 `]]`
- `[[路径]]` 跳转（Markdown 与代码注释/docstring）：支持 `[[ai-service/atguigu/infrastructure/db.py]]`、
  `[[路径:函数名]]`、`[[路径:行号]]`；Ctrl+Click 路径任意部分均可跳到目标文件/行，支持当前文件目录、
  工作区根相对路径与部分路径（后缀如 `infrastructure/db.py`、`db.py`，或前缀如 `ai-service/atguigu/infrast`），目录链接在资源管理器中定位
- 每个分离仓库一个 SCM 分区：暂存的更改 / 更改（含冲突），角标计数、状态栏分支显示
- 打开差异（HEAD ↔ 暂存区 ↔ 工作树，重命名以原路径为基准）、打开文件、行内 Quick Diff
- 暂存 / 取消暂存 / 暂存全部 / 取消全部暂存；放弃更改（强确认，未跟踪文件会被删除）
- 提交（输入框 Ctrl+Enter）、暂存全部并提交；提交失败（例如 pre-commit 钩子拦截）会弹窗显示完整原因
- 切换分支（QuickPick）、推送 / 拉取；状态栏分支名显示领先/落后（`↑n ↓n`）
- 发布分支：无上游时分支旁显示 $(cloud-upload)「发布」按钮，一键 `push -u` 建立跟踪（无远程会引导先添加）；
  已有上游则显示 $(sync)「同步更改」按钮（拉取+推送，带 `↑n ↓n` 计数）
- 存储库视图每行的 `…` 更多菜单：切换分支 / 发布 / 推送 / 拉取 / 管理远程 / 暂存全部 / 提交全部 / 刷新
- 管理远程：SCM 标题栏 $(cloud) 按钮或命令面板「My VS Code: 管理远程」，支持添加 / 修改 URL / 删除 / 复制 URL
- 提交图表：活动栏「My VS Code」面板下的树视图（`git log --graph`，最多 300 条），
  自动跟随当前打开文件所属的仓库，点击标题栏 $(git-branch) 按钮可手动切换仓库；
  点击提交 → QuickPick 列出变更文件 → 打开差异（支持新增/删除/重命名）。
  注：VS Code 不允许第三方扩展把视图放进内置源代码管理容器，因此放在独立面板中
- 右键新建同名 MD：资源管理器中右键文件 →「新建同名 MD 文件」，在同一目录创建
  `文件名.md`（已存在则直接打开；文件夹和 .md 文件不可用）；默认在下方分栏打开
- 右键「新建同名其他文件…」：输入框预填 `<base>.`（光标停在点号后，整名可改），
  补全扩展名后创建；同名已存在时取最小未占用序号（`foo.md` → `foo_0.md` → `foo_1.md`…）
- 右键「生成同名文件」：同目录生成 `<base>_<n><ext>`（最小未占用序号）；
  `myVscode.sameNameFileCopyContent` 开启时复制源内容，默认空文件
- 右键「生成同名数据文件」：`<base>_data<ext>`；已存在取最小序号（`test_data_0.py`…）
- 右键「按配置生成同名文件…」：QuickPick 列出 `myVscode.customFileRules` 里的规则，
  按规则后缀 / 模板（`{{source}}` / `{{base}}` / `{{target}}`）/ 复制源内容生成；
  改设置即时生效
- 编辑器和资源管理器右键提供以上同名文件动作
- Markdown 预览在上、编辑在下：打开 Markdown 文件（`.md` / `.markdown`）时默认自动把当前编辑分组向上拆分，
  上方打开内置 Markdown 预览（`markdown.showPreview`），下方保留源编辑器并把焦点与光标交回下方；
  不重复拆栏（同一文档只自动执行一次，关闭预览后不会再次自动拆开）。
  也可右键编辑器/资源管理器中的 `.md` 文件，或命令面板执行「Markdown：预览在上、编辑在下」重新应用。
  自动行为由 `myVscode.markdownPreviewTopOnOpen` 控制（默认开）。
- 大纲跳转树：活动栏「My VS Code」面板下的「大纲跳转树」视图。扫描工作区文本文件里的定义
  `(toc:1.2:节点名)`（`1.2` = 树中位置，第一层第 1 个、第二层第 2 个；每段可为整数，支持 0 和负数；节点名可含空格；
  Markdown 里围栏代码块、行内代码、HTML 注释不识别，HTML/XML/SVG 只识别 `<!-- -->` 注释里的定义）；
  跳转链接 `[节点名]` 紧接 `(toc:1.2)` 只用于跳转、不建节点（图片语法不算），代码注释里的跳转链接可 Ctrl+Click 直接跳到定义所在文件对应行，
  跨文件汇总成一棵树，同层按数字大小排序（`1.9` 在 `1.10` 前）；节点行显示为 `1.2 节点名`
  （不显示图标），右侧显示 `相对路径:行号`；点击节点跳到定义所在文件对应行。缺少父节点自动补
  占位节点（不可点击），同一位置号重复出现标为「重复 ×N」并跳到第一处，同时自动展开把其余几处定义以
  「同位置」子项全部列出，每条均可单独点击跳转（不参与缩进/拖拽）；`<pre>` 代码片段中的同名文本不计入也不改写；扫描排除
  `node_modules/.git/build/dist/out/.venv` 等目录与二进制/超过 2MB 的文件；编辑（含未保存）/
  保存/增删文件后自动防抖重扫，树节点右键菜单可手动刷新。点击节点跳转时保留树焦点与选中，
  支持多选（Ctrl/Cmd 或 Shift 点击）；树聚焦时按 `Tab` / `Shift+Tab`（或右键「缩进 / 取消缩进 TOC 节点」）
  调整层级，也可拖拽节点排序（拖到同一父级的目标节点上按越过方向重排，跨父级拖到目标上挂为其子节点，
  拖到空白处移到顶层末尾）；工具栏「定位」按钮：编辑区有焦点时按当前光标行定位所属 TOC 节点（同文件内行号不超过当前行的最后一个定义，包含同位置重复项；在当前文件首个定义之前时取第一个定义），未在编辑区聚焦时按激活文件可视区域顶部定位对应节点，自动展开、选中并滚动到该节点。每次调整保留各层原起始号与空号（同层纯排序沿用原槽位，节点移出保留其余
  编号且原位置留空，节点移入优先沿用旧末段号，其次用空位，无空位才顺移后面同级节点并保持彼此间距，
  原本无子节点的层默认从 1 开始），并自动改写所有受影响文件里的 `(toc:旧序号:节点名)` 定义与跳转链接目标里的旧序号。
  右键「下移并空出序号…」可输入 N，把节点及后续同级节点（含双方全部后代）序号统一加 N、中间空出
  N 个空号并保留已有空号，同步改写对应定义；右键「改序号…」可只修改选中节点的同级序号（支持 0 和负数，
  只改末段，同层其它节点与空号保持不动，后代前缀与定义/跳转链接同步改写，序号已被同级节点占用时提示并拒绝）；
  右键「重新编号（从 1 开始）」把整棵树按当前顺序逐层
  连续重编号（不保留空号/负数）。
  只有在 `(toc:`、`[toc:`、或在已有的 `[任意文字]` 后接 `(toc:` 的冒号处才自动弹出补全候选（分别补成 `(toc:1.2:节点名)`、
  `[节点名]` 后接 `(toc:1.2)`、只补目标路径并保留已有文字；`](` 与 `toc:` 间不允许空格，图片语法不触发），普通冒号、普通 `[` 不会触发补全（只有 `[[` 上下文才触发）；冒号后继续输入序号只在已打开列表里实时过滤、不再重复拉起，手动触发仍可用；同一位置号在项目内
  出现多处时，编辑器会在每处定义上显示重复定义 Warning 并列出全部所在文件与行号。
- 文件保存、窗口聚焦、文件监听（含外迁 git-dir 的 index/HEAD/refs）自动刷新

## 与隐私防护的关系

所有 git 操作都以显式 `--git-dir` + `--work-tree` 执行（与 `*-gl.sh` 等价），
pre-commit 钩子仍在外迁 git-dir 的 `hooks/` 下生效 —— 钩子拦截时弹窗会显示完整输出。

## 设置

| 项 | 默认 | 说明 |
| --- | --- | --- |
| `myVscode.autoDiscover` | `true` | 自动解析根目录 `*-gl.sh` 脚本生成绑定 |
| `myVscode.bindings` | `[]` | 手动绑定 `[{ workTree, gitDir, label, force }]` |
| `myVscode.openMdInSplitDown` | `true` | 新建同名 MD 后在下方分栏打开（无编辑器时回退普通打开） |
| `myVscode.markdownPreviewTopOnOpen` | `true` | 打开 Markdown 文件时自动排成预览在上、编辑在下（每个文档首次打开执行一次） |
| `myVscode.sameNameFileCopyContent` | `false` | 生成同名文件时复制源内容 |
| `myVscode.customFileRules` | `[]` | 自定义同名文件规则 `[{ label, suffix, template, copyContent }]` |

配置示例（`settings.json`）：

```jsonc
{
  // 打开 E:\HOME\Code 作为工作区时，靠扫描 *-gl.sh 自动发现即可
  "myVscode.autoDiscover": true,

  // 手动绑定的补充写法：打开单个子项目文件夹、或脚本不在工作区根目录时使用
  "myVscode.bindings": [
    {
      "workTree": "E:/HOME/Code/obsidian/obsidian-my-obsidian",
      "gitDir": "E:/HOME/Code/obsidian-my-obsidian-git",
      "label": "obsidian-my-obsidian"
    },
    {
      "workTree": "D:/repo/demo", // 必填
      "gitDir": "D:/repo/demo-git", // 必填；label 可省略，默认取工作树目录名
      "force": true // 可选：目录里有有效 .git 指针文件但内置 git 扫不到时，强制接管
    }
  ],

  // 自定义同名文件规则：每条规则成为「按配置生成同名文件…」里的一个选项
  "myVscode.customFileRules": [
    { "label": "生成同名数据文件", "suffix": "_data", "template": "", "copyContent": false },
    { "label": "生成 pytest 文件", "suffix": "_test", "template": "import pytest\\n\\n# {{target}}\\n", "copyContent": false }
  ]
}
```

路径建议用正斜杠 `/`（反斜杠也可识别）；修改配置后无需重启，绑定会自动重建。

## 构建（在单仓根目录）

```powershell
$env:GRADLE_USER_HOME = 'E:\HOME\Runtime\gradle-myide'
.\gradlew.bat :core:assemble      # 生成 Kotlin/JS 产物

cd adapters\vscode
npm ci
npm run core      # Kotlin/JS → core/core.js（esbuild 摊平命名空间）
npm run check     # tsc --noEmit
npm run bundle    # dist/my-vscode.js
npm test          # 冒烟测试（与 PyCharm selfTest 同语义）
npm run package   # my-vscode-1.0.0.vsix
```

## 已知限制

- 内置「源代码管理图表」视图需要 `scmHistoryProvider` 提案 API（第三方扩展不可用），
  因此内置图表只对内置 git 的仓库生效；本扩展提供了自建的「提交图表」树视图替代。
- 需要把 `E:\HOME\Code`（含 `*-gl.sh` 的目录）作为工作区打开，才能自动发现；
  打开单个子项目文件夹时请用 `myVscode.bindings` 手动配置。
- VS Code 的右键菜单是静态贡献，无法像 IntelliJ 那样动态生成子菜单：
  「按配置生成同名文件」做成一个命令 + QuickPick 选择规则，效果等价。
- 未实现：stash、rebase、子模块操作。
