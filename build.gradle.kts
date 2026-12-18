// 单仓根构建：core 是 Kotlin Multiplatform 单源主代码，
// adapters/pycharm 是 IntelliJ 平台适配层；adapters/vscode 由 npm/esbuild 构建，
// 其运行时代码来自 core 的 Kotlin/JS 产物（见 scripts/build.ps1）。
