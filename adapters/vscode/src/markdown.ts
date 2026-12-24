import * as path from 'path';
import * as vscode from 'vscode';

type LayoutState = { sourceColumn: number; previewColumn: number };

const layoutStates = new Map<string, LayoutState>();

export function isMarkdownDocument(doc: vscode.TextDocument): boolean {
  return doc.uri.scheme === 'file' && (doc.languageId === 'markdown' || /\.(md|markdown)$/i.test(doc.fileName));
}

export function isMarkdownUri(uri: vscode.Uri): boolean {
  return uri.scheme === 'file' && /\.(md|markdown)$/i.test(uri.fsPath);
}

function docKey(uri: vscode.Uri): string {
  return uri.toString();
}

function groupHasTextTab(group: vscode.TabGroup, uri: vscode.Uri): boolean {
  const target = uri.toString();
  return group.tabs.some((t) => t.input instanceof vscode.TabInputText && t.input.uri.toString() === target);
}

function isPreviewTab(tab: vscode.Tab, uri: vscode.Uri): boolean {
  if (!(tab.input instanceof vscode.TabInputWebview) || tab.input.viewType !== 'markdown.preview') {
    return false;
  }
  const base = path.basename(uri.fsPath).toLowerCase();
  return tab.label.toLowerCase().includes(base);
}

function groupHasPreviewTab(group: vscode.TabGroup, uri: vscode.Uri): boolean {
  return group.tabs.some((t) => isPreviewTab(t, uri));
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

/** 把 Markdown 文件排成上预览、下编辑。返回是否成功找到 / 打开了 Markdown 编辑器。 */
export async function layoutMarkdownPreviewTop(
  uri: vscode.Uri | undefined,
  log: vscode.OutputChannel,
  preferredSelection?: vscode.Selection,
): Promise<boolean> {
  let editor: vscode.TextEditor | undefined;
  if (uri) {
    if (!isMarkdownUri(uri)) {
      return false;
    }
    const visible = vscode.window.visibleTextEditors.find((e) => e.document.uri.toString() === uri.toString());
    if (visible) {
      editor = visible;
    } else {
      const doc = await vscode.workspace.openTextDocument(uri);
      editor = await vscode.window.showTextDocument(doc, { preview: false });
    }
  } else {
    const active = vscode.window.activeTextEditor;
    if (active && isMarkdownDocument(active.document)) {
      editor = active;
    } else {
      editor = vscode.window.visibleTextEditors.find((e) => isMarkdownDocument(e.document));
    }
  }
  if (!editor || !isMarkdownDocument(editor.document)) {
    return false;
  }
  const doc = editor.document;
  const key = docKey(doc.uri);
  const savedSelection = preferredSelection ?? editor.selection;

  // 先把源编辑器切到前台，确保 splitEditorUp 作用在它所在的分组
  await vscode.window.showTextDocument(doc, {
    viewColumn: editor.viewColumn,
    preview: false,
    preserveFocus: false,
    selection: savedSelection,
  });

  const findGroup = (column: number): vscode.TabGroup | undefined =>
    vscode.window.tabGroups.all.find((g) => g.viewColumn === column);

  // 1) 上次由本扩展排过且分组还完整，直接聚焦下方源编辑器，避免重复拆栏
  const known = layoutStates.get(key);
  if (known) {
    const previewGroup = findGroup(known.previewColumn);
    const sourceGroup = findGroup(known.sourceColumn);
    if (previewGroup && sourceGroup && sourceGroup.viewColumn !== previewGroup.viewColumn
        && groupHasPreviewTab(previewGroup, doc.uri) && groupHasTextTab(sourceGroup, doc.uri)) {
      await vscode.window.showTextDocument(doc, {
        viewColumn: sourceGroup.viewColumn,
        preview: false,
        preserveFocus: false,
        selection: savedSelection,
      });
      return true;
    }
    layoutStates.delete(key);
  }

  // 2) 已有预览位于源分组上方（例如上次会话留下的）也不重复拆栏
  const allBefore = vscode.window.tabGroups.all;
  const previewAbove = allBefore.find((g) => groupHasPreviewTab(g, doc.uri));
  if (previewAbove) {
    const sourceGroup = allBefore.find(
      (g) => g.viewColumn !== previewAbove.viewColumn && groupHasTextTab(g, doc.uri),
    );
    if (sourceGroup && allBefore.indexOf(previewAbove) < allBefore.indexOf(sourceGroup)) {
      layoutStates.set(key, { previewColumn: previewAbove.viewColumn, sourceColumn: sourceGroup.viewColumn });
      await vscode.window.showTextDocument(doc, {
        viewColumn: sourceGroup.viewColumn,
        preview: false,
        preserveFocus: false,
        selection: savedSelection,
      });
      return true;
    }
  }

  // 3) 把当前编辑分组向上拆分：新分组在上、原分组在下，新分组复制当前 Markdown 源编辑器
  await vscode.commands.executeCommand('workbench.action.splitEditorUp');
  await sleep(80);
  const topGroup = vscode.window.tabGroups.activeTabGroup;
  if (!topGroup) {
    return false;
  }

  // 在上方分组里打开内置 Markdown 预览（in place，不另开右侧分栏）
  await vscode.window.showTextDocument(doc, {
    viewColumn: topGroup.viewColumn,
    preview: false,
    preserveFocus: false,
  });
  await vscode.commands.executeCommand('markdown.showPreview');
  await sleep(120);

  const afterPreview = vscode.window.tabGroups.activeTabGroup;
  const previewColumn = afterPreview?.viewColumn ?? topGroup.viewColumn;
  const groups = vscode.window.tabGroups.all;
  const sourceGroup =
    groups.find(
      (g) =>
        g.viewColumn !== previewColumn &&
        g.tabs.some(
          (t) => t.isActive && t.input instanceof vscode.TabInputText && t.input.uri.toString() === doc.uri.toString(),
        ),
    ) ??
    groups.find((g) => g.viewColumn !== previewColumn && groupHasTextTab(g, doc.uri));
  if (!sourceGroup) {
    log.appendLine(`[Markdown] 未能定位下方源编辑器：${doc.uri.fsPath}`);
    return false;
  }

  // 焦点与光标回到下方编辑视图，保持继续编辑
  await vscode.window.showTextDocument(doc, {
    viewColumn: sourceGroup.viewColumn,
    preview: false,
    preserveFocus: false,
    selection: savedSelection,
  });
  layoutStates.set(key, { previewColumn, sourceColumn: sourceGroup.viewColumn });
  log.appendLine(
    `[Markdown] 预览在上、编辑在下：${doc.uri.fsPath}（预览列 ${previewColumn}，编辑列 ${sourceGroup.viewColumn}）`,
  );
  return true;
}

/** 注册自动布局：打开 Markdown 文件 / 激活新打开的 Markdown 编辑器时按设置调整一次。 */
export function installMarkdownPreviewTop(ctx: vscode.ExtensionContext, log: vscode.OutputChannel): void {
  const pending = new Set<string>();
  const handled = new Set<string>();
  let timer: NodeJS.Timeout | undefined;

  const enqueue = (doc: vscode.TextDocument): void => {
    if (isMarkdownDocument(doc)) {
      pending.add(docKey(doc.uri));
    }
  };

  const maybeAutoLayout = (editor: vscode.TextEditor | undefined): void => {
    if (!editor || !isMarkdownDocument(editor.document)) {
      return;
    }
    const key = docKey(editor.document.uri);
    if (!pending.has(key) || handled.has(key)) {
      return;
    }
    if (!vscode.workspace.getConfiguration('myVscode').get<boolean>('markdownPreviewTopOnOpen', true)) {
      return;
    }
    pending.delete(key);
    handled.add(key);
    if (timer) {
      clearTimeout(timer);
    }
    timer = setTimeout(() => {
      timer = undefined;
      const active = vscode.window.activeTextEditor;
      if (!active || docKey(active.document.uri) !== key || !isMarkdownDocument(active.document)) {
        return;
      }
      void layoutMarkdownPreviewTop(active.document.uri, log, active.selection).catch((e) => {
        log.appendLine(`[Markdown] 自动布局失败：${String((e as Error)?.message ?? e)}`);
      });
    }, 180);
  };

  for (const doc of vscode.workspace.textDocuments) {
    enqueue(doc);
  }
  ctx.subscriptions.push(
    vscode.workspace.onDidOpenTextDocument(enqueue),
    vscode.workspace.onDidCloseTextDocument((doc) => {
      const key = docKey(doc.uri);
      pending.delete(key);
      handled.delete(key);
      layoutStates.delete(key);
    }),
    vscode.window.onDidChangeActiveTextEditor((ed) => maybeAutoLayout(ed)),
    {
      dispose: () => {
        if (timer) {
          clearTimeout(timer);
          timer = undefined;
        }
      },
    },
  );
  maybeAutoLayout(vscode.window.activeTextEditor);
}