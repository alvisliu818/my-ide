import * as vscode from 'vscode';
import * as path from 'path';
import {
  TocDefinitionSpan,
  TocEditPlan,
  TocLocateResult,
  TocMarker,
  TocNode,
  TocOccurrence,
  buildTocTree,
  computeTocTextEditsForFile,
  editTocDropOn,
  editTocIndent,
  editTocMoveToRoot,
  editTocOutdent,
  editTocSetNumber,
  editTocShiftDown,
  locateTocNode,
  renumberTocFromOne,
  scanToc,
  scanTocDefinitionSpans,
} from './pure';

/** 扫描时排除的目录（依赖、构建产物、IDE 缓存） */
const EXCLUDE_GLOB =
  '**/{node_modules,.git,__pycache__,.venv,venv,dist,out,tmp,.vs,build,.gradle,.idea,.kotlin,.intellijPlatform,target,coverage,.next,.nuxt}/**';
const MAX_FILES = 20000;
const MAX_FILE_BYTES = 2 * 1024 * 1024;

/** 树的本地拖拽 MIME（与视图 id 对应：myVscode.tocView） */
const TOC_MIME = 'application/vnd.code.tree.myvscode.tocview';

/** 树节点：core 组装出的 TocNode；uri 为扫描时记录的文件定位（占位节点没有）。
 *  occurrence 非空时表示该行是「同一位置号的另一处标记」的只读展示项，不参与结构编辑。 */
export class TocItem {
  constructor(
    readonly node: TocNode,
    readonly uri?: vscode.Uri,
    readonly occurrence?: TocOccurrence,
  ) {}
}

/** 补全候选：项目内一条 toc 定义。 */
export interface TocCompletionEntry {
  path: string;
  title: string;
  file: string;
  line: number;
}

/** 大纲跳转树：扫描工作区文件里的定义 `(toc:1.2:节点名)`（Markdown 里可配 `[节点名](toc:1.2)` 跳转链接），按位置号拼成树，点击跳到对应文件对应行。 */
export class TocProvider
  implements vscode.TreeDataProvider<TocItem>, vscode.TreeDragAndDropController<TocItem>, vscode.Disposable
{
  private readonly _onDidChange = new vscode.EventEmitter<TocItem | undefined | void>();
  readonly onDidChangeTreeData = this._onDidChange.event;
  private readonly _onDidScan = new vscode.EventEmitter<void>();
  /** 每次扫描完成后触发（补全/重复诊断据此刷新所有打开文档）。 */
  readonly onDidScan = this._onDidScan.event;

  readonly dragMimeTypes = [TOC_MIME];
  readonly dropMimeTypes = [TOC_MIME];

  /** null 表示尚未扫描（或刷新后待重扫） */
  private treeRoots: TocNode[] | null = null;
  private uris = new Map<string, vscode.Uri>();
  /** 最近一次扫描到的全部定义标记（含重复位置），供补全/重复诊断使用 */
  private markers: TocMarker[] = [];
  /** 上次扫描命中的文件 URI（用于判断编辑某个文档是否值得重扫） */
  private hitUris = new Set<string>();
  private scanning: Promise<void> | null = null;
  private view: vscode.TreeView<TocItem> | undefined;
  /** 正在通过 WorkspaceEdit 改写 toc 标记，期间忽略自己触发的文档变更事件 */
  private applying = false;
  /** 结构编辑期间如果恰好有自动刷新请求，先记下，操作完成后再补一次扫描 */
  private refreshPending = false;

  constructor(private readonly log: vscode.OutputChannel) {}

  dispose(): void {
    this._onDidChange.dispose();
    this._onDidScan.dispose();
  }

  attachView(view: vscode.TreeView<TocItem>): void {
    this.view = view;
  }

  isApplying(): boolean {
    return this.applying;
  }

  /** 编辑中的文档是否可能影响 TOC 树：当前文本含 toc: 或上次扫描命中过该文件。 */
  isRelevantDocument(doc: vscode.TextDocument): boolean {
    const text = doc.getText();
    return this.hitUris.has(doc.uri.toString()) || text.includes('toc:');
  }

  /** 清空缓存并通知视图重新扫描。 */
  refresh(): void {
    if (this.applying) {
      this.refreshPending = true;
      return;
    }
    this.treeRoots = null;
    this.uris.clear();
    this._onDidChange.fire();
  }

  private flushPendingRefresh(): void {
    if (!this.refreshPending) {
      return;
    }
    this.refreshPending = false;
    setTimeout(() => {
      if (!this.applying) {
        this.refresh();
      } else {
        this.refreshPending = true;
      }
    }, 300);
  }

  /** 等首次扫描完成（命令可能在扫描尚未结束时触发）。 */
  async ready(): Promise<void> {
    await this.ensureScanned();
  }

  private async ensureScanned(): Promise<void> {
    if (this.treeRoots !== null) {
      return;
    }
    if (!this.scanning) {
      this.scanning = (async () => {
        try {
          await vscode.window.withProgress(
            { location: vscode.ProgressLocation.Window, title: '扫描 TOC 标记…' },
            () => this.scan(),
          );
        } finally {
          this.scanning = null;
        }
      })();
    }
    await this.scanning;
  }

  private async scan(): Promise<void> {
    const folders = vscode.workspace.workspaceFolders ?? [];
    if (!folders.length) {
      this.markers = [];
      this.treeRoots = [];
      this._onDidScan.fire();
      return;
    }
    const started = Date.now();
    let files: vscode.Uri[] = [];
    try {
      files = await vscode.workspace.findFiles('**/*', EXCLUDE_GLOB, MAX_FILES);
    } catch (e) {
      this.log.appendLine(`[TOC] 枚举文件失败: ${String((e as Error)?.message ?? e)}`);
      this.markers = [];
      this.treeRoots = [];
      this._onDidScan.fire();
      return;
    }
    const markers: TocMarker[] = [];
    const uris = new Map<string, vscode.Uri>();
    const hitUris = new Set<string>();
    // 打开的文档直接用内存里的文本（未保存的编辑也能立刻反映到树上）
    const openTexts = new Map<string, string>();
    for (const doc of vscode.workspace.textDocuments) {
      if (doc.uri.scheme === 'file') {
        openTexts.set(doc.uri.toString(), doc.getText());
      }
    }
    for (const uri of files) {
      let text: string | undefined = openTexts.get(uri.toString());
      if (text === undefined) {
        let bytes: Uint8Array;
        try {
          bytes = await vscode.workspace.fs.readFile(uri);
        } catch {
          continue;
        }
        if (bytes.length > MAX_FILE_BYTES || hasNulByte(bytes)) {
          continue;
        }
        text = Buffer.from(bytes).toString('utf8');
      }
      if (text.length > MAX_FILE_BYTES || !text.includes('toc:')) {
        continue;
      }
      const rel = relPathOf(uri, folders);
      if (!rel) {
        continue;
      }
      const found = scanToc(text, rel);
      if (found.length) {
        markers.push(...found);
        hitUris.add(uri.toString());
      }
      // 含定义/跳转链接的文件都纳入改写范围（改序号时同步更新定义与链接目标）
      uris.set(rel, uri);
    }
    this.uris = uris;
    this.hitUris = hitUris;
    this.markers = markers;
    try {
      this.treeRoots = buildTocTree(markers);
    } catch (e) {
      this.log.appendLine(`[TOC] 建树失败: ${String((e as Error)?.message ?? e)}`);
      this.treeRoots = [];
    }
    this.log.appendLine(
      `[TOC] 扫描 ${files.length} 个文件，命中 ${markers.length} 条标记，顶层节点 ${this.treeRoots.length} 个（${Date.now() - started}ms）`,
    );
    this._onDidScan.fire();
  }

  /** 文档在工作区内的相对路径；未在工作区中时退回文件名（供 core 判断扩展名）。 */
  relativePathFor(document: vscode.TextDocument): string {
    const folders = vscode.workspace.workspaceFolders ?? [];
    return relPathOf(document.uri, folders) ?? path.basename(document.uri.fsPath);
  }

  /** 补全候选：缓存的项目定义（排除当前文档旧快照）+ 当前文档实时定义。 */
  async completionEntriesFor(document: vscode.TextDocument): Promise<TocCompletionEntry[]> {
    await this.ready();
    const rel = this.relativePathFor(document);
    const out: TocCompletionEntry[] = [];
    const seen = new Set<string>();
    for (const m of this.markers) {
      if (m.file === rel) {
        continue;
      }
      const key = `${m.path}\u0000${m.title}\u0000${m.file}\u0000${m.line}`;
      if (seen.add(key)) {
        out.push({ path: m.path, title: m.title, file: m.file, line: m.line });
      }
    }
    for (const sp of scanTocDefinitionSpans(document.getText(), rel)) {
      const key = `${sp.path}\u0000${sp.title}\u0000${rel}\u0000${sp.line}`;
      if (seen.add(key)) {
        out.push({ path: sp.path, title: sp.title, file: rel, line: sp.line });
      }
    }
    out.sort((a, b) => compareTocPaths(a.path, b.path) || a.line - b.line || a.title.localeCompare(b.title));
    return out;
  }

  /** 位置号 -> 全部定义位置（其他文件缓存 + 当前文档实时），供重复定义诊断使用。 */
  async occurrencesFor(document: vscode.TextDocument): Promise<Map<string, TocOccurrence[]>> {
    await this.ready();
    const rel = this.relativePathFor(document);
    const out = new Map<string, TocOccurrence[]>();
    for (const m of this.markers) {
      if (m.file === rel) {
        continue;
      }
      const list = out.get(m.path) ?? [];
      list.push({ title: m.title, file: m.file, line: m.line });
      out.set(m.path, list);
    }
    for (const sp of scanTocDefinitionSpans(document.getText(), rel)) {
      const list = out.get(sp.path) ?? [];
      list.push({ title: sp.title, file: rel, line: sp.line });
      out.set(sp.path, list);
    }
    return out;
  }

  async getChildren(element?: TocItem): Promise<TocItem[]> {
    await this.ensureScanned();
    if (element) {
      if (element.occurrence) {
        return [];
      }
      const items: TocItem[] = [];
      // 位置重复时把其余几处标记也挂成可点击的「同位置」子项展示出来
      const occs = element.node.occurrences ?? [];
      for (let i = 1; i < occs.length; i++) {
        const o = occs[i];
        items.push(new TocItem(element.node, this.uris.get(o.file), o));
      }
      for (const n of element.node.children) {
        items.push(new TocItem(n, n.file ? this.uris.get(n.file) : undefined));
      }
      return items;
    }
    return (this.treeRoots ?? []).map((n) => new TocItem(n, n.file ? this.uris.get(n.file) : undefined));
  }

  getTreeItem(el: TocItem): vscode.TreeItem {
    const n = el.node;
    if (el.occurrence) {
      const o = el.occurrence;
      const it = new vscode.TreeItem(
        `${n.path} ${o.title}`,
        vscode.TreeItemCollapsibleState.None,
      );
      it.id = `occ:${n.path}:${o.file}:${o.line}:${o.title}`;
      it.description = `${o.file}:${o.line} · 同位置`;
      it.tooltip = `位置 [${n.path}] 的同位置重复标记\n${o.file}:${o.line} ${o.title}`;
      it.contextValue = 'tocOccurrence';
      it.command = {
        command: 'myVscode.tocOpen',
        title: '跳转到 TOC 标记',
        arguments: [o.file, o.line],
      };
      return it;
    }
    const occs = n.occurrences ?? [];
    const hasChildren = n.children.length > 0 || occs.length > 1;
    const depth = n.path.split('.').length;
    // 节点名前面显式显示位置序号，如「1.2 配置说明」
    const it = new vscode.TreeItem(
      `${n.path} ${n.title}`,
      hasChildren
        ? n.duplicates > 0 || depth === 1
          ? vscode.TreeItemCollapsibleState.Expanded
          : vscode.TreeItemCollapsibleState.Collapsed
        : vscode.TreeItemCollapsibleState.None,
    );
    // 真实节点用「标记本身」做稳定 id：改序号后选中/展开状态尽量保持
    it.id = n.placeholder ? `placeholder:${n.path}` : `marker:${n.file}:${n.line}:${n.title}`;
    if (n.placeholder) {
      it.description = '占位（缺少对应标记）';
      it.tooltip = `位置 [${n.path}] 没有对应的 (toc:${n.path}:节点名) 定义，由子节点自动补出`;
      it.contextValue = 'tocPlaceholder';
      return it;
    }
    if (n.duplicates > 0) {
      it.description = `${n.file}:${n.line} · 重复 ×${n.duplicates + 1}`;
      const lines = occs.map((o, i) => `${i === 0 ? '主' : '重复'}：${o.file}:${o.line} ${o.title}`).join('\n');
      it.tooltip = `位置 [${n.path}] 有 ${n.duplicates + 1} 处标记（已展开列出，点击各自跳转）\n${lines}`;
    } else {
      it.description = `${n.file}:${n.line}`;
      it.tooltip = `[${n.path}] ${n.title}\n${n.file}:${n.line}`;
    }
    it.command = {
      command: 'myVscode.tocOpen',
      title: '跳转到 TOC 标记',
      arguments: [n.file, n.line],
    };
    it.contextValue = 'tocNode';
    return it;
  }

  /** 打开标记所在文件并定位到对应行；preserveFocus=true 时不抢树焦点（树节点跳转），false 用于编辑器内链接跳转。 */
  async open(file: string, line: number, preserveFocus = true): Promise<void> {
    const uri = this.uris.get(file) ?? this.fallbackUri(file);
    if (!uri) {
      void vscode.window.showWarningMessage(`My VS Code：找不到 TOC 标记所在文件 ${file}（请点刷新）`);
      return;
    }
    try {
      const doc = await vscode.workspace.openTextDocument(uri);
      const ed = await vscode.window.showTextDocument(doc, { preview: false, preserveFocus });
      const ln = Math.min(Math.max(0, line - 1), Math.max(0, doc.lineCount - 1));
      const pos = new vscode.Position(ln, 0);
      ed.selection = new vscode.Selection(pos, pos);
      ed.revealRange(new vscode.Range(pos, pos), vscode.TextEditorRevealType.InCenterIfOutsideViewport);
    } catch (e) {
      void vscode.window.showErrorMessage(
        `My VS Code：打开 ${file} 失败：${String((e as Error)?.message ?? e)}`,
      );
    }
  }

  /** 按位置号查找当前扫描结果里的定义（用于代码注释里的跳转链接）。 */
  resolveDefinition(tocPath: string): { file: string; line: number; title: string } | undefined {
    const stack = [...(this.treeRoots ?? [])];
    while (stack.length) {
      const n = stack.pop() as TocNode;
      if (n.path === tocPath && !n.placeholder && n.file) {
        return { file: n.file, line: n.line, title: n.title };
      }
      stack.push(...n.children);
    }
    return undefined;
  }

  // —— 编辑：缩进 / 取消缩进 / 拖拽排序，自动改写所有受影响的 toc 序号 ——

  async editSelected(kind: 'indent' | 'outdent', arg?: unknown, selectedArg?: unknown): Promise<void> {
    await this.ready();
    const roots = this.treeRoots ?? [];
    const selected = this.resolveSelectedPaths(arg, selectedArg);
    if (!selected.length) {
      vscode.window.setStatusBarMessage('My VS Code：请先选择要操作的 TOC 节点', 2500);
      return;
    }
    const plan = kind === 'indent' ? editTocIndent(roots, selected) : editTocOutdent(roots, selected);
    await this.applyPlan(plan, selected);
  }

  /** 右键「重新编号（从 1 开始）」：整棵树按当前顺序逐层连续重编号，不保留空号与负数。 */
  async renumber(arg?: unknown, selectedArg?: unknown): Promise<void> {
    await this.ready();
    const roots = this.treeRoots ?? [];
    const selected = this.resolveSelectedPaths(arg, selectedArg);
    const plan = renumberTocFromOne(roots);
    await this.applyPlan(plan, selected);
  }

  /** 工具栏「定位」：编辑器聚焦时按当前光标行定位所属 TOC 节点。 */
  async locateAtCursor(): Promise<void> {
    const ed = vscode.window.activeTextEditor;
    if (!ed || ed.document.uri.scheme !== 'file') {
      this.showLocateMessage('当前没有激活的文本编辑器');
      return;
    }
    await this.locateInEditor(ed, ed.selection.active.line + 1, '光标');
  }

  /** 工具栏「定位」：未在编辑器内编辑时，按当前激活文件可视区域顶部定位对应 TOC 节点。 */
  async locateAtVisible(): Promise<void> {
    const ed = vscode.window.activeTextEditor;
    if (!ed || ed.document.uri.scheme !== 'file') {
      this.showLocateMessage('当前没有激活的文本编辑器');
      return;
    }
    const topLine = ed.visibleRanges.length ? ed.visibleRanges[0].start.line + 1 : ed.selection.active.line + 1;
    await this.locateInEditor(ed, topLine, '可视位置');
  }

  private async locateInEditor(editor: vscode.TextEditor, line: number, mode: string): Promise<void> {
    await this.ready();
    const rel = this.relativePathFor(editor.document);
    const hit = locateTocNode(this.treeRoots ?? [], rel, line);
    if (!hit) {
      this.showLocateMessage(`当前文件没有可定位的 TOC 节点（${rel}）`);
      return;
    }
    const item = this.findLocateItem(hit);
    if (!item) {
      this.showLocateMessage(`找不到 TOC 节点 ${hit.path}`);
      return;
    }
    try {
      await this.view?.reveal(item, { select: true, focus: false });
    } catch (e) {
      this.log.appendLine(`[TOC] 定位 reveal 失败: ${String((e as Error)?.message ?? e)}`);
    }
    this.log.appendLine(
      `[TOC] 定位（${mode}）${rel}:${line} -> ${hit.path} ${hit.title}（定义 ${hit.file}:${hit.line}）`,
    );
  }

  private showLocateMessage(message: string): void {
    this.log.appendLine(`[TOC] 定位失败：${message}`);
    vscode.window.setStatusBarMessage(`My VS Code：${message}`, 3000);
  }

  private findLocateItem(hit: TocLocateResult): TocItem | undefined {
    const stack = [...(this.treeRoots ?? [])];
    while (stack.length) {
      const n = stack.pop() as TocNode;
      if (n.path === hit.path) {
        if (hit.occurrenceIndex > 0) {
          const occ = n.occurrences?.[hit.occurrenceIndex];
          if (occ) {
            return new TocItem(n, this.uris.get(occ.file) ?? this.fallbackUri(occ.file), occ);
          }
        }
        return new TocItem(n, n.file ? this.uris.get(n.file) ?? this.fallbackUri(n.file) : undefined);
      }
      stack.push(...n.children);
    }
    return undefined;
  }

  /**
   * 右键「改序号…」：只改目标节点当前层级的末段序号（支持 0 和负数），同层其它节点与空号不动；
   * 后代前缀与所有定义/跳转链接同步改写；目标序号被同级节点占用时拒绝。
   */
  async setNumber(arg?: unknown, selectedArg?: unknown): Promise<void> {
    await this.ready();
    const roots = this.treeRoots ?? [];
    const isItem = (x: unknown): x is TocItem => x instanceof TocItem && x.occurrence === undefined;
    let target: TocItem | undefined;
    if (isItem(arg)) {
      target = arg;
    } else {
      const selected = this.resolveSelectedPaths(arg, selectedArg);
      if (selected.length === 1) {
        target = this.findItem(selected[0]);
      }
    }
    if (!target) {
      vscode.window.setStatusBarMessage('My VS Code：请选择一个要改序号的 TOC 节点', 2500);
      return;
    }
    const path = target.node.path;
    const ctx = this.findTocNodeContext(path);
    if (!ctx) {
      return;
    }
    const current = path.split('.').pop() ?? '';
    const parseInput = (raw: string | undefined): { num?: number; error?: string } => {
      let text = (raw ?? '').trim();
      const cut = path.lastIndexOf('.');
      if (cut >= 0) {
        const parentPrefix = path.slice(0, cut + 1);
        if (text.startsWith(parentPrefix)) {
          text = text.slice(parentPrefix.length);
        }
      }
      if (!/^-?\d+$/.test(text)) {
        return { error: '请输入整数（支持 0 和负数）' };
      }
      const num = Number(text);
      if (!Number.isInteger(num) || num < -2147483648 || num > 2147483647) {
        return { error: '序号超出整数范围' };
      }
      const conflict = ctx.siblings.find((s) => {
        if (s.path === path) {
          return false;
        }
        return Number(s.path.split('.').pop()) === num;
      });
      if (conflict) {
        return { error: `序号 ${num} 已被同级节点「${conflict.title}」占用` };
      }
      return { num };
    };
    const input = await vscode.window.showInputBox({
      title: '修改节点序号',
      prompt: `输入「${target.node.title}」的新同级序号（当前 ${current}；支持 0 和负数，也可填完整位置号；子节点前缀与跳转链接同步改写）`,
      value: current,
      validateInput: (v) => parseInput(v).error,
    });
    if (input === undefined) {
      return;
    }
    const parsed = parseInput(input);
    if (parsed.num === undefined) {
      return;
    }
    const plan = editTocSetNumber(roots, path, parsed.num);
    await this.applyPlan(plan, [path]);
  }

  /** 右键「下移并空出序号…」：输入 N 后把节点及后续同级节点（含后代）序号整体下移 N，中间空出 N 个空号。 */
  async shiftDown(arg?: unknown, selectedArg?: unknown): Promise<void> {
    await this.ready();
    const roots = this.treeRoots ?? [];
    let target: string | undefined;
    if (arg instanceof TocItem) {
      if (arg.occurrence) {
        return;
      }
      target = arg.node.path;
    } else {
      target = this.resolveSelectedPaths(arg, selectedArg)[0];
    }
    if (!target) {
      vscode.window.setStatusBarMessage('My VS Code：请先选择要下移的 TOC 节点', 2500);
      return;
    }
    const input = await vscode.window.showInputBox({
      title: '下移并空出序号',
      prompt: '往下移几个序号（中间空出同样数量的空号），后面的同级节点及其后代也会同步改序号',
      value: '1',
      validateInput: (v) => {
        const t = (v ?? '').trim();
        if (!/^\d+$/.test(t) || Number(t) < 1) {
          return '请输入大于 0 的整数';
        }
        return undefined;
      },
    });
    if (input === undefined) {
      return;
    }
    const gap = Number(input.trim());
    const plan = editTocShiftDown(roots, target, gap);
    await this.applyPlan(plan, [target]);
  }

  handleDrag(source: readonly TocItem[], dataTransfer: vscode.DataTransfer): void {
    const editable = source.filter((s) => !s.occurrence);
    if (!editable.length) {
      return;
    }
    dataTransfer.set(TOC_MIME, new vscode.DataTransferItem(editable.map((s) => s.node.path)));
  }

  async handleDrop(target: TocItem | undefined, dataTransfer: vscode.DataTransfer): Promise<void> {
    if (target?.occurrence) {
      return;
    }
    const item = dataTransfer.get(TOC_MIME);
    const raw = item?.value;
    let paths: string[] = [];
    if (Array.isArray(raw)) {
      paths = raw.filter((x): x is string => typeof x === 'string');
    } else if (typeof raw === 'string') {
      try {
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed)) {
          paths = parsed.filter((x): x is string => typeof x === 'string');
        }
      } catch {
        // 非本扩展拖拽的数据，忽略
      }
    }
    if (!paths.length) {
      return;
    }
    await this.ready();
    const roots = this.treeRoots ?? [];
    const plan = target ? editTocDropOn(roots, paths, target.node.path) : editTocMoveToRoot(roots, paths);
    await this.applyPlan(plan, paths);
  }

  private resolveSelectedPaths(arg: unknown, selectedArg: unknown): string[] {
    // 「同位置」重复项只用于展示/跳转，不能参与缩进或拖拽
    const isItem = (x: unknown): x is TocItem => x instanceof TocItem && x.occurrence === undefined;
    let items: TocItem[] = [];
    if (Array.isArray(selectedArg)) {
      items = selectedArg.filter(isItem);
    }
    if (!items.length && this.view?.selection?.length) {
      items = [...this.view.selection].filter(isItem);
    }
    if (!items.length && isItem(arg)) {
      items = [arg];
    }
    if (isItem(arg) && items.length > 1 && !items.some((x) => x.node.path === arg.node.path)) {
      items = [arg];
    }
    return [...new Set(items.map((x) => x.node.path))];
  }

  /** 应用 core 生成的结构调整计划：按旧→新序号映射改写标记文本，再更新树并保持选中。 */
  private async applyPlan(plan: TocEditPlan, selectedOldPaths: string[]): Promise<void> {
    if (!plan.changed) {
      if (plan.message) {
        this.log.appendLine(`[TOC] ${plan.message}`);
        vscode.window.setStatusBarMessage(`My VS Code：${plan.message}`, 2500);
      }
      return;
    }
    const openTexts = new Map<string, string>();
    for (const doc of vscode.workspace.textDocuments) {
      if (doc.uri.scheme === 'file') {
        openTexts.set(doc.uri.toString(), doc.getText());
      }
    }
    const urisSnapshot = new Map(this.uris);
    const workspaceEdit = new vscode.WorkspaceEdit();
    let editCount = 0;
    const touched = new Set<string>();
    this.applying = true;
    let ok = false;
    try {
      for (const [rel, uri] of urisSnapshot) {
        let text = openTexts.get(uri.toString());
        if (text === undefined) {
          try {
            const bytes = await vscode.workspace.fs.readFile(uri);
            text = Buffer.from(bytes).toString('utf8');
          } catch {
            continue;
          }
        }
        if (!text.includes('toc:')) {
          continue;
        }
        const edits = computeTocTextEditsForFile(text, rel, plan.changes);
        for (const e of edits) {
          workspaceEdit.replace(
            uri,
            new vscode.Range(e.line - 1, e.startColumn, e.line - 1, e.endColumn),
            e.newText,
          );
          editCount++;
          touched.add(rel);
        }
      }
      if (editCount === 0) {
        const msg = 'My VS Code：没有找到可改写的 toc 标记（请刷新后重试）';
        this.log.appendLine(`[TOC] ${msg}`);
        vscode.window.setStatusBarMessage(msg, 3000);
        return;
      }
      ok = await vscode.workspace.applyEdit(workspaceEdit);
    } finally {
      this.applying = false;
    }
    if (!ok) {
      void vscode.window.showErrorMessage('My VS Code：改写 TOC 标记失败');
      this.flushPendingRefresh();
      return;
    }
    const mapping = new Map<string, string>();
    for (const c of plan.changes) {
      mapping.set(c.oldPath, c.newPath);
    }
    const newSelection = selectedOldPaths
      .map((p) => mapping.get(p))
      .filter((x): x is string => x !== undefined);
    this.treeRoots = plan.roots;
    this._onDidChange.fire();
    this.log.appendLine(
      `[TOC] 结构已调整，改写 ${editCount} 处标记（${[...touched].join(', ')}）；新选中 [${newSelection.join(', ')}]`,
    );
    if (newSelection.length === 1 && this.view) {
      const targetPath = newSelection[0];
      setTimeout(() => {
        const item = this.findItem(targetPath);
        if (item) {
          void this.view?.reveal(item, { select: true, focus: false });
        }
      }, 80);
    }
    this.flushPendingRefresh();
  }

  private findTocNodeContext(path: string): { node: TocNode; siblings: TocNode[] } | undefined {
    const walk = (nodes: TocNode[]): { node: TocNode; siblings: TocNode[] } | undefined => {
      for (const n of nodes) {
        if (n.path === path) {
          return { node: n, siblings: nodes };
        }
        const hit = walk(n.children);
        if (hit) {
          return hit;
        }
      }
      return undefined;
    };
    return walk(this.treeRoots ?? []);
  }

  private findItem(targetPath: string): TocItem | undefined {
    const stack = [...(this.treeRoots ?? [])];
    while (stack.length) {
      const n = stack.pop() as TocNode;
      if (n.path === targetPath) {
        return new TocItem(n, n.file ? this.uris.get(n.file) : undefined);
      }
      stack.push(...n.children);
    }
    return undefined;
  }

  /** 扫描缓存之后文件被改名/移动时兜底：按工作区文件夹逐个拼路径。 */
  private fallbackUri(file: string): vscode.Uri | undefined {
    const folders = vscode.workspace.workspaceFolders ?? [];
    for (const f of folders) {
      const parts = file.split('/');
      const rest = folders.length > 1 && parts[0] === f.name ? parts.slice(1) : parts;
      const uri = vscode.Uri.joinPath(f.uri, ...rest);
      if (uri.scheme === 'file') {
        return uri;
      }
    }
    return undefined;
  }
}

/** 代码注释里的跳转链接 `[节点名](toc:2.3)`：Ctrl+Click 直接跳到定义所在文件对应行。 */
export class TocDocumentLinkProvider implements vscode.DocumentLinkProvider, vscode.Disposable {
  private static readonly LINK_RE = /\[[^\[\]\r\n]+\]\(\s*toc:(-?\d+(?:\.-?\d+)*)\s*\)/g;

  constructor(private readonly toc: TocProvider) {}

  dispose(): void {}

  async provideDocumentLinks(
    document: vscode.TextDocument,
    token: vscode.CancellationToken,
  ): Promise<vscode.DocumentLink[]> {
    // Markdown 走自带链接能力；这里负责代码注释（Python/Java/JS/Go 等）里的跳转链接
    if (document.languageId === 'markdown' || /\.(md|markdown|mdx)$/i.test(document.uri.path)) {
      return [];
    }
    const text = document.getText();
    if (!text.includes('toc:')) {
      return [];
    }
    await this.toc.ready();
    if (token.isCancellationRequested) {
      return [];
    }
    const links: vscode.DocumentLink[] = [];
    const re = TocDocumentLinkProvider.LINK_RE;
    re.lastIndex = 0;
    let m: RegExpExecArray | null;
    while ((m = re.exec(text)) !== null) {
      // Markdown 图片语法 `![alt](toc:1)` 不算跳转链接
      if (m.index > 0 && text[m.index - 1] === '!') {
        continue;
      }
      const tocPath = normalizeTocPath(m[1]);
      const target = this.toc.resolveDefinition(tocPath);
      if (!target) {
        continue;
      }
      const start = document.positionAt(m.index);
      const end = document.positionAt(m.index + m[0].length);
      const args = encodeURIComponent(JSON.stringify([target.file, target.line, false]));
      const link = new vscode.DocumentLink(
        new vscode.Range(start, end),
        vscode.Uri.parse(`command:myVscode.tocOpen?${args}`),
      );
      link.tooltip = `跳到 TOC ${tocPath}：${target.file}:${target.line}`;
      links.push(link);
    }
    return links;
  }
}

type TocCompletionMode = 'jump' | 'link' | 'def';

interface TocCompletionContext {
  mode: TocCompletionMode;
  partial: string;
  /** 行内替换起始列（0-based）：jump 从 `[` 起、def 从 `(` 起、link 从目标前缀起。 */
  replaceStart: number;
}

/** 与 PyCharm 一致：`[toc:2.3` 补完整跳转链接，`[文字](toc:2.3` 只补目标，`(toc:2.3` 补完整定义。 */
function detectTocCompletion(
  document: vscode.TextDocument,
  position: vscode.Position,
): TocCompletionContext | undefined {
  const before = document.lineAt(position.line).text.slice(0, position.character);
  let m = /(?<!!)\[[^\[\]\r\n]+\]\(toc:([-0-9.]*)$/.exec(before);
  if (m) {
    return { mode: 'link', partial: m[1], replaceStart: m.index + m[0].length - m[1].length };
  }
  m = /(?<!!)\[toc:([-0-9.]*)$/.exec(before);
  if (m) {
    return { mode: 'jump', partial: m[1], replaceStart: m.index };
  }
  m = /(?<!\]\()\(toc:([-0-9.]*)$/.exec(before);
  if (m) {
    return { mode: 'def', partial: m[1], replaceStart: m.index };
  }
  return undefined;
}

/** 刚输入的冒号是否正好是 `(toc:` / `[toc:` / `[文字](toc:` 的那个冒号；用于只在这些场景主动触发补全。 */
export function isTocColonTrigger(document: vscode.TextDocument, position: vscode.Position): boolean {
  if (position.character <= 0) {
    return false;
  }
  const line = document.lineAt(position.line).text;
  if (line[position.character - 1] !== ':') {
    return false;
  }
  const ctx = detectTocCompletion(document, position);
  return !!ctx && ctx.partial === '';
}

/** TOC 输入补全：候选来自工作区已有定义 + 当前文档实时定义，输入序号自动过滤。 */
export class TocCompletionProvider implements vscode.CompletionItemProvider {
  constructor(private readonly toc: TocProvider) {}

  async provideCompletionItems(
    document: vscode.TextDocument,
    position: vscode.Position,
    token: vscode.CancellationToken,
  ): Promise<vscode.CompletionItem[]> {
    const ctx = detectTocCompletion(document, position);
    if (!ctx) {
      return [];
    }
    const entries = await this.toc.completionEntriesFor(document);
    if (token.isCancellationRequested) {
      return [];
    }
    const matched = entries.filter((e) => !ctx.partial || e.path.startsWith(ctx.partial));
    matched.sort(
      (a, b) =>
        compareTocPaths(a.path, b.path) ||
        a.title.localeCompare(b.title) ||
        a.file.localeCompare(b.file) ||
        a.line - b.line,
    );
    const range = new vscode.Range(new vscode.Position(position.line, ctx.replaceStart), position);
    const items: vscode.CompletionItem[] = [];
    const seen = new Set<string>();
    for (let i = 0; i < matched.length; i++) {
      const e = matched[i];
      let label: string;
      let insertText: string;
      let filterText: string;
      let detail: string;
      if (ctx.mode === 'link') {
        label = `${e.path} ${e.title}`;
        insertText = e.path;
        filterText = `${e.path} ${e.title}`;
        detail = `跳转 · ${e.file}:${e.line}`;
      } else if (ctx.mode === 'jump') {
        label = `[${e.title}](toc:${e.path})`;
        insertText = label;
        filterText = `[toc:${e.path} ${e.title}`;
        detail = `跳转 · ${e.file}:${e.line}`;
      } else {
        label = `(toc:${e.path}:${e.title})`;
        insertText = label;
        filterText = `(toc:${e.path} ${e.title}`;
        detail = `定义 · ${e.file}:${e.line}`;
      }
      if (!seen.add(insertText)) {
        continue;
      }
      const item = new vscode.CompletionItem(label, vscode.CompletionItemKind.Reference);
      item.insertText = insertText;
      item.range = range;
      item.filterText = filterText;
      item.detail = detail;
      item.sortText = `${String(i).padStart(6, '0')} ${e.title}`;
      items.push(item);
    }
    return items;
  }
}

/** 重复定义诊断：同一位置号在项目内出现多处时，在每处定义上显示 Warning。 */
export class TocDiagnostics implements vscode.Disposable {
  private readonly collection = vscode.languages.createDiagnosticCollection('myVscode.toc');

  constructor(private readonly toc: TocProvider) {}

  dispose(): void {
    this.collection.dispose();
  }

  removeDocument(document: vscode.TextDocument): void {
    this.collection.delete(document.uri);
  }

  async updateDocument(document: vscode.TextDocument): Promise<void> {
    if (document.uri.scheme !== 'file') {
      return;
    }
    const text = document.getText();
    if (!text.includes('(toc:')) {
      this.collection.delete(document.uri);
      return;
    }
    const rel = this.toc.relativePathFor(document);
    const spans = scanTocDefinitionSpans(text, rel);
    if (!spans.length) {
      this.collection.delete(document.uri);
      return;
    }
    const occurrences = await this.toc.occurrencesFor(document);
    const diags: vscode.Diagnostic[] = [];
    for (const sp of spans) {
      const list = occurrences.get(sp.path);
      if (!list || list.length < 2) {
        continue;
      }
      const line = Math.max(0, sp.line - 1);
      const range = new vscode.Range(line, sp.startColumn, line, sp.endColumn);
      const shown = list.slice(0, 8).map((o) => `${o.file}:${o.line}  ${o.title}`).join('\n');
      const more = list.length > 8 ? `\n… 共 ${list.length} 处` : '';
      const message = `TOC 位置 [${sp.path}] 重复定义（${list.length} 处）\n${shown}${more}`;
      const d = new vscode.Diagnostic(range, message, vscode.DiagnosticSeverity.Warning);
      d.source = 'My VS Code TOC';
      diags.push(d);
    }
    this.collection.set(document.uri, diags);
  }

  async updateAllOpen(): Promise<void> {
    const docs = vscode.workspace.textDocuments.filter((d) => d.uri.scheme === 'file');
    await Promise.all(docs.map((d) => this.updateDocument(d)));
  }
}

function compareTocPaths(a: string, b: string): number {
  const sa = a.split('.').map((s) => Number(s));
  const sb = b.split('.').map((s) => Number(s));
  const n = Math.min(sa.length, sb.length);
  for (let i = 0; i < n; i++) {
    if (sa[i] !== sb[i]) {
      return sa[i] - sb[i];
    }
  }
  return sa.length - sb.length;
}

function normalizeTocPath(raw: string): string {
  return raw
    .split('.')
    .map((s) => String(Number(s)))
    .join('.');
}

/** 相对工作区根目录的 POSIX 路径；多根工作区加 `<文件夹名>/` 前缀区分。 */
function relPathOf(uri: vscode.Uri, folders: readonly vscode.WorkspaceFolder[]): string | undefined {
  for (const f of folders) {
    const rel = path.relative(f.uri.fsPath, uri.fsPath);
    if (rel && !rel.startsWith('..') && !path.isAbsolute(rel)) {
      const p = rel.replace(/\\/g, '/');
      return folders.length > 1 ? `${f.name}/${p}` : p;
    }
  }
  return undefined;
}

function hasNulByte(bytes: Uint8Array): boolean {
  const n = Math.min(bytes.length, 8192);
  for (let i = 0; i < n; i++) {
    if (bytes[i] === 0) {
      return true;
    }
  }
  return false;
}