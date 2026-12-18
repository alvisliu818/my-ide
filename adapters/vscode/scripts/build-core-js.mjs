import { build } from 'esbuild';
import * as path from 'node:path';
import { fileURLToPath } from 'node:url';

// 把 Kotlin/JS 产物（local.autoclaw.core 命名空间）摊平成适配层可直接用的 CJS 模块。
// 前置：在仓库根执行 `gradlew :core:assemble` 生成 core/build/dist/js/productionLibrary/。
const here = path.dirname(fileURLToPath(import.meta.url));
const adapterDir = path.resolve(here, '..');
const repoRoot = path.resolve(adapterDir, '../..');
const kotlinJs = path.join(repoRoot, 'core/build/dist/js/productionLibrary/my-ide-core.js');

await build({
  stdin: {
    contents: `module.exports = require(${JSON.stringify(kotlinJs)}).local.autoclaw.core;`,
    resolveDir: repoRoot,
    sourcefile: 'core-entry.js',
    loader: 'js',
  },
  bundle: true,
  platform: 'node',
  target: 'node18',
  format: 'cjs',
  outfile: path.join(adapterDir, 'core/core.js'),
  logLevel: 'info',
});
