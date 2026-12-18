// 平台无关逻辑已抽到 Kotlin Multiplatform core（core/src/commonMain），
// 这里只是适配层的稳定入口：运行时来自生成的 core.js，类型来自 core.d.ts。
export * from '../core/core.js';
