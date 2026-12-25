import * as vscode from 'vscode';
import * as fs from 'fs';
import * as path from 'path';
import { parseWikiTarget, scanPythonSymbols, scanWikiLinks } from './pure';

/** 与 PyCharm 端一致：扫描/部分路径匹配时排除的目录 */
const EXCLUDE_DIRS = new Set(['node_modules', '.git', '__pycache__', '.venv', 'venv', 'dist', 'out', 'tmp', '.vs', '.idea']);
const MAX_SCAN = 12000;
const CACHE_MS = 2000;

type Entry = { rel: string; relLower: string; abs: string; isDir: boolean };

let scanCache: { key: string; at: number; entries: Entry[] } | undefined;
let scanPending: { key: string; promise: Promise<Entry[]> } | undefined;

function normalizeRel(p: string): string {
  let s = p.replace(/\\/g, '/').trim();
  while (s.startsWith('/') && s.length > 1) {
    s = s.slice(1);
  }
  while (s.endsWith('/') && s.length > 1) {
    s = s.slice(0, -1);
  }
  return s;
}

async function statTarget(abs: string): Promise<{ abs: string; isDir: boolean } | undefined> {
  try {
    const st = await fs.promises.stat(abs);
    return { abs, isDir: st.isDirectory() };
  } catch {
    return undefined;
  }
}

function workspaceRoots(document: vscode.TextDocument): string[] {
  const roots = (vscode.workspace.workspaceFolders ?? [])
    .filter((f) => f.uri.scheme === 'file')
    .map((f) => f.uri.fsPath);
  if (roots.length) {
    return roots;
  }
  return [path.dirname(document.uri.fsPath)];
}

async function scanRoots(roots: string[]): Promise<Entry[]> {
  const key = roots.slice().sort().join('\u0000');
  if (scanCache && scanCache.key === key && Date.now() - scanCache.at < CACHE_MS) {
    return scanCache.entries;
  }
  if (scanPending && scanPending.key === key) {
    return scanPending.promise;
  }
  const promise = (async () => {
    const entries: Entry[] = [];
    const walk = async (abs: string, relPrefix: string): Promise<void> => {
      if (entries.length >= MAX_SCAN) {
        return;
      }
      let dirents: fs.Dirent[];
      try {
        dirents = await fs.promises.readdir(abs, { withFileTypes: true });
      } catch {
        return;
      }
      dirents.sort((a, b) => a.name.localeCompare(b.name));
      for (const d of dirents) {
        if (entries.length >= MAX_SCAN) {
          return;
        }
        if (d.isSymbolicLink()) {
          continue;
        }
        const childAbs = path.join(abs, d.name);
        if (d.isDirectory()) {
          if (EXCLUDE_DIRS.has(d.name)) {
            continue;
          }
          const rel = `${relPrefix}${d.name}`;
          entries.push({ rel, relLower: rel.toLowerCase(), abs: childAbs, isDir: true });
          await walk(childAbs, `${rel}/`);
        } else if (d.isFile()) {
          const rel = `${relPrefix}${d.name}`;
          entries.push({ rel, relLower: rel.toLowerCase(), abs: childAbs, isDir: false });
        }
      }
    };
    for (const root of roots) {
      await walk(root, '');
    }
    return entries;
  })();
  scanPending = { key, promise };
  try {
    const entries = await promise;
    scanCache = { key, at: Date.now(), entries };
    return entries;
  } finally {
    if (scanPending && scanPending.promise === promise) {
      scanPending = undefined;
    }
  }
}

function matchScore(rel: string, target: string): number {
  if (rel === target) {
    return 0;
  }
  if (rel.endsWith('/' + target)) {
    return 1;
  }
  if (target.endsWith('/' + rel)) {
    return 2;
  }
  if (rel.startsWith(target + '/') || rel.startsWith(target)) {
    return 3;
  }
  return -1;
}

/** 解析 `[[路径]]`：完整相对路径、当前文件目录、工作区根，以及部分路径（后缀/前缀）匹配。 */
async function resolveTarget(
  document: vscode.TextDocument,
  rawPath: string,
): Promise<{ abs: string; isDir: boolean } | undefined> {
  const raw = rawPath.trim();
  if (!raw) {
    return undefined;
  }
  const p = normalizeRel(raw);
  if (!p) {
    return undefined;
  }
  const docDir = path.dirname(document.uri.fsPath);
  const hasWinDrive = /^[A-Za-z]:[\\/]/.test(raw);
  if (path.isAbsolute(raw) || hasWinDrive) {
    const hit = await statTarget(path.isAbsolute(raw) ? raw : p);
    if (hit) {
      return hit;
    }
  }
  if (p === '.' || p === '..' || p.startsWith('./') || p.startsWith('../')) {
    return statTarget(path.resolve(docDir, p));
  }
  // 先按当前文件所在目录解析，再按工作区根解析
  const docRel = await statTarget(path.resolve(docDir, p));
  if (docRel) {
    return docRel;
  }
  const roots = workspaceRoots(document);
  for (const root of roots) {
    const hit = await statTarget(path.resolve(root, p));
    if (hit) {
      return hit;
    }
  }
  // 部分路径：在项目根内做后缀 / 前缀匹配
  const lp = p.toLowerCase();
  const entries = await scanRoots(roots);
  const docEntries = roots.includes(docDir) ? [] : await scanRoots([docDir]);
  let best: Entry | undefined;
  let bestScore = Number.MAX_SAFE_INTEGER;
  let bestLen = Number.MAX_SAFE_INTEGER;
  for (const e of entries.concat(docEntries)) {
    const score = matchScore(e.relLower, lp);
    if (score < 0) {
      continue;
    }
    if (score < bestScore || (score === bestScore && e.rel.length < bestLen)) {
      best = e;
      bestScore = score;
      bestLen = e.rel.length;
    }
  }
  if (best) {
    return { abs: best.abs, isDir: best.isDir };
  }
  return undefined;
}

async function resolveMemberLine(abs: string, member: string, isDir: boolean): Promise<number> {
  if (isDir || !member) {
    return 0;
  }
  if (/^\d+$/.test(member)) {
    return parseInt(member, 10);
  }
  if (!/\.(py|pyw|pyi)$/i.test(abs)) {
    return 0;
  }
  try {
    const text = await fs.promises.readFile(abs, 'utf8');
    for (const s of scanPythonSymbols(text)) {
      if (s.name === member) {
        return s.line;
      }
    }
  } catch {
    // 忽略读取失败，退回只打开文件
  }
  return 0;
}

/** 扫描 Markdown / 代码注释 / Python 字符串里的 `[[路径]]`，生成可点击跳转的 DocumentLink。 */
export class WikiLinkDocumentLinkProvider implements vscode.DocumentLinkProvider {
  async provideDocumentLinks(
    document: vscode.TextDocument,
    token: vscode.CancellationToken,
  ): Promise<vscode.DocumentLink[]> {
    if (document.uri.scheme !== 'file') {
      return [];
    }
    const text = document.getText();
    if (!text.includes('[[') || !text.includes(']]')) {
      return [];
    }
    const links: vscode.DocumentLink[] = [];
    for (const w of scanWikiLinks(text)) {
      if (token.isCancellationRequested) {
        break;
      }
      const parsed = parseWikiTarget(w.rawTarget);
      const target = await resolveTarget(document, parsed.pathPart);
      if (!target) {
        continue;
      }
      const member = parsed.hasMember ? parsed.memberPart.trim() : '';
      const line = member ? await resolveMemberLine(target.abs, member, target.isDir) : 0;
      const args = encodeURIComponent(JSON.stringify([target.abs, line, target.isDir]));
      const link = new vscode.DocumentLink(
        new vscode.Range(document.positionAt(w.start), document.positionAt(w.end)),
        vscode.Uri.parse(`command:myVscode.wikiOpen?${args}`),
      );
      link.tooltip = target.isDir
        ? `打开目录：${target.abs}`
        : `跳到：${target.abs}${line > 0 ? `:${line}` : ''}`;
      links.push(link);
    }
    return links;
  }
}

async function wikiOpen(file: unknown, line: unknown, isDir?: unknown): Promise<void> {
  if (typeof file !== 'string' || !file) {
    return;
  }
  const uri = vscode.Uri.file(file);
  if (isDir === true) {
    await vscode.commands.executeCommand('revealInExplorer', uri);
    return;
  }
  try {
    const doc = await vscode.workspace.openTextDocument(uri);
    const ed = await vscode.window.showTextDocument(doc, { preview: false, preserveFocus: false });
    const ln = typeof line === 'number' && line > 0 ? Math.min(line - 1, Math.max(0, doc.lineCount - 1)) : -1;
    if (ln >= 0) {
      const pos = new vscode.Position(ln, 0);
      ed.selection = new vscode.Selection(pos, pos);
      ed.revealRange(new vscode.Range(pos, pos), vscode.TextEditorRevealType.InCenterIfOutsideViewport);
    }
  } catch (e) {
    void vscode.window.showErrorMessage(
      `My VS Code：打开 ${file} 失败：${String((e as Error)?.message ?? e)}`,
    );
  }
}

export function registerWikiLinks(ctx: vscode.ExtensionContext): void {
  const provider = new WikiLinkDocumentLinkProvider();
  ctx.subscriptions.push(
    vscode.commands.registerCommand('myVscode.wikiOpen', wikiOpen),
    vscode.languages.registerDocumentLinkProvider({ scheme: 'file' }, provider),
  );
}