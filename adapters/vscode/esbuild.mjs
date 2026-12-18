import { build } from 'esbuild';

const common = {
  bundle: true,
  platform: 'node',
  target: 'node18',
  format: 'cjs',
  external: ['vscode'],
  logLevel: 'info',
};

// 扩展主入口（src/pure.ts 只是 Kotlin core JS 产物的类型化入口，由 esbuild 一并打包）
await build({ ...common, entryPoints: ['src/extension.ts'], outfile: 'dist/my-vscode.js' });
