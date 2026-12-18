# 构建 PyCharm 插件 + VS Code 扩展（core 单源）
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$env:GRADLE_USER_HOME = 'E:\HOME\Runtime\gradle-myide'

Push-Location $root
try {
    & .\gradlew.bat --no-daemon --console=plain :core:assemble :adapters:pycharm:selfTest :adapters:pycharm:buildPlugin
    if ($LASTEXITCODE -ne 0) { throw 'Gradle 构建失败' }

    Push-Location (Join-Path $root 'adapters\vscode')
    try {
        if (-not (Test-Path node_modules)) {
            npm ci --no-audit --no-fund
            if ($LASTEXITCODE -ne 0) { throw 'npm ci 失败' }
        }
        npm run core;    if ($LASTEXITCODE -ne 0) { throw 'core JS 打包失败' }
        npm run check;   if ($LASTEXITCODE -ne 0) { throw 'TypeScript 类型检查失败' }
        npm run bundle;  if ($LASTEXITCODE -ne 0) { throw '扩展 bundle 失败' }
        npm test;        if ($LASTEXITCODE -ne 0) { throw '冒烟测试失败' }
        npm run package; if ($LASTEXITCODE -ne 0) { throw 'VSIX 打包失败' }
    } finally {
        Pop-Location
    }

    Write-Host ''
    Write-Host '产物：'
    Write-Host '  adapters/pycharm/build/distributions/my-pycharm-1.0.0.zip'
    Write-Host '  adapters/vscode/my-vscode-1.0.0.vsix'
} finally {
    Pop-Location
}
