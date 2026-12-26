import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { createRequire } from 'node:module';

// Kotlin Multiplatform core 的 JS 产物（npm run core 生成）
const require = createRequire(import.meta.url);
const core = require('../core/core.js');

const CODE = 'E:/HOME/Code';

// 1) 真实包装脚本解析
const my = core.parseWrapperScript(readFileSync(`${CODE}/myobsidian-gl.sh`, 'utf8'));
assert.equal(my.gitDir, 'E:/HOME/Code/obsidian-my-obsidian-git');
assert.equal(my.workTree, 'E:/HOME/Code/obsidian/obsidian-my-obsidian');

const fwd = core.parseWrapperScript(readFileSync(`${CODE}/gl.sh`, 'utf8'));
assert.ok(!fwd.gitDir && !fwd.workTree, '转发脚本（gl.sh）应被自然跳过');

console.log('✓ myobsidian-gl.sh 解析正确；gl.sh 转发脚本被跳过');
console.log('  — 工作区根目录全部 gl 脚本的发现结果 —');
for (const f of readdirSync(CODE)) {
  if (core.isWrapperScriptName(f)) {
    const m = core.parseWrapperScript(readFileSync(`${CODE}/${f}`, 'utf8'));
    console.log(`  ${f} → ${m.gitDir ? `${m.workTree} ⇄ ${m.gitDir}` : '(转发/无绑定，跳过)'}`);
  }
}

// 2) 合成 status：中文路径 + 重命名 + 暂存后又修改 + 删除 + 未跟踪
const z =
  '## main...origin/main [ahead 1, behind 2]\0MM 工作/文件.md\0R  新位置/新名.md\0旧位置/旧名.md\0?? 未跟踪 新文件.md\0 D 删了.md\0';
const parsed = core.parseStatus(z);
assert.ok(Array.isArray(parsed.entries), 'entries 应是 JS 数组');
assert.equal(parsed.branch, 'main');
assert.equal(parsed.upstream, 'origin/main');
assert.equal(parsed.ahead, 1);
assert.equal(parsed.behind, 2);
assert.equal(parsed.entries.length, 4);
const g = core.splitGroups(parsed.entries);
assert.equal(g.index.length, 2, 'index 组应为 MM + R');
assert.equal(g.worktree.length, 3, 'worktree 组应为 MM + ?? + D');
const ren = parsed.entries.find((e) => e.x === 'R');
assert.equal(ren.origPath, '旧位置/旧名.md');
console.log('✓ status 解析（中文路径/重命名/双状态/删除）正确');

// 3) 真实分离仓库只读探测：与扩展运行时的命令完全一致
try {
  const out = execFileSync(
    'git',
    [
      '-c', 'core.quotepath=false',
      '--git-dir', 'E:/HOME/Code/obsidian-my-obsidian-git',
      '--work-tree', 'E:/HOME/Code/obsidian/obsidian-my-obsidian',
      'status', '--porcelain', '-z', '-b', '--untracked-files=normal',
    ],
    { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 },
  );
  const real = core.parseStatus(out);
  console.log(`✓ 真实 myobsidian 仓库只读探测：分支 ${real.branch}，变更条目 ${real.entries.length}`);
} catch (e) {
  console.log(`（提示）真实仓库探测未成功（git 不可用或路径变化）：${String(e).split('\n')[0]}`);
}

// 4) 补全上下文（[[ 可在行中；./ 需整体匹配）
const wiki = core.findWikiPrefix('text = "[[src/ma');
assert.equal(wiki.start, 8);
assert.equal(wiki.end, 16);
assert.equal(wiki.query, 'src/ma');
assert.equal(core.findWikiPrefix('text = "[src/ma'), null);
const rel = core.matchRelPath('./sub/');
assert.equal(rel.typed, './sub/');
assert.equal(rel.dirPart, './sub/');
assert.equal(core.matchRelPath('x ./sub/'), null);
assert.equal(core.relDirPart('.'), '.');
assert.equal(core.relDirPart('..'), '..');
assert.equal(core.relDirPart('../a/b/'), '../a/b/');
assert.equal(core.relDirPart('src/ma'), null);
assert.equal(core.trailingWordLen('abc]])'), 3);
assert.equal(core.trailingWordLen('abc def'), 3);
const mt = core.parseWikiTarget('src/app.py:ru');
assert.equal(mt.pathPart, 'src/app.py');
assert.equal(mt.memberPart, 'ru');
assert.equal(mt.hasMember, true);
assert.equal(core.parseWikiTarget('../a/b/').dirPart, '../a/b/');
const pqDot = core.parsePathQuery('./.');
assert.equal(pqDot.dirPart, './');
assert.equal(pqDot.mode, 'files');
assert.equal(pqDot.relative, true);
const pqSlash = core.parsePathQuery('.//');
assert.equal(pqSlash.dirPart, './');
assert.equal(pqSlash.mode, 'dirs');
const pqDotQuery = core.parsePathQuery('./.py');
assert.equal(pqDotQuery.mode, 'files');
assert.equal(pqDotQuery.filter, 'py');
const pqNested = core.parsePathQuery('./sub//src');
assert.equal(pqNested.dirPart, './sub/');
assert.equal(pqNested.mode, 'dirs');
assert.equal(pqNested.filter, 'src');
const pqWorkspace = core.parsePathQuery('src/.');
assert.equal(pqWorkspace.dirPart, 'src/');
assert.equal(pqWorkspace.mode, 'files');
assert.equal(pqWorkspace.relative, false);
assert.equal(core.parsePathQuery('src//').mode, 'dirs');
const wikiLinks = core.scanWikiLinks(
  '见 [[ai-service/atguigu/infrastructure/db.py]]、[[pkg/app.py:handle]] 以及 [[a [b]]]',
);
assert.equal(wikiLinks.length, 2);
assert.equal(wikiLinks[0].rawTarget, 'ai-service/atguigu/infrastructure/db.py');
assert.equal(wikiLinks[0].pathPart, 'ai-service/atguigu/infrastructure/db.py');
assert.equal(wikiLinks[0].hasMember, false);
assert.equal(wikiLinks[0].start, 2);
assert.equal(wikiLinks[0].end, 45);
assert.equal(wikiLinks[1].pathPart, 'pkg/app.py');
assert.equal(wikiLinks[1].memberPart, 'handle');
assert.equal(wikiLinks[1].hasMember, true);
const scan = core.scanPythonSymbols(
  'class Foo:\n    def bar(self):\n        for i in range(3):\n            x = i\nwhile x:\n    x -= 1\n',
);
const findSym = (name, line) => scan.find((s) => s.name === String(name) && s.line === line);
assert.equal(findSym('Foo', 1)?.kind, 'class');
assert.equal(findSym('bar', 2)?.kind, 'function');
assert.equal(findSym('3', 3)?.kind, 'loop');
assert.equal(findSym('5', 5)?.kind, 'loop');
assert.equal(findSym('x', 4)?.kind, 'variable');
console.log('✓ 补全上下文与 Python 符号/循环扫描正确');

// 5) 新建同名其他文件：默认输入（base + 点号）与同名最小序号
assert.equal(core.defaultSameNameInput('test.py'), 'test.');
assert.equal(core.defaultSameNameInput('Makefile'), 'Makefile.');
assert.equal(core.defaultSameNameInput('a.b.py'), 'a.b.');
assert.equal(core.pickSameNameTarget('test.md', [], 10000), 'test.md');
assert.equal(core.pickSameNameTarget(' test.md ', [], 10000), 'test.md');
assert.equal(core.pickSameNameTarget('test.md', ['test.md'], 10000), 'test_0.md');
assert.equal(core.pickSameNameTarget('test.md', ['test.md', 'test_0.md', 'test_2.md'], 10000), 'test_1.md');
assert.equal(core.pickSameNameTarget('bar.txt', ['bar.txt', 'bar_0.txt'], 10000), 'bar_1.txt');
assert.equal(core.pickSameNameTarget('noext', ['noext'], 10000), 'noext_0');
assert.equal(core.pickSameNameTarget('TEST.md', ['test.md'], 10000), 'TEST_0.md');
const full = ['t.md'];
for (let i = 0; i < 10000; i++) {
  full.push(`t_${i}.md`);
}
assert.equal(core.pickSameNameTarget('t.md', full, 10000), null);
console.log('✓ 新建同名其他文件：默认输入 + 同名最小序号（含上限）正确');

// 6) 生成同名数据文件：<base>_data<ext>，已存在取最小未占用序号
assert.equal(core.defaultDataFileName('test.py'), 'test_data.py');
assert.equal(core.defaultDataFileName('a.b.py'), 'a.b_data.py');
assert.equal(core.defaultDataFileName('Makefile'), 'Makefile_data');
assert.equal(core.defaultDataFileName('.gitignore'), '.gitignore_data');
assert.equal(core.defaultDataFileName(''), '');
assert.equal(core.defaultDataFileName(null), '');
assert.equal(core.pickDataFileTarget('test.py', [], 10000), 'test_data.py');
assert.equal(core.pickDataFileTarget('test.py', ['test.py'], 10000), 'test_data.py');
assert.equal(core.pickDataFileTarget('test.py', ['test_data.py'], 10000), 'test_data_0.py');
assert.equal(
  core.pickDataFileTarget('test.py', ['test_data.py', 'test_data_0.py', 'test_data_2.py'], 10000),
  'test_data_1.py',
);
assert.equal(core.pickDataFileTarget('TEST.py', ['test_data.py'], 10000), 'TEST_data_0.py');
assert.equal(core.pickDataFileTarget('Makefile', ['makefile_data'], 10000), 'Makefile_data_0');
const dataFull = ['t_data.py'];
for (let i = 0; i < 10000; i++) {
  dataFull.push(`t_data_${i}.py`);
}
assert.equal(core.pickDataFileTarget('t.py', dataFull, 10000), null);
console.log('✓ 生成同名数据文件：基准名 + 最小未占用序号（含上限）正确');

// 7) 配置生成的自定义同名文件规则：后缀校验 / 目标名 / 模板渲染
assert.equal(core.isValidCustomSuffix('_data'), true);
assert.equal(core.isValidCustomSuffix('.data'), true);
assert.equal(core.isValidCustomSuffix(''), false);
assert.equal(core.isValidCustomSuffix(null), false);
assert.equal(core.isValidCustomSuffix('a/b'), false);
assert.equal(core.isValidCustomSuffix('a b'), false);
assert.equal(core.customRuleBaseName('test.py', '_data'), 'test_data.py');
assert.equal(core.customRuleBaseName('a.b.py', '.spec'), 'a.b.spec.py');
assert.equal(core.customRuleBaseName('Makefile', '_cfg'), 'Makefile_cfg');
assert.equal(core.customRuleBaseName('test.py', 'a/b'), '');
assert.equal(core.pickCustomRuleTarget('test.py', '_data', [], 10000), 'test_data.py');
assert.equal(core.pickCustomRuleTarget('test.py', '_data', ['test_data.py'], 10000), 'test_data_0.py');
assert.equal(
  core.pickCustomRuleTarget('test.py', '_data', ['test_data.py', 'test_data_0.py', 'test_data_2.py'], 10000),
  'test_data_1.py',
);
assert.equal(core.pickCustomRuleTarget('test.py', 'a/b', [], 10000), null);
assert.equal(
  core.renderCustomTemplate('src={{source}} base={{base}} dst={{target}}\\nend', 'test.py', 'test_data.py'),
  'src=test.py base=test dst=test_data.py\nend',
);
assert.equal(core.renderCustomTemplate('', 'test.py', 'test_data.py'), '');
assert.equal(core.renderCustomTemplate(null, 'test.py', 'test_data.py'), '');
console.log('✓ 配置生成规则：后缀校验 + 目标名 + 模板渲染正确');

// 8) 提交图表与路径归一化
const logLine = '* \x01abc\x1fp1 p2\x1fabc123\x1fAnn\x1f1700000000\x1fsubject\x1f';
const commits = core.parseGraphLog(logLine);
assert.equal(commits.length, 1);
assert.equal(commits[0].id, 'abc');
assert.deepEqual(commits[0].parents, ['p1', 'p2']);
assert.equal(commits[0].shortId, 'abc123');
assert.equal(commits[0].time, 1700000000);
assert.equal(core.relTime(Date.now() / 1000), '刚刚');
assert.equal(core.normalizePath('E:\\a\\b\\'), 'E:/a/b');
assert.equal(core.normalizePath('E:/'), 'E:');
assert.equal(core.normalizePath(''), null);
console.log('✓ 提交图解析 + 路径归一化正确');

// 9) TOC 大纲标记解析 + 树组装（与 PyCharm selfTest 同语义）
const tocText =
  '\uFEFF# (toc:1:总览)\r\n' +
  '// (toc:1.2:配置说明)\r\n' +
  '<!-- (toc:1.10:第十项) -->\n' +
  '* (toc:1.9:第九项)\n' +
  'x = 1  # (toc:2:常见问题) (toc:2.1:启动失败) (toc:2.1:重复的启动失败)\n' +
  '# (toc:-:非法序号) (toc:1.a:非法位置) (toc:3:) (toc:4:   ) (toc:3.2:缺父节点)\n' +
  '# toc[9][旧语法不再识别]\n' +
  '# 普通注释没有标记\n';
const tocMarkers = core.scanToc(tocText, 'docs/demo.py');
assert.equal(tocMarkers.length, 8);
assert.equal(tocMarkers[0].path, '1');
assert.equal(tocMarkers[0].title, '总览');
assert.equal(tocMarkers[0].file, 'docs/demo.py');
assert.equal(tocMarkers[0].line, 1);
assert.equal(tocMarkers[1].path, '1.2');
assert.equal(tocMarkers[1].line, 2);
assert.equal(tocMarkers[2].path, '1.10');
assert.equal(tocMarkers[3].path, '1.9');
assert.equal(tocMarkers[4].title, '常见问题');
assert.equal(tocMarkers[5].path, '2.1');
assert.equal(tocMarkers[7].path, '3.2');
const tocSpans = core.scanTocDefinitionSpans(tocText, 'docs/demo.py');
assert.equal(tocSpans.length, 8, '定义范围数量与 scanToc 一致');
const firstTocLine = tocText.split('\n')[0];
const firstStart = firstTocLine.indexOf('(toc:1:总览)');
assert.equal(tocSpans[0].line, 1);
assert.equal(tocSpans[0].path, '1');
assert.equal(tocSpans[0].startColumn, firstStart);
assert.equal(tocSpans[0].endColumn, firstStart + '(toc:1:总览)'.length);
assert.equal(tocSpans.filter((s) => s.line === 5).length, 3, '单行多条定义都返回范围');

const tocRoots = core.buildTocTree(tocMarkers);
assert.equal(tocRoots.length, 3);
assert.equal(tocRoots[0].path, '1');
assert.equal(tocRoots[0].title, '总览');
assert.equal(tocRoots[0].placeholder, false);
assert.equal(tocRoots[0].duplicates, 0);
assert.deepEqual(
  tocRoots[0].children.map((n) => n.path),
  ['1.2', '1.9', '1.10'],
  '同层按数字大小排序（1.9 在 1.10 前）',
);
assert.equal(tocRoots[1].path, '2');
assert.equal(tocRoots[1].children.length, 1);
assert.equal(tocRoots[1].children[0].path, '2.1');
assert.equal(tocRoots[1].children[0].duplicates, 1);
assert.equal(tocRoots[1].children[0].occurrences.length, 2, '重复位置保留全部标记用于展示');
assert.deepEqual(
  tocRoots[1].children[0].occurrences.map((o) => `${o.title}@${o.file}:${o.line}`),
  ['启动失败@docs/demo.py:5', '重复的启动失败@docs/demo.py:5'],
);
assert.equal(tocRoots[0].occurrences.length, 1, '唯一位置只有一条 occurrence');
assert.equal(tocRoots[2].path, '3');
assert.equal(tocRoots[2].placeholder, true);
assert.equal(tocRoots[2].title, '未命名');
assert.equal(tocRoots[2].file, null);
assert.equal(tocRoots[2].line, 0);
assert.equal(tocRoots[2].children.length, 1);
assert.equal(tocRoots[2].children[0].title, '缺父节点');
assert.equal(tocRoots[2].children[0].line, 6);
assert.equal(tocRoots[2].occurrences.length, 0, '占位节点没有 occurrence');
// 同一批标记重复传入（重复收录同一文件）不应误报位置重复
const tocDedup = core.buildTocTree([...tocMarkers, ...tocMarkers]);
assert.equal(tocDedup.length, 3);
assert.equal(tocDedup[0].duplicates, 0);
assert.equal(tocDedup[1].children[0].duplicates, 1, '不同标题的同位置仍算重复');
console.log('✓ TOC 标记解析 + 大纲树组装（数字排序/占位/重复）正确');

// 10) TOC 树编辑：缩进 / 取消缩进 / 拖拽排序自动改序号 + 文本改写
function tocChangeMap(changes) {
  return Object.fromEntries(changes.map((c) => [c.oldPath, c.newPath]));
}
function applyTocEdits(text, edits) {
  const lines = text.split('\n');
  const byLine = new Map();
  for (const e of edits) {
    const list = byLine.get(e.line) ?? [];
    list.push(e);
    byLine.set(e.line, list);
  }
  for (const [lineNo, list] of byLine) {
    const idx = lineNo - 1;
    if (idx < 0 || idx >= lines.length) continue;
    list.sort((a, b) => b.startColumn - a.startColumn);
    const chars = lines[idx].split('');
    for (const e of list) {
      chars.splice(e.startColumn, e.endColumn - e.startColumn, ...e.newText.split(''));
    }
    lines[idx] = chars.join('');
  }
  return lines.join('\n');
}

const editBase = '# (toc:1:总览)\n# (toc:1.1:配置)\n# (toc:2:常见问题)\n# (toc:2.1:启动失败)\n';
const editRoots = core.buildTocTree(core.scanToc(editBase, 'doc.py'));
const indentPlan = core.editTocIndent(editRoots, ['2']);
assert.equal(indentPlan.changed, true);
assert.equal(indentPlan.roots.length, 1);
assert.deepEqual(
  indentPlan.roots[0].children.map((n) => n.path),
  ['1.1', '1.2'],
);
assert.equal(indentPlan.roots[0].children[1].title, '常见问题');
assert.equal(indentPlan.roots[0].children[1].children[0].path, '1.2.1');
const indentMap = tocChangeMap(indentPlan.changes);
assert.equal(indentMap['2'], '1.2');
assert.equal(indentMap['2.1'], '1.2.1');
const indentEdits = core.computeTocTextEdits(editBase, indentPlan.changes);
assert.equal(indentEdits.length, 2);
assert.equal(
  applyTocEdits(editBase, indentEdits),
  '# (toc:1:总览)\n# (toc:1.1:配置)\n# (toc:1.2:常见问题)\n# (toc:1.2.1:启动失败)\n',
);
const firstIndent = core.editTocIndent(editRoots, ['1']);
assert.equal(firstIndent.changed, false);
assert.ok(firstIndent.message.length > 0, '不能缩进时应给出提示');
assert.equal(core.editTocOutdent(editRoots, ['1']).changed, false);

// 环形编号交换：一次性匹配原文本
const swapText = '# (toc:1:A)\n# (toc:2:B)\n# (toc:3:C)\n';
const swapRoots = core.buildTocTree(core.scanToc(swapText, 'swap.py'));
const swapPlan = core.editTocMoveBefore(swapRoots, ['3'], '1');
assert.equal(swapPlan.changed, true);
assert.deepEqual(swapPlan.roots.map((n) => n.title), ['C', 'A', 'B']);
const swapMap = tocChangeMap(swapPlan.changes);
assert.equal(swapMap['1'], '2');
assert.equal(swapMap['2'], '3');
assert.equal(swapMap['3'], '1');
assert.equal(
  applyTocEdits(swapText, core.computeTocTextEdits(swapText, swapPlan.changes)),
  '# (toc:2:A)\n# (toc:3:B)\n# (toc:1:C)\n',
);

// 多选连续块缩进 / 取消缩进
const blockText = '# (toc:1:A)\n# (toc:2:B)\n# (toc:3:C)\n# (toc:4:D)\n';
const blockRoots = core.buildTocTree(core.scanToc(blockText, 'block.py'));
const blockIndent = core.editTocIndent(blockRoots, ['2', '3']);
assert.equal(blockIndent.changed, true);
assert.equal(blockIndent.roots.length, 2);
assert.deepEqual(blockIndent.roots[0].children.map((n) => n.title), ['B', 'C']);
assert.equal(blockIndent.roots[1].path, '4', 'D 保持 4（移出的空号保留）');
assert.equal(blockIndent.roots[1].title, 'D');
const blockIndented = applyTocEdits(blockText, core.computeTocTextEdits(blockText, blockIndent.changes));
assert.equal(blockIndented, '# (toc:1:A)\n# (toc:1.1:B)\n# (toc:1.2:C)\n# (toc:4:D)\n');
const blockOutdent = core.editTocOutdent(blockIndent.roots, ['1.1', '1.2']);
assert.equal(blockOutdent.changed, true);
assert.equal(blockOutdent.roots.length, 4);
assert.equal(
  applyTocEdits(blockIndented, core.computeTocTextEdits(blockIndented, blockOutdent.changes)),
  blockText,
);

// 占位父节点：子节点取消缩进后空占位被清理
const phText = '# (toc:1:A)\n# (toc:3.1:C)\n';
const phRoots = core.buildTocTree(core.scanToc(phText, 'ph.py'));
const phOutdent = core.editTocOutdent(phRoots, ['3.1']);
assert.equal(phOutdent.changed, true);
assert.deepEqual(phOutdent.roots.map((n) => n.title), ['A', 'C']);
assert.equal(phOutdent.roots[1].path, '2');
assert.equal(applyTocEdits(phText, core.computeTocTextEdits(phText, phOutdent.changes)), '# (toc:1:A)\n# (toc:2:C)\n');

// 拖到节点上：同父级越过目标重排；跨父级挂目标末尾；禁止自身/子节点
const dropText = '# (toc:1:A)\n# (toc:1.1:A1)\n# (toc:2:B)\n';
const dropRoots = core.buildTocTree(core.scanToc(dropText, 'drop.py'));
const dropCross = core.editTocDropOn(dropRoots, ['2'], '1.1');
assert.equal(dropCross.changed, true);
assert.equal(dropCross.roots.length, 1);
assert.equal(dropCross.roots[0].children[0].children[0].path, '1.1.1');
assert.equal(dropCross.roots[0].children[0].children[0].title, 'B');
const dropSame = core.editTocDropOn(dropRoots, ['2'], '1');
assert.equal(dropSame.changed, true);
assert.deepEqual(dropSame.roots.map((n) => n.title), ['B', 'A']);
assert.equal(core.editTocDropOn(dropRoots, ['1'], '1.1').changed, false);
assert.equal(core.editTocDropOn(dropRoots, ['1'], '1').changed, false);

// 同位置重复标记都改写；单行多标记与非法标记互不影响
const dupText = '# (toc:1:A)\n# (toc:2:B)\n# (toc:2:B2)\n';
const dupRoots = core.buildTocTree(core.scanToc(dupText, 'dup.py'));
const dupPlan = core.editTocIndent(dupRoots, ['2']);
assert.deepEqual(
  dupPlan.roots[0].children[0].occurrences.map((o) => o.title),
  ['B', 'B2'],
  '结构调整后重复位置的全部标记仍保留',
);
const dupEdits = core.computeTocTextEdits(dupText, dupPlan.changes);
assert.equal(dupEdits.length, 2);
assert.equal(applyTocEdits(dupText, dupEdits), '# (toc:1:A)\n# (toc:1.1:B)\n# (toc:1.1:B2)\n');

// 下移并空出序号：节点及后续同级的后代同步改序号，已有空号也保留
const shiftText =
  '# (toc:1:A)\n# (toc:2:B)\n# (toc:2.1:B1)\n# (toc:2.2:B2)\n# (toc:3:C)\n# (toc:3.1:C1)\n';
const shiftRoots = core.buildTocTree(core.scanToc(shiftText, 'shift.py'));
const shiftPlan = core.editTocShiftDown(shiftRoots, '2', 2);
assert.equal(shiftPlan.changed, true);
assert.deepEqual(shiftPlan.roots.map((n) => n.path), ['1', '4', '5']);
assert.deepEqual(shiftPlan.roots[1].children.map((n) => n.path), ['4.1', '4.2']);
assert.deepEqual(shiftPlan.roots[2].children.map((n) => n.path), ['5.1']);
assert.equal(Object.fromEntries(shiftPlan.changes.map((c) => [c.oldPath, c.newPath]))['3.1'], '5.1');
const shiftEdits = core.computeTocTextEdits(shiftText, shiftPlan.changes);
assert.equal(shiftEdits.length, 5);
assert.equal(
  applyTocEdits(shiftText, shiftEdits),
  '# (toc:1:A)\n# (toc:4:B)\n# (toc:4.1:B1)\n# (toc:4.2:B2)\n# (toc:5:C)\n# (toc:5.1:C1)\n',
);
const shiftAgain = core.editTocShiftDown(shiftPlan.roots, '4', 2);
assert.deepEqual(shiftAgain.roots.map((n) => n.path), ['1', '6', '7']);
assert.deepEqual(shiftAgain.roots[1].children.map((n) => n.path), ['6.1', '6.2']);
const nestedShift = core.editTocShiftDown(shiftRoots, '2.1', 2);
assert.deepEqual(nestedShift.roots[1].children.map((n) => n.path), ['2.3', '2.4']);
assert.equal(nestedShift.roots[2].path, '3');
assert.equal(core.editTocShiftDown(shiftRoots, '2', 0).changed, false);
const shiftDupText = '# (toc:1:A)\n# (toc:2:B)\n# (toc:2:B2)\n';
const shiftDupRoots = core.buildTocTree(core.scanToc(shiftDupText, 'shiftdup.py'));
const shiftDupPlan = core.editTocShiftDown(shiftDupRoots, '2', 2);
assert.equal(shiftDupPlan.roots[1].occurrences.length, 2);
const shiftDupEdits = core.computeTocTextEdits(shiftDupText, shiftDupPlan.changes);
assert.equal(shiftDupEdits.length, 2);
assert.equal(applyTocEdits(shiftDupText, shiftDupEdits), '# (toc:1:A)\n# (toc:4:B)\n# (toc:4:B2)\n');
const inlineText = 'x = 1  # (toc:1:A) (toc:2:B)\n# (toc:-:bad) (toc:3:C)\n';
const inlineRoots = core.buildTocTree(core.scanToc(inlineText, 'inline.py'));
const inlinePlan = core.editTocMoveBefore(inlineRoots, ['3'], '1');
assert.equal(
  applyTocEdits(inlineText, core.computeTocTextEdits(inlineText, inlinePlan.changes)),
  'x = 1  # (toc:2:A) (toc:3:B)\n# (toc:-:bad) (toc:1:C)\n',
);
// HTML 文档里的源码片段（<pre> 内）不是注释，不能算 toc 标记，也不能被改写
const htmlDoc = '<html>\n<pre>\n  (toc:1:入口) toc[9][旧语法]\n</pre>\n<!-- (toc:2:说明) -->\n</html>\n';
const htmlMarkers = core.scanToc(htmlDoc, 'docs/demo.html');
assert.equal(htmlMarkers.length, 1);
assert.equal(htmlMarkers[0].path, '2');
assert.equal(htmlMarkers[0].title, '说明');
assert.equal(htmlMarkers[0].line, 5);
const htmlEdits = core.computeTocTextEditsForFile(htmlDoc, 'docs/demo.html', [{ oldPath: '2', newPath: '3' }]);
assert.equal(htmlEdits.length, 1);
assert.equal(applyTocEdits(htmlDoc, htmlEdits), '<html>\n<pre>\n  (toc:1:入口) toc[9][旧语法]\n</pre>\n<!-- (toc:3:说明) -->\n</html>\n');
const oldSyntaxText = '# toc[1][A]\n';
assert.equal(core.scanToc(oldSyntaxText, 'docs/old.py').length, 0, '旧 toc[...] 语法不再识别');
assert.equal(
  core.computeTocTextEditsForFile(oldSyntaxText, 'docs/old.md', [{ oldPath: '1', newPath: '2' }]).length,
  0,
  '旧 toc[...] 语法不再改写',
);
console.log('✓ TOC 缩进/取消缩进/拖拽排序 + 自动改序号（环形/重复/占位/单行多标记）正确');

// Markdown 定义 (toc:2.3:节点名) + 跳转链接 [节点名](toc:2.3)：只有定义建树，链接只用于跳转与随序号改写
const tocMd =
  '(toc:1:总览)\n' +
  '(toc:2.3:后置 校验 v2)\n' +
  '(toc:2:第二章)\n' +
  '<!-- toc[2.3][旧语法不再识别] -->\n' +
  '行内示例 `(toc:2.3:行内代码里的定义)` 与 `[代码里的](toc:2.3)` 不算\n' +
  '```md\n' +
  '(toc:2.3:围栏里的定义)\n' +
  '[围栏里的](toc:2.3)\n' +
  '```\n' +
  '![图片](toc:2.3)\n' +
  '[另一个](toc:2.3)\n' +
  '(toc:2.3:重复的定义)\n' +
  '<!-- (toc:2.3:注释里的定义) [注释里的](toc:2.3) -->\n' +
  '[总览](toc:1)\n' +
  '(toc:3:   ) (toc:-:非法序号)\n';
const mdMarkers = core.scanToc(tocMd, 'docs/demo.md');
assert.equal(mdMarkers.length, 4);
assert.equal(mdMarkers[0].path, '1');
assert.equal(mdMarkers[0].title, '总览');
assert.equal(mdMarkers[0].line, 1);
assert.equal(mdMarkers[1].path, '2.3');
assert.equal(mdMarkers[1].title, '后置 校验 v2');
assert.equal(mdMarkers[1].line, 2);
assert.equal(mdMarkers[2].path, '2');
assert.equal(mdMarkers[2].title, '第二章');
assert.equal(mdMarkers[2].line, 3);
assert.equal(mdMarkers[3].path, '2.3');
assert.equal(mdMarkers[3].title, '重复的定义');
assert.equal(mdMarkers[3].line, 12);
const mdNormMarkers = core.scanToc('(toc:02.3:前导零)\n', 'docs/demo.markdown');
assert.equal(mdNormMarkers.length, 1);
assert.equal(mdNormMarkers[0].path, '2.3');
const mdRoots = core.buildTocTree(mdMarkers);
assert.equal(mdRoots.length, 2);
assert.equal(mdRoots[1].path, '2');
assert.equal(mdRoots[1].children.length, 1);
const md23 = mdRoots[1].children[0];
assert.equal(md23.path, '2.3');
assert.equal(md23.duplicates, 1);
assert.equal(md23.occurrences.length, 2);
assert.equal(md23.occurrences[0].title, '后置 校验 v2');
assert.equal(md23.occurrences[1].title, '重复的定义');
const mdPlan = core.editTocIndent(mdRoots, ['2']);
assert.equal(mdPlan.changed, true);
assert.equal(mdPlan.roots.length, 1);
assert.equal(mdPlan.roots[0].children[0].path, '1.1');
assert.equal(mdPlan.roots[0].children[0].title, '第二章');
assert.equal(mdPlan.roots[0].children[0].children[0].path, '1.1.3', '2.3 保持原末段 3，前缀变 1.1');
const mdEdits = core.computeTocTextEditsForFile(tocMd, 'docs/demo.md', mdPlan.changes);
assert.equal(mdEdits.length, 4, '旧语法不改写：三处定义 + 一处跳转链接');
assert.equal(
  applyTocEdits(tocMd, mdEdits),
  '(toc:1:总览)\n' +
    '(toc:1.1.3:后置 校验 v2)\n' +
    '(toc:1.1:第二章)\n' +
    '<!-- toc[2.3][旧语法不再识别] -->\n' +
    '行内示例 `(toc:2.3:行内代码里的定义)` 与 `[代码里的](toc:2.3)` 不算\n' +
    '```md\n' +
    '(toc:2.3:围栏里的定义)\n' +
    '[围栏里的](toc:2.3)\n' +
    '```\n' +
    '![图片](toc:2.3)\n' +
    '[另一个](toc:1.1.3)\n' +
    '(toc:1.1.3:重复的定义)\n' +
    '<!-- (toc:2.3:注释里的定义) [注释里的](toc:2.3) -->\n' +
    '[总览](toc:1)\n' +
    '(toc:3:   ) (toc:-:非法序号)\n',
);
// 只含跳转链接、没有定义的文件，改序号时也要同步改写链接目标
const onlyRefMd = '见 [见后置校验](toc:2.3)\n';
const onlyRefEdits = core.computeTocTextEditsForFile(onlyRefMd, 'docs/ref.md', mdPlan.changes);
assert.equal(onlyRefEdits.length, 1);
assert.equal(applyTocEdits(onlyRefMd, onlyRefEdits), '见 [见后置校验](toc:1.1.3)\n');
console.log('✓ Markdown 定义 (toc:2.3:节点名) 建树 + 跳转链接 [节点名](toc:2.3) 自动改序号正确');

// 11) TOC 序号支持 0 和负数（定义/跳转/排序/规范化/占位/下移/文本改写全链路）
const signedText =
  '(toc:-1:前导)\n' +
  '(toc:0:起始)\n' +
  '(toc:1:正文)\n' +
  '(toc:1.0:子起始)\n' +
  '(toc:1.-2:子前置)\n' +
  '(toc:1.2:子正文)\n' +
  '[前导](toc:-1)\n' +
  '[子前置](toc:1.-2)\n' +
  '(toc:00.-0:规范化)\n';
const signedMarkers = core.scanToc(signedText, 'docs/signed.md');
assert.equal(signedMarkers.length, 7, '含 0 与负数的定义都识别（- 单独一段仍非法）');
assert.equal(signedMarkers[0].path, '-1');
assert.equal(signedMarkers[1].path, '0');
assert.equal(signedMarkers[4].path, '1.-2');
assert.equal(signedMarkers[6].path, '0.0', '0/负数前导零与 -0 规范化');
const signedRoots = core.buildTocTree(signedMarkers);
assert.equal(signedRoots.length, 3);
assert.deepEqual(signedRoots.map((n) => n.path), ['-1', '0', '1'], '同层按整数大小排序');
assert.equal(signedRoots[1].children[0].path, '0.0');
assert.deepEqual(signedRoots[2].children.map((n) => n.path), ['1.-2', '1.0', '1.2']);
const signedLinkEdits = core.computeTocTextEditsForFile(signedText, 'docs/signed.md', [
  { oldPath: '-1', newPath: '3' },
  { oldPath: '1.-2', newPath: '1.0' },
]);
assert.equal(signedLinkEdits.length, 4, '负数定义的链接与定义同步改写（共 4 处）');
assert.equal(
  applyTocEdits(signedText, signedLinkEdits),
  '(toc:3:前导)\n' +
    '(toc:0:起始)\n' +
    '(toc:1:正文)\n' +
    '(toc:1.0:子起始)\n' +
    '(toc:1.0:子前置)\n' +
    '(toc:1.2:子正文)\n' +
    '[前导](toc:3)\n' +
    '[子前置](toc:1.0)\n' +
    '(toc:00.-0:规范化)\n',
);
const signedShift = core.editTocShiftDown(signedRoots, '0', 1);
assert.equal(signedShift.changed, true);
assert.deepEqual(signedShift.roots.map((n) => n.path), ['-1', '1', '2']);
assert.deepEqual(signedShift.roots[2].children.map((n) => n.path), ['2.-2', '2.0', '2.2']);
console.log('✓ TOC 序号支持 0 与负数（解析/排序/规范化/链接改写/下移）正确');

// 12) 结构编辑保留各层起始号与原有空号；冲突时优先用空位，无空位才顺移后续同级；重新编号从 1 开始
const gapText = '(toc:0:A)\n(toc:2:B)\n(toc:2.0:B0)\n(toc:2.5:B5)\n(toc:5:C)\n';
const gapRoots = core.buildTocTree(core.scanToc(gapText, 'docs/gap.md'));
const gapReorder = core.editTocMoveBefore(gapRoots, ['5'], '0');
assert.equal(gapReorder.changed, true);
assert.deepEqual(gapReorder.roots.map((n) => `${n.path}:${n.title}`), ['0:C', '2:A', '5:B']);
assert.deepEqual(gapReorder.roots[2].children.map((n) => n.path), ['5.0', '5.5']);
assert.equal(
  applyTocEdits(gapText, core.computeTocTextEditsForFile(gapText, 'docs/gap.md', gapReorder.changes)),
  '(toc:2:A)\n(toc:5:B)\n(toc:5.0:B0)\n(toc:5.5:B5)\n(toc:0:C)\n',
);
const gapOutdent = core.editTocOutdent(gapRoots, ['2.5']);
assert.equal(gapOutdent.roots.length, 4);
assert.deepEqual(gapOutdent.roots.map((n) => `${n.path}:${n.title}`), ['0:A', '2:B', '3:B5', '5:C']);
assert.deepEqual(gapOutdent.roots[1].children.map((n) => n.path), ['2.0']);
// 前插：保持该层起始号 0，原成员整体顺移并保持间距
const frontText = '(toc:0:A)\n(toc:3:B)\n(toc:5:C)\n(toc:5.7:X)\n';
const frontRoots = core.buildTocTree(core.scanToc(frontText, 'docs/front.md'));
const frontPlan = core.editTocMoveBefore(frontRoots, ['5.7'], '0');
assert.deepEqual(frontPlan.roots.map((n) => `${n.path}:${n.title}`), ['0:X', '1:A', '4:B', '6:C']);
assert.equal(
  applyTocEdits(frontText, core.computeTocTextEditsForFile(frontText, 'docs/front.md', frontPlan.changes)),
  '(toc:1:A)\n(toc:4:B)\n(toc:6:C)\n(toc:0:X)\n',
);
// 中间无空号：顺移后面同级节点腾位，保留原有间距
const tightText = '(toc:0:A)\n(toc:4:B)\n(toc:4.9:X)\n(toc:5:C)\n(toc:7:D)\n';
const tightRoots = core.buildTocTree(core.scanToc(tightText, 'docs/tight.md'));
const tightPlan = core.editTocMoveBefore(tightRoots, ['4.9'], '5');
assert.equal(
  applyTocEdits(tightText, core.computeTocTextEditsForFile(tightText, 'docs/tight.md', tightPlan.changes)),
  '(toc:0:A)\n(toc:4:B)\n(toc:5:X)\n(toc:6:C)\n(toc:8:D)\n',
);
// 右键「重新编号」：全树从 1 开始逐层连续编号
const renumberText =
  '(toc:-1:前导)\n(toc:0:起始)\n(toc:0.-2:子前置)\n(toc:3.2:子缺父)\n[前导](toc:-1)\n';
const renumberRoots = core.buildTocTree(core.scanToc(renumberText, 'docs/renumber.md'));
const renumberPlan = core.renumberTocFromOne(renumberRoots);
assert.equal(renumberPlan.changed, true);
assert.deepEqual(renumberPlan.roots.map((n) => n.path), ['1', '2', '3']);
assert.equal(renumberPlan.roots[1].children[0].path, '2.1');
assert.equal(renumberPlan.roots[2].children[0].path, '3.1');
const renumberEdits = core.computeTocTextEditsForFile(renumberText, 'docs/renumber.md', renumberPlan.changes);
assert.equal(renumberEdits.length, 5);
assert.equal(
  applyTocEdits(renumberText, renumberEdits),
  '(toc:1:前导)\n(toc:2:起始)\n(toc:2.1:子前置)\n(toc:3.1:子缺父)\n[前导](toc:1)\n',
);
const renumberAgain = core.renumberTocFromOne(renumberPlan.roots);
assert.equal(renumberAgain.changed, false);
assert.ok(renumberAgain.message.length > 0);
console.log('✓ TOC 结构编辑保留起始号/空号 + 冲突顺移 + 从 1 重新编号正确');

// 12.1) 右键「改序号…」：只改当前层末段，同步后代前缀与跳转链接；冲突拒绝；支持 0/负数/占位
const setNumberText =
  '(toc:1:A)\n(toc:1.1:A1)\n(toc:2:B)\n(toc:2.-1:B前)\n(toc:5:C)\n[B](toc:2)\n[B前](toc:2.-1)\n[A1](toc:1.1)\n';
const setNumberRoots = core.buildTocTree(core.scanToc(setNumberText, 'docs/setnumber.md'));
const setB = core.editTocSetNumber(setNumberRoots, '2', 4);
assert.equal(setB.changed, true);
assert.deepEqual(setB.roots.map((n) => `${n.path}:${n.title}`), ['1:A', '4:B', '5:C']);
assert.deepEqual(setB.roots[1].children.map((n) => n.path), ['4.-1']);
assert.equal(
  applyTocEdits(
    setNumberText,
    core.computeTocTextEditsForFile(setNumberText, 'docs/setnumber.md', setB.changes),
  ),
  '(toc:1:A)\n(toc:1.1:A1)\n(toc:4:B)\n(toc:4.-1:B前)\n(toc:5:C)\n[B](toc:4)\n[B前](toc:4.-1)\n[A1](toc:1.1)\n',
);
const setA1 = core.editTocSetNumber(setNumberRoots, '1.1', -3);
assert.equal(setA1.changed, true);
assert.deepEqual(setA1.roots[0].children.map((n) => n.path), ['1.-3']);
assert.equal(
  applyTocEdits(setNumberText, core.computeTocTextEditsForFile(setNumberText, 'docs/setnumber.md', setA1.changes)),
  '(toc:1:A)\n(toc:1.-3:A1)\n(toc:2:B)\n(toc:2.-1:B前)\n(toc:5:C)\n[B](toc:2)\n[B前](toc:2.-1)\n[A1](toc:1.-3)\n',
);
const setC = core.editTocSetNumber(setNumberRoots, '5', 0);
assert.deepEqual(setC.roots.map((n) => `${n.path}:${n.title}`), ['0:C', '1:A', '2:B']);
const setConflict = core.editTocSetNumber(setNumberRoots, '2', 1);
assert.equal(setConflict.changed, false);
assert.ok(setConflict.message.includes('占用'));
assert.equal(setConflict.changes.length, 0);
const setSame = core.editTocSetNumber(setNumberRoots, '2', 2);
assert.equal(setSame.changed, false);
assert.ok(setSame.message.includes('没有变化'));
assert.equal(core.editTocSetNumber(setNumberRoots, '9', 1).changed, false);
const phSetText = '(toc:3.2:子缺父)\n';
const phSetRoots = core.buildTocTree(core.scanToc(phSetText, 'docs/phset.md'));
const phSet = core.editTocSetNumber(phSetRoots, '3', 7);
assert.equal(phSet.changed, true);
assert.equal(phSet.roots[0].path, '7');
assert.equal(phSet.roots[0].children[0].path, '7.2');
assert.equal(
  applyTocEdits(phSetText, core.computeTocTextEditsForFile(phSetText, 'docs/phset.md', phSet.changes)),
  '(toc:7.2:子缺父)\n',
);
console.log('✓ TOC 节点右键改序号（只改末段、同步后代/链接、支持 0/负数/占位、冲突拒绝）正确');

// 13) 定位：当前光标/可视行所属节点（含同位置重复定义、首个定义之前回退）
const locA = '# 头部正文\n(toc:1:第一章)\n正文\n(toc:1.1:小节)\n正文\n(toc:2:第二章)\n';
const locB = '(toc:1.1:重复小节)\n';
const locRoots = core.buildTocTree([...core.scanToc(locA, 'docs/a.md'), ...core.scanToc(locB, 'docs/b.md')]);
const locBefore = core.locateTocNode(locRoots, 'docs/a.md', 1);
assert.equal(locBefore.path, '1');
assert.equal(locBefore.line, 2);
assert.equal(locBefore.occurrenceIndex, 0);
assert.equal(core.locateTocNode(locRoots, 'docs/a.md', 3).path, '1');
assert.equal(core.locateTocNode(locRoots, 'docs/a.md', 4).path, '1.1');
assert.equal(core.locateTocNode(locRoots, 'docs/a.md', 5).path, '1.1');
assert.equal(core.locateTocNode(locRoots, 'docs/a.md', 5).line, 4);
assert.equal(core.locateTocNode(locRoots, 'docs/a.md', 6).path, '2');
assert.equal(core.locateTocNode(locRoots, 'docs/a.md', 100).path, '2');
const locDup = core.locateTocNode(locRoots, 'docs/b.md', 1);
assert.equal(locDup.path, '1.1');
assert.equal(locDup.occurrenceIndex, 1);
assert.equal(locDup.file, 'docs/b.md');
assert.equal(locDup.line, 1);
assert.equal(core.locateTocNode(locRoots, 'docs/none.md', 10), null);
console.log('✓ TOC 定位当前行所属节点（含同位置重复项与首定义前回退）正确');

console.log('全部冒烟测试通过');
