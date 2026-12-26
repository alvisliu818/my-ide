import * as vscode from 'vscode';
import * as path from 'path';
import {
  findWikiPrefix,
  matchRelPath,
  parsePathQuery,
  parseWikiTarget,
  scanPythonSymbols,
  trailingWordLen,
} from './pure';

/** 补全扫描时排除的目录 */
const EXCLUDE_DIRS = new Set(['node_modules', '.git', '__pycache__', '.venv', 'venv', 'dist', 'out', 'tmp', '.vs', '.idea']);
const PY_EXTS = new Set(['.py', '.pyw', '.pyi']);
const MAX_DIRS = 800;
const MAX_FILES = 2000;
const MAX_SYMBOLS = 2500;
const MAX_LINES = 2000;
const MAX_DIR_FILES = 200;
const INDEX_CACHE_MS = 900;

type PathEntry = { rel: string; abs: string };
type SymEntry = { name: string; kind: string; line: number; rel: string; preview?: string };
type WorkspaceIndex = { dirs: PathEntry[]; files: PathEntry[]; symbols: SymEntry[] };

let indexCache:
  | { key: string; at: number; promise: Promise<WorkspaceIndex> }
  | undefined;

function invalidateIndex(): void {
  indexCache = undefined;
}

function isSupportedDocument(document: vscode.TextDocument): boolean {
  if (document.uri.scheme !== 'file') {
    return false;
  }
  if (document.languageId === 'python' || document.languageId === 'markdown' || document.languageId === 'mdx') {
    return true;
  }
  return /\.(py|pyw|pyi|md|markdown|mdx)$/i.test(document.uri.fsPath);
}

function lower(s: string): string {
  return (s ?? '').toLowerCase();
}

function baseName(p: string): string {
  const i = p.lastIndexOf('/');
  return i >= 0 ? p.slice(i + 1) : p;
}

function kindLabel(kind: string): string {
  if (kind === 'function') {
    return '函数';
  }
  if (kind === 'class') {
    return '类';
  }
  if (kind === 'variable') {
    return '变量';
  }
  if (kind === 'loop') {
    return '循环';
  }
  return kind;
}

function symbolKind(kind: string): vscode.CompletionItemKind {
  if (kind === 'function') {
    return vscode.CompletionItemKind.Function;
  }
  if (kind === 'class') {
    return vscode.CompletionItemKind.Class;
  }
  if (kind === 'variable') {
    return vscode.CompletionItemKind.Variable;
  }
  return vscode.CompletionItemKind.Text;
}

/** 混排排序：所有类型用同一套匹配分数，0 最靠前 */
function topRank(q: string, target: string, name: string): number {
  if (!q) {
    return 2;
  }
  const lt = lower(target);
  const ln = lower(name);
  if (ln.startsWith(q)) {
    return 0;
  }
  if (lt.startsWith(q)) {
    return 1;
  }
  if (lt.includes('/' + q)) {
    return 2;
  }
  if (ln.includes(q)) {
    return 3;
  }
  return 4;
}

function memberRank(q: string, name: string): number {
  if (!q) {
    return 2;
  }
  const ln = lower(name);
  if (ln.startsWith(q)) {
    return 0;
  }
  if (ln.includes(q)) {
    return 2;
  }
  return 4;
}

async function walkWorkspace(
  roots: string[],
  token: vscode.CancellationToken,
): Promise<{ dirs: PathEntry[]; files: PathEntry[] }> {
  const dirs: PathEntry[] = [];
  const files: PathEntry[] = [];
  let total = 0;

  const walk = async (abs: string, relPrefix: string): Promise<void> => {
    if (total >= MAX_DIRS + MAX_FILES || token.isCancellationRequested) {
      return;
    }
    let entries: [string, vscode.FileType][];
    try {
      entries = await vscode.workspace.fs.readDirectory(vscode.Uri.file(abs));
    } catch {
      return;
    }
    entries.sort((a, b) => a[0].localeCompare(b[0]));
    for (const [name, type] of entries) {
      if (total >= MAX_DIRS + MAX_FILES || token.isCancellationRequested) {
        return;
      }
      if (type & vscode.FileType.SymbolicLink) {
        continue;
      }
      const childAbs = path.join(abs, name);
      if (type & vscode.FileType.Directory) {
        if (EXCLUDE_DIRS.has(name)) {
          continue;
        }
        if (dirs.length >= MAX_DIRS) {
          continue;
        }
        const rel = `${relPrefix}${name}/`;
        dirs.push({ rel, abs: childAbs });
        total++;
        await walk(childAbs, rel);
      } else if (type & vscode.FileType.File) {
        if (files.length >= MAX_FILES) {
          continue;
        }
        const rel = `${relPrefix}${name}`;
        files.push({ rel, abs: childAbs });
        total++;
      }
    }
  };

  for (const root of roots) {
    if (total >= MAX_DIRS + MAX_FILES || token.isCancellationRequested) {
      break;
    }
    await walk(root, '');
  }
  return { dirs, files };
}

async function readText(abs: string): Promise<string> {
  try {
    const bytes = await vscode.workspace.fs.readFile(vscode.Uri.file(abs));
    return Buffer.from(bytes).toString('utf8');
  } catch {
    return '';
  }
}

async function collectSymbols(files: PathEntry[], token: vscode.CancellationToken): Promise<SymEntry[]> {
  const pyFiles = files.filter((f) => PY_EXTS.has(path.extname(f.rel).toLowerCase())).slice(0, 500);
  const out: SymEntry[] = [];
  const seen = new Set<string>();
  const CHUNK = 20;
  for (let i = 0; i < pyFiles.length && out.length < MAX_SYMBOLS && !token.isCancellationRequested; i += CHUNK) {
    const batch = pyFiles.slice(i, i + CHUNK);
    const texts = await Promise.all(batch.map((f) => readText(f.abs)));
    for (let j = 0; j < batch.length && out.length < MAX_SYMBOLS; j++) {
      const f = batch[j];
      const symbols = scanPythonSymbols(texts[j]) as SymEntry[];
      for (const s of symbols) {
        const target = `${f.rel}:${s.name}`;
        if (seen.has(target)) {
          continue;
        }
        seen.add(target);
        out.push({ name: s.name, kind: s.kind, line: s.line, rel: f.rel, preview: s.preview });
        if (out.length >= MAX_SYMBOLS) {
          break;
        }
      }
    }
  }
  return out;
}

async function getWorkspaceIndex(
  document: vscode.TextDocument,
  token: vscode.CancellationToken,
): Promise<WorkspaceIndex> {
  const folders = vscode.workspace.workspaceFolders ?? [];
  const roots = folders.length > 0 ? folders.map((f) => f.uri.fsPath) : [path.dirname(document.uri.fsPath)];
  const key = roots.join('|');
  const now = Date.now();
  if (indexCache && indexCache.key === key && now - indexCache.at < INDEX_CACHE_MS) {
    return indexCache.promise;
  }
  const promise = (async (): Promise<WorkspaceIndex> => {
    const { dirs, files } = await walkWorkspace(roots, token);
    const symbols = await collectSymbols(files, token);
    return { dirs, files, symbols };
  })();
  indexCache = { key, at: now, promise };
  return promise;
}


async function resolveTargetPath(
  document: vscode.TextDocument,
  pathPart: string,
): Promise<{ abs: string; isDir: boolean } | null> {
  const p = (pathPart ?? '').trim().replace(/\\/g, '/');
  if (!p) {
    return null;
  }
  const candidates: string[] = [];
  if (p.startsWith('./') || p.startsWith('../') || p === '.' || p === '..') {
    candidates.push(path.resolve(path.dirname(document.uri.fsPath), p));
  } else {
    const folders = vscode.workspace.workspaceFolders ?? [];
    if (folders.length === 0) {
      candidates.push(path.resolve(path.dirname(document.uri.fsPath), p));
    } else {
      for (const f of folders) {
        const abs = path.resolve(f.uri.fsPath, p);
        if (abs === f.uri.fsPath || abs.startsWith(f.uri.fsPath + path.sep)) {
          candidates.push(abs);
        }
      }
    }
  }
  for (const abs of candidates) {
    try {
      const st = await vscode.workspace.fs.stat(vscode.Uri.file(abs));
      if ((st.type & vscode.FileType.File) !== 0) {
        return { abs, isDir: false };
      }
      if ((st.type & vscode.FileType.Directory) !== 0) {
        return { abs, isDir: true };
      }
    } catch {
      // 继续尝试下一个候选
    }
  }
  return null;
}

function dirLinkPrefix(pathPart: string): string {
  const p = (pathPart ?? '').trim().replace(/\\/g, '/');
  if (!p || p === '.') {
    return './';
  }
  if (p === '..') {
    return '../';
  }
  return p.endsWith('/') ? p : `${p}/`;
}

/** 递归收集目录下的 Python 文件（排除常见构建/环境目录，按路径排序）。 */
async function walkPythonFiles(
  root: string,
  token: vscode.CancellationToken,
): Promise<string[]> {
  const out: string[] = [];
  const queue: string[] = [root];
  while (queue.length > 0 && out.length < MAX_DIR_FILES && !token.isCancellationRequested) {
    const dir = queue.shift()!;
    let entries: [string, vscode.FileType][];
    try {
      entries = await vscode.workspace.fs.readDirectory(vscode.Uri.file(dir));
    } catch {
      continue;
    }
    entries.sort((a, b) => a[0].localeCompare(b[0]));
    for (const [name, type] of entries) {
      if (type & vscode.FileType.SymbolicLink) {
        continue;
      }
      const abs = path.join(dir, name);
      if (type & vscode.FileType.Directory) {
        if (!EXCLUDE_DIRS.has(name)) {
          queue.push(abs);
        }
      } else if (type & vscode.FileType.File) {
        if (PY_EXTS.has(path.extname(name).toLowerCase())) {
          out.push(abs);
          if (out.length >= MAX_DIR_FILES) {
            break;
          }
        }
      }
    }
  }
  return out.sort((a, b) => lower(a).localeCompare(lower(b)));
}

/** 目录路径的成员补全：递归列出目录下 Python 文件里的成员与行号，目标带相对路径。 */
async function directoryMemberItems(
  dirAbs: string,
  pathPart: string,
  memberPart: string,
  replaceRange: vscode.Range,
  typedQuery: string,
  token: vscode.CancellationToken,
): Promise<vscode.CompletionItem[]> {
  const absFiles = await walkPythonFiles(dirAbs, token);
  const prefix = dirLinkPrefix(pathPart);
  const mq = lower(memberPart);
  const items: vscode.CompletionItem[] = [];
  const seen = new Set<string>();
  const files: { rel: string; text: string }[] = [];
  for (const abs of absFiles) {
    if (token.isCancellationRequested) {
      break;
    }
    const rel = path.relative(dirAbs, abs).split(path.sep).join('/');
    files.push({ rel, text: await readText(abs) });
  }

  let symbolCount = 0;
  for (const f of files) {
    if (symbolCount >= MAX_SYMBOLS || token.isCancellationRequested) {
      break;
    }
    const fileLink = `${prefix}${f.rel}`;
    const symbols = scanPythonSymbols(f.text) as SymEntry[];
    for (const s of symbols) {
      if (symbolCount >= MAX_SYMBOLS) {
        break;
      }
      const preview = s.preview ?? '';
      const isLoop = s.kind === 'loop';
      if (
        mq &&
        !lower(s.name).includes(mq) &&
        !(isLoop && lower(preview).includes(mq)) &&
        !lower(f.rel).includes(mq)
      ) {
        continue;
      }
      const target = `${fileLink}:${s.name}`;
      if (seen.has(target)) {
        continue;
      }
      seen.add(target);
      symbolCount++;
      const rank = memberRank(mq, s.name);
      const detail = `${kindLabel(s.kind)} · ${fileLink} · 行 ${s.line}${isLoop && preview ? ` · ${preview}` : ''}`;
      items.push(
        makeItem(
          target,
          replaceRange,
          symbolKind(s.kind),
          detail,
          `${rank}${target.toLowerCase()}`,
          undefined,
          typedQuery,
        ),
      );
    }
  }

  let totalLines = 0;
  const allLines = files.map((f) => f.text.split('\n'));
  const maxLineCount = allLines.reduce((m, lines) => Math.max(m, lines.length), 0);
  // 按行号轮询所有文件：先每个文件第 1 行、再第 2 行……保证每个文件的行号都能出现
  outer: for (let li = 0; li < maxLineCount && totalLines < MAX_LINES; li++) {
    for (let fi = 0; fi < files.length; fi++) {
      const lines = allLines[fi];
      if (li >= lines.length) {
        continue;
      }
      if (token.isCancellationRequested) {
        break outer;
      }
      const rel = files[fi].rel;
      const fileLink = `${prefix}${rel}`;
      const no = li + 1;
      const preview = lines[li].trim().replace(/\t/g, ' ');
      const clipped = preview.length > 90 ? preview.slice(0, 90) + '…' : preview;
      const noText = String(no);
      if (mq && !noText.includes(mq) && !lower(clipped).includes(mq) && !lower(rel).includes(mq)) {
        continue;
      }
      const target = `${fileLink}:${noText}`;
      if (seen.has(target)) {
        continue;
      }
      seen.add(target);
      totalLines++;
      const rank = mq ? (noText.startsWith(mq) ? 0 : noText.includes(mq) ? 2 : 4) : 4;
      items.push(
        makeItem(
          target,
          replaceRange,
          vscode.CompletionItemKind.Text,
          `行 ${no} · ${fileLink}${clipped ? ` · ${clipped}` : ''}`,
          `${rank}${target.toLowerCase()}`,
          undefined,
          typedQuery,
        ),
      );
      if (totalLines >= MAX_LINES) {
        break outer;
      }
    }
  }
  return items;
}

function makeItem(
  target: string,
  range: vscode.Range,
  kind: vscode.CompletionItemKind,
  detail: string,
  sortText: string,
  command?: vscode.Command,
  filterText?: string,
): vscode.CompletionItem {
  const item = new vscode.CompletionItem(target, kind);
  item.insertText = target;
  item.filterText = filterText ?? target;
  item.range = range;
  item.detail = detail;
  item.sortText = sortText;
  if (command) {
    item.command = command;
  }
  return item;
}

/** 文件内成员补全：混排函数、类、变量、行号，插入 `路径:成员`；目录则递归汇总目录内 Python 文件 */
async function memberItems(
  document: vscode.TextDocument,
  pathPart: string,
  memberPart: string,
  replaceRange: vscode.Range,
  typedQuery: string,
  token: vscode.CancellationToken,
): Promise<vscode.CompletionItem[]> {
  const target = await resolveTargetPath(document, pathPart);
  if (!target) {
    return [];
  }
  if (target.isDir) {
    return directoryMemberItems(target.abs, pathPart, memberPart, replaceRange, typedQuery, token);
  }
  const abs = target.abs;
  const text = await readText(abs);
  const mq = lower(memberPart);
  const items: vscode.CompletionItem[] = [];
  const seen = new Set<string>();
  if (PY_EXTS.has(path.extname(abs).toLowerCase())) {
    const symbols = scanPythonSymbols(text) as SymEntry[];
    for (const s of symbols) {
      if (token.isCancellationRequested) {
        return items;
      }
      const preview = s.preview ?? '';
      const isLoop = s.kind === 'loop';
      if (mq && !lower(s.name).includes(mq) && !(isLoop && lower(preview).includes(mq))) {
        continue;
      }
      const target = `${pathPart}:${s.name}`;
      if (seen.has(target)) {
        continue;
      }
      seen.add(target);
      const rank = memberRank(mq, s.name);
      const detail = `${kindLabel(s.kind)} · 行 ${s.line}${isLoop && preview ? ` · ${preview}` : ''}`;
      items.push(
        makeItem(
          target,
          replaceRange,
          symbolKind(s.kind),
          detail,
          `${rank}${target.toLowerCase()}`,
          undefined,
          isLoop && preview ? `${target} ${preview}` : target,
        ),
      );
    }
  }
  const lines = text.split('\n');
  const max = Math.min(lines.length, MAX_LINES);
  for (let i = 0; i < max; i++) {
    if (token.isCancellationRequested) {
      break;
    }
    const no = i + 1;
    const preview = lines[i].trim().replace(/\t/g, ' ');
    const clipped = preview.length > 90 ? preview.slice(0, 90) + '…' : preview;
    const noText = String(no);
    if (mq && !noText.includes(mq) && !lower(clipped).includes(mq)) {
      continue;
    }
    const target = `${pathPart}:${noText}`;
    if (seen.has(target)) {
      continue;
    }
    seen.add(target);
    const rank = mq ? (noText.startsWith(mq) ? 0 : noText.includes(mq) ? 2 : 4) : 4;
    items.push(
      makeItem(
        target,
        replaceRange,
        vscode.CompletionItemKind.Text,
        `行 ${no}${clipped ? ` · ${clipped}` : ''}`,
        `${rank}${target.toLowerCase()}`,
      ),
    );
  }
  return items;
}

/**
 * `[[` 混排补全：文件夹、文件、函数、类、变量、行号同一个列表；
 * `[[src/` 提示该路径下文件/文件夹；`[[src/app.py:` 提示该文件内成员与行号。
 */
export class WikiPathCompletionProvider implements vscode.CompletionItemProvider {
  async provideCompletionItems(
    document: vscode.TextDocument,
    position: vscode.Position,
    token: vscode.CancellationToken,
  ): Promise<vscode.CompletionItem[]> {
    if (!isSupportedDocument(document)) {
      return [];
    }
    const lineText = document.lineAt(position.line).text;
    const linePrefix = lineText.slice(0, position.character);
    const wiki = findWikiPrefix(linePrefix);
    if (!wiki) {
      return [];
    }

    const query = wiki.query;
    const rest = lineText.slice(position.character);
    const replaceRange = new vscode.Range(
      position.translate(0, -query.length),
      position.translate(0, trailingWordLen(rest)),
    );
    const target = parseWikiTarget(query);
    if (target.hasMember) {
      return memberItems(document, target.pathPart, target.memberPart, replaceRange, query, token);
    }

    // [[./ 、[[../ 、[[. 、[[.. 模式：以当前文件目录为基准的相对路径补全；
    // `.` 筛文件、多余 `/` 筛文件夹，冒号已在上面的成员模式中处理
    const pathQuery = parsePathQuery(query);
    if (pathQuery && pathQuery.relative) {
      let dir = path.dirname(document.uri.fsPath);
      for (const seg of pathQuery.dirPart.split('/')) {
        if (seg === '..') {
          dir = path.dirname(dir);
        }
      }
      return readDirItems(
        dir,
        pathQuery.dirPart,
        replaceRange,
        token,
        pathQuery.mode,
        pathQuery.filter,
        query,
      );
    }

    // 非相对路径的过滤写法：[[src/. 筛文件、[[src// 筛文件夹
    const workspaceFilter = pathQuery && !pathQuery.relative && pathQuery.mode !== 'mixed' ? pathQuery : null;
    const index = await getWorkspaceIndex(document, token);
    const q = lower(query);
    const filterQ = workspaceFilter ? lower(workspaceFilter.filter) : q;
    const prefix = workspaceFilter ? lower(workspaceFilter.dirPart) : '';
    const self = document.uri.fsPath;
    const items: vscode.CompletionItem[] = [];
    const seen = new Set<string>();
    const add = (item: vscode.CompletionItem, targetText: string): void => {
      if (seen.has(targetText)) {
        return;
      }
      seen.add(targetText);
      items.push(item);
    };

    if (!workspaceFilter || workspaceFilter.mode !== 'files') {
      for (const d of index.dirs) {
        if (token.isCancellationRequested) {
          return items;
        }
        if (workspaceFilter) {
          const relLower = lower(d.rel);
          if (!relLower.startsWith(prefix) || relLower === prefix) {
            continue;
          }
          if (filterQ && !relLower.includes(filterQ)) {
            continue;
          }
        } else if (q && !lower(d.rel).includes(q)) {
          continue;
        }
        const rank = topRank(filterQ, d.rel, baseName(d.rel.slice(0, -1)));
        add(
          makeItem(
            d.rel,
            replaceRange,
            vscode.CompletionItemKind.Folder,
            `文件夹 · ${d.abs}`,
            `${rank}${d.rel.toLowerCase()}`,
            { command: 'editor.action.triggerSuggest', title: '继续补全' },
            workspaceFilter ? query : undefined,
          ),
          d.rel,
        );
      }
    }
    if (!workspaceFilter || workspaceFilter.mode !== 'dirs') {
      for (const f of index.files) {
        if (token.isCancellationRequested) {
          return items;
        }
        if (f.abs === self) {
          continue;
        }
        if (workspaceFilter) {
          const relLower = lower(f.rel);
          if (!relLower.startsWith(prefix)) {
            continue;
          }
          if (filterQ && !relLower.includes(filterQ)) {
            continue;
          }
        } else if (q && !lower(f.rel).includes(q)) {
          continue;
        }
        const rank = topRank(filterQ, f.rel, baseName(f.rel));
        add(
          makeItem(
            f.rel,
            replaceRange,
            vscode.CompletionItemKind.File,
            `文件 · ${f.abs}`,
            `${rank}${f.rel.toLowerCase()}`,
            undefined,
            workspaceFilter ? query : undefined,
          ),
          f.rel,
        );
      }
    }
    if (workspaceFilter) {
      return items;
    }
    for (const s of index.symbols) {
      if (token.isCancellationRequested) {
        return items;
      }
      const targetText = `${s.rel}:${s.name}`;
      const preview = s.preview ?? '';
      const isLoop = s.kind === 'loop';
      if (q && !lower(targetText).includes(q) && !(isLoop && lower(preview).includes(q))) {
        continue;
      }
      const rank = topRank(q, targetText, s.name);
      const detail = `${kindLabel(s.kind)} · ${s.rel}:${s.line}${isLoop && preview ? ` · ${preview}` : ''}`;
      add(
        makeItem(
          targetText,
          replaceRange,
          symbolKind(s.kind),
          detail,
          `${rank}${targetText.toLowerCase()}`,
          undefined,
          isLoop && preview ? `${targetText} ${preview}` : targetText,
        ),
        targetText,
      );
    }
    return items;
  }
}

/** 列出 dir 下的条目生成补全项；insertText = 目录前缀 + 名称 + (目录加 /) */
async function readDirItems(
  dir: string,
  dirPart: string,
  range: vscode.Range,
  token: vscode.CancellationToken,
  mode: 'mixed' | 'files' | 'dirs' = 'mixed',
  filter = '',
  typedQuery = '',
): Promise<vscode.CompletionItem[]> {
  let entries: [string, vscode.FileType][];
  try {
    entries = await vscode.workspace.fs.readDirectory(vscode.Uri.file(dir));
  } catch {
    return [];
  }
  const prefix = dirPart.endsWith('/') ? dirPart : dirPart + '/';
  const fq = lower(filter);
  const filtered = mode === 'files' || mode === 'dirs';
  const items: vscode.CompletionItem[] = [];
  for (const [name, type] of entries) {
    if (token.isCancellationRequested) {
      return items;
    }
    if (type & vscode.FileType.SymbolicLink) {
      continue;
    }
    const isDir = (type & vscode.FileType.Directory) !== 0;
    if (mode === 'files' && isDir) {
      continue;
    }
    if (mode === 'dirs' && !isDir) {
      continue;
    }
    if (filtered && fq && !lower(name).includes(fq)) {
      continue;
    }
    const target = prefix + name + (isDir ? '/' : '');
    const item = new vscode.CompletionItem(target, isDir ? vscode.CompletionItemKind.Folder : vscode.CompletionItemKind.File);
    item.insertText = target;
    item.filterText = filtered && typedQuery ? typedQuery : target;
    item.range = range;
    item.detail = (isDir ? '文件夹 · ' : '文件 · ') + dir;
    // 目录排前面
    item.sortText = (isDir ? '0' : '1') + name.toLowerCase();
    if (isDir) {
      item.command = { command: 'editor.action.triggerSuggest', title: '继续补全' };
    }
    items.push(item);
  }
  return items;
}

/** 以当前文件所在目录为基准解析 ./ 与 ../，提示相对路径下的文件和子目录 */
export class RelativePathCompletionProvider implements vscode.CompletionItemProvider {
  async provideCompletionItems(
    document: vscode.TextDocument,
    position: vscode.Position,
    token: vscode.CancellationToken,
  ): Promise<vscode.CompletionItem[]> {
    if (!isSupportedDocument(document)) {
      return [];
    }
    const lineText = document.lineAt(position.line).text;
    const linePrefix = lineText.slice(0, position.character);
    const rel = matchRelPath(linePrefix);
    if (!rel) {
      return [];
    }

    const replaceRange = new vscode.Range(
      position.translate(0, -rel.typed.length),
      position.translate(0, trailingWordLen(lineText.slice(position.character))),
    );

    let dir = path.dirname(document.uri.fsPath);
    for (const seg of rel.dirPart.split('/')) {
      if (seg === '..') {
        dir = path.dirname(dir);
      }
    }
    return readDirItems(dir, rel.dirPart, replaceRange, token);
  }
}

export function registerPathCompletions(ctx: vscode.ExtensionContext): void {
  const filter = { scheme: 'file' } as const;
  ctx.subscriptions.push(
    // 冒号、`[` 都不在触发字符里：普通冒号/单个中括号不应弹出建议列表；`[[` 与 `[[路径:` 由下方 onDidChangeTextDocument 在上下文内 scheduleSuggest
    vscode.languages.registerCompletionItemProvider(filter, new WikiPathCompletionProvider(), '.', '/', '\\'),
    vscode.languages.registerCompletionItemProvider(filter, new RelativePathCompletionProvider(), '.', '/'),
  );

  // 打字/移入 [[…]]（或 ./…）上下文时主动触发 suggest：
  // 字符串/注释里 quickSuggestions 默认关闭、Esc 后不再自动弹出，都得自己补一刀
  let timer: NodeJS.Timeout | undefined;
  const scheduleSuggest = (ms: number) => {
    if (timer) {
      clearTimeout(timer);
    }
    timer = setTimeout(() => {
      void vscode.commands.executeCommand('editor.action.triggerSuggest');
    }, ms);
  };

  /** 光标是否处于补全上下文：[[ 未闭合，或行首 ./ 相对路径；且光标后无游离方括号 */
  const shouldTrigger = (doc: vscode.TextDocument, pos: vscode.Position): boolean => {
    if (!isSupportedDocument(doc)) {
      return false;
    }
    const line = doc.lineAt(pos.line).text;
    const before = line.slice(0, pos.character);
    const after = line.slice(pos.character);
    const inContext = findWikiPrefix(before) !== null || matchRelPath(before) !== null;
    return inContext && !/[[\]]/.test(after.replace(/\]\]\s*$/, ''));
  };

  ctx.subscriptions.push(
    // 光标移动（点击进入 [[]]、方向键）：延迟稍长，避免和触发字符打架
    vscode.window.onDidChangeTextEditorSelection((e) => {
      if (e.selections.length !== 1 || !e.selections[0].isEmpty) {
        return;
      }
      if (shouldTrigger(e.textEditor.document, e.selections[0].active)) {
        scheduleSuggest(150);
      }
    }),
    // 打字：只对短输入（触发符/普通按键）起作用，补全接受、粘贴、长替换不会误弹
    vscode.workspace.onDidChangeTextDocument((e) => {
      const ed = vscode.window.activeTextEditor;
      if (!ed || ed.document !== e.document) {
        return;
      }
      const ch = e.contentChanges[0];
      if (!ch || ch.text.length > 2 || ch.rangeLength > 2) {
        return;
      }
      const pos = new vscode.Position(ch.range.start.line, ch.range.start.character + ch.text.length);
      if (shouldTrigger(e.document, pos)) {
        scheduleSuggest(120);
      }
    }),
    vscode.workspace.onDidCreateFiles(() => invalidateIndex()),
    vscode.workspace.onDidDeleteFiles(() => invalidateIndex()),
    vscode.workspace.onDidRenameFiles(() => invalidateIndex()),
    vscode.workspace.onDidSaveTextDocument(() => invalidateIndex()),
    {
      dispose: () => {
        if (timer) {
          clearTimeout(timer);
        }
      },
    },
  );
}