import * as vscode from 'vscode';
import * as path from 'path';
import { findWikiPrefix, matchRelPath, relDirPart, trailingWordLen } from './pure';

/** 补全扫描时排除的目录 */
const EXCLUDE_GLOB = '**/{node_modules,.git,__pycache__,.venv,venv,dist,out,tmp,.vs}/**';

/**
 * Python 文件里输入 [[ 自动提示工作区文件路径，回车后插入 `路径]]`。
 * 类 Obsidian wiki-link 的补全体验。[[ 后跟 ./ 或 ../ 时按当前文件相对路径提示。
 */
export class WikiPathCompletionProvider implements vscode.CompletionItemProvider {
  async provideCompletionItems(
    document: vscode.TextDocument,
    position: vscode.Position,
    token: vscode.CancellationToken,
  ): Promise<vscode.CompletionItem[]> {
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

    // [[./ 、[[../ 、[[. 、[[.. 模式：以当前文件目录为基准的相对路径补全
    const dirPart = relDirPart(query);
    if (dirPart !== null) {
      let dir = path.dirname(document.uri.fsPath);
      for (const seg of dirPart.split('/')) {
        if (seg === '..') {
          dir = path.dirname(dir);
        }
      }
      return readDirItems(dir, dirPart, replaceRange, token);
    }

    const files = await vscode.workspace.findFiles('**/*', EXCLUDE_GLOB, 2000, token);
    const roots = vscode.workspace.workspaceFolders ?? [];

    const items: vscode.CompletionItem[] = [];
    for (const file of files) {
      const root = roots.find((r) => file.fsPath.startsWith(r.uri.fsPath + path.sep)) ?? roots[0];
      if (!root) {
        continue;
      }
      const relPath = path.relative(root.uri.fsPath, file.fsPath).replace(/\\/g, '/');
      const item = new vscode.CompletionItem(relPath, vscode.CompletionItemKind.File);
      item.detail = file.fsPath;
      item.insertText = relPath;
      item.range = replaceRange;
      // 文件名命中查询的排前面
      if (query && path.basename(relPath).toLowerCase().includes(query.toLowerCase())) {
        item.sortText = '0' + relPath.toLowerCase();
      }
      items.push(item);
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
): Promise<vscode.CompletionItem[]> {
  let entries: [string, vscode.FileType][];
  try {
    entries = await vscode.workspace.fs.readDirectory(vscode.Uri.file(dir));
  } catch {
    return [];
  }
  const prefix = dirPart.endsWith('/') ? dirPart : dirPart + '/';
  const items: vscode.CompletionItem[] = [];
  for (const [name, type] of entries) {
    if (token.isCancellationRequested) {
      return items;
    }
    const isDir = type === vscode.FileType.Directory;
    const item = new vscode.CompletionItem(
      isDir ? name + '/' : name,
      isDir ? vscode.CompletionItemKind.Folder : vscode.CompletionItemKind.File,
    );
    item.insertText = prefix + name + (isDir ? '/' : '');
    item.filterText = prefix + name + (isDir ? '/' : '');
    item.range = range;
    item.detail = dir;
    // 目录排前面
    item.sortText = (isDir ? '0' : '1') + name.toLowerCase();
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
  const filter = { language: 'python', scheme: 'file' } as const;
  ctx.subscriptions.push(
    vscode.languages.registerCompletionItemProvider(filter, new WikiPathCompletionProvider(), '[', '.', '/', '\\'),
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
    if (doc.languageId !== 'python' || doc.uri.scheme !== 'file') {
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
    {
      dispose: () => {
        if (timer) {
          clearTimeout(timer);
        }
      },
    },
  );
}
