// Kotlin Multiplatform core（core/src/commonMain）的 JS 产物类型声明。
// 运行时文件 core.js 由 adapters/vscode/scripts/build-core-js.mjs 生成，
// 内容 = kotlin/JS 产物中 local.autoclaw.core 命名空间的扁平导出。

export interface StatusEntry {
  /** index 状态位（X） */
  x: string;
  /** 工作树状态位（Y） */
  y: string;
  /** 相对工作树的 POSIX 路径（重命名/复制时为新路径） */
  path: string;
  /** 重命名/复制时的原路径 */
  origPath: string | null;
}

export interface ParsedStatus {
  branch: string | null;
  upstream: string | null;
  ahead: number | null;
  behind: number | null;
  entries: StatusEntry[];
}

export interface GroupedStatus {
  index: StatusEntry[];
  worktree: StatusEntry[];
  conflict: StatusEntry[];
}

export interface WrapperMatch {
  gitDir: string | null;
  workTree: string | null;
}

export interface WikiMatch {
  start: number;
  end: number;
  query: string;
}

export interface RelPathMatch {
  typed: string;
  dirPart: string;
}

export interface WikiTarget {
  pathPart: string;
  memberPart: string;
  hasMember: boolean;
  dirPart: string | null;
}

export interface WikiPathQuery {
  dirPart: string;
  mode: 'mixed' | 'files' | 'dirs';
  filter: string;
  relative: boolean;
}

export interface CodeSymbol {
  name: string;
  kind: string;
  line: number;
  preview: string;
}

export interface WikiLink {
  rawTarget: string;
  pathPart: string;
  memberPart: string;
  hasMember: boolean;
  start: number;
  end: number;
}

export interface GraphCommit {
  graph: string;
  id: string;
  parents: string[];
  shortId: string;
  author: string;
  time: number;
  subject: string;
}

export function normalizePath(p: string | null | undefined): string | null;
export function lower(s: string | null | undefined): string;

export function parseWrapperScript(text: string): WrapperMatch;
export function isWrapperScriptName(name: string | null | undefined): boolean;

export function parseStatus(zText: string): ParsedStatus;
export function splitGroups(entries: StatusEntry[]): GroupedStatus;
export function isConflict(x: string, y: string): boolean;

export function findWikiPrefix(before: string): WikiMatch | null;
export function matchRelPath(before: string): RelPathMatch | null;
export function relDirPart(q: string): string | null;
export function trailingWordLen(rest: string): number;
export function parseWikiTarget(query: string): WikiTarget;
export function parsePathQuery(query: string): WikiPathQuery | null;
export function scanWikiLinks(text: string): WikiLink[];
export function scanPythonSymbols(text: string): CodeSymbol[];

export function parseGraphLog(stdout: string): GraphCommit[];
export function relTime(sec: number): string;

export function defaultSameNameInput(fileName: string | null | undefined): string;
export function pickSameNameTarget(
  rawName: string | null | undefined,
  taken: string[],
  maxSeq: number,
): string | null;
export function defaultDataFileName(fileName: string | null | undefined): string;
export function pickDataFileTarget(
  fileName: string | null | undefined,
  taken: string[],
  maxSeq: number,
): string | null;
export function isValidCustomSuffix(suffix: string | null | undefined): boolean;
export function customRuleBaseName(
  fileName: string | null | undefined,
  suffix: string | null | undefined,
): string;
export function pickCustomRuleTarget(
  fileName: string | null | undefined,
  suffix: string | null | undefined,
  taken: string[],
  maxSeq: number,
): string | null;
export function renderCustomTemplate(
  template: string | null | undefined,
  sourceName: string | null | undefined,
  targetName: string | null | undefined,
): string;

export interface TocMarker {
  /** 规范化位置路径，如 "1.2" */
  path: string;
  title: string;
  file: string;
  /** 1-based 行号 */
  line: number;
}

export interface TocOccurrence {
  title: string;
  file: string;
  /** 1-based 行号 */
  line: number;
}

export interface TocDefinitionSpan {
  path: string;
  title: string;
  /** 1-based 行号 */
  line: number;
  /** 0-based 行内起始列（UTF-16） */
  startColumn: number;
  /** 0-based 行内结束列（不含） */
  endColumn: number;
}

export interface TocNode {
  path: string;
  title: string;
  /** 占位节点为 null */
  file: string | null;
  /** 1-based 行号；占位节点为 0 */
  line: number;
  placeholder: boolean;
  /** 同一位置号的重复标记数 */
  duplicates: number;
  /** 该位置号的全部标记（按 file、line 排序，第一条即主节点；占位节点为空） */
  occurrences: TocOccurrence[];
  children: TocNode[];
}

export function scanToc(text: string, file: string): TocMarker[];
/** 扫描全部 toc 定义并返回行内位置范围（Markdown/HTML 遵循与 scanToc 相同的可见性规则）。 */
export function scanTocDefinitionSpans(text: string, file: string): TocDefinitionSpan[];
export function buildTocTree(markers: TocMarker[]): TocNode[];

export interface TocPathChange {
  oldPath: string;
  newPath: string;
}

export interface TocEditPlan {
  changed: boolean;
  message: string;
  roots: TocNode[];
  changes: TocPathChange[];
}

export interface TocTextEdit {
  /** 1-based 行号 */
  line: number;
  /** 0-based 行内起始列（UTF-16） */
  startColumn: number;
  /** 0-based 行内结束列（不含） */
  endColumn: number;
  newText: string;
}

export function editTocIndent(roots: TocNode[], selected: string[]): TocEditPlan;
export function editTocOutdent(roots: TocNode[], selected: string[]): TocEditPlan;
export function editTocMoveBefore(roots: TocNode[], selected: string[], targetPath: string): TocEditPlan;
export function editTocMoveAfter(roots: TocNode[], selected: string[], targetPath: string): TocEditPlan;
export function editTocMoveInto(roots: TocNode[], selected: string[], targetPath: string): TocEditPlan;
export function editTocMoveToRoot(roots: TocNode[], selected: string[]): TocEditPlan;
/** 节点往下移 gap 个序号并空出 gap 个空号，后面的同级节点及双方后代同步改序号。 */
export function editTocShiftDown(roots: TocNode[], targetPath: string, gap: number): TocEditPlan;
/** 只改目标节点所在层级的末段序号（支持 0 与负数），后代前缀与链接同步改写；同级冲突时拒绝。 */
export function editTocSetNumber(roots: TocNode[], targetPath: string, newNumber: number): TocEditPlan;
export function editTocDropOn(roots: TocNode[], selected: string[], targetPath: string): TocEditPlan;
/** 整棵树从 1 开始按当前顺序逐层连续重新编号（不保留空号与负数）。 */
export function renumberTocFromOne(roots: TocNode[]): TocEditPlan;

export interface TocLocateResult {
  path: string;
  title: string;
  file: string;
  /** 1-based 行号 */
  line: number;
  /** 0 = 节点主定义；>0 = 该节点的「同位置」重复定义索引 */
  occurrenceIndex: number;
}

/** 定位指定文件内 line（1-based）所属的 TOC 节点：取 <= line 的最后一个定义，前面没有时取该文件第一个定义。 */
export function locateTocNode(roots: TocNode[], file: string, line: number): TocLocateResult | null;
export function computeTocTextEdits(text: string, changes: TocPathChange[]): TocTextEdit[];
/** 按文件类型过滤（Markdown 改 (toc:序号:标题) 定义与 ](toc:序号) 跳转目标；HTML/XML 只改注释内定义）后计算文本改写。 */
export function computeTocTextEditsForFile(text: string, file: string, changes: TocPathChange[]): TocTextEdit[];
