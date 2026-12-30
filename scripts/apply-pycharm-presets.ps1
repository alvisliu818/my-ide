<#
把 my-ide 仓库里的 PyCharm 全局配置预设应用到本机 PyCharm 2026.3。

预设目录 presets/pycharm（随仓库版本管理）：
  codestyles/Default.xml                全局代码样式 Default 方案（右边距 88；Python 4 空格；JS/Vue/JSON/CSS/HTML 2 空格）
  inspection/Default.xml                全局检查 profile（DuplicatedCode 等关闭、PyPackageRequirements 忽略名单）
  options/PyDocumentationSettings.xml   Docstring 全局默认格式（新建项目/模块用，NUMPY）
  tools/External Tools.xml              全局外部工具（Format with Ruff / Format only Ruff）

另外把各项目 Python 模块 .iml 里的 PyDocumentationSettings 统一写成预设的格式（默认 NUMPY）——
旧项目模块运行时不回退全局默认值，必须逐个模块写入。

用法（建议先退出 PyCharm 再执行，执行后重启 PyCharm 生效）：
  pwsh -File scripts\apply-pycharm-presets.ps1                  # 应用全局文件 + 扫描 E:\HOME\Code 下所有项目 .iml
  pwsh -File scripts\apply-pycharm-presets.ps1 -DryRun          # 只预览会改什么，不写盘
  pwsh -File scripts\apply-pycharm-presets.ps1 -GlobalOnly      # 只写全局配置文件，不动项目 .iml
  pwsh -File scripts\apply-pycharm-presets.ps1 -CodeRoots E:\HOME\Code,E:\HOME\BaiduSyncdisk
#>
param(
    [string]$ConfigDir = (Join-Path $env:APPDATA 'JetBrains\PyCharm2026.3'),
    [string[]]$CodeRoots = @('E:\HOME\Code'),
    [switch]$GlobalOnly,
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'

$presetDir = Join-Path (Split-Path -Parent $PSScriptRoot) 'presets\pycharm'
if (-not (Test-Path -LiteralPath $presetDir)) { throw "找不到预设目录: $presetDir" }

$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$globalFiles = @(
    'codestyles\Default.xml',
    'inspection\Default.xml',
    'options\PyDocumentationSettings.xml',
    'tools\External Tools.xml'
)

function Get-PythonModuleImls {
    param([string[]]$Roots)
    $set = [System.Collections.Generic.HashSet[string]]::new([System.StringComparer]::OrdinalIgnoreCase)
    foreach ($root in $Roots) {
        if (-not (Test-Path -LiteralPath $root)) { Write-Host "跳过不存在的目录: $root"; continue }
        $ideaDirs = Get-ChildItem -LiteralPath $root -Directory -Recurse -Depth 4 -Filter '.idea' -Force -ErrorAction SilentlyContinue |
            Where-Object { $_.FullName -notmatch '\\node_modules\\' -and $_.FullName -notmatch '\\_' }
        foreach ($p in $ideaDirs) {
            $projRoot = Split-Path $p.FullName -Parent
            $imls = @()
            $modsXml = Join-Path $p.FullName 'modules.xml'
            if (Test-Path -LiteralPath $modsXml) {
                [xml]$x = [System.IO.File]::ReadAllText($modsXml)
                $imls = @($x.SelectNodes('//module') | ForEach-Object { $_.filepath })
            } else {
                $imls = @(Get-ChildItem -LiteralPath $p.FullName -Filter '*.iml' -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName })
            }
            foreach ($i in $imls) {
                $full = [System.IO.Path]::GetFullPath(($i -replace '^\$PROJECT_DIR\$', $projRoot))
                if ((Test-Path -LiteralPath $full) -and ([System.IO.File]::ReadAllText($full) -match 'type="PYTHON_MODULE"')) {
                    [void]$set.Add($full)
                }
            }
        }
    }
    return @($set | Sort-Object)
}

function Set-DocstringFormat {
    param([string]$ImlPath, [string]$Format, [switch]$NoWrite)
    $raw = [System.IO.File]::ReadAllText($ImlPath)
    $eol = if ($raw.Contains("`r`n")) { "`r`n" } else { "`n" }
    $orig = $raw

    if ($raw -match '<component name="PyDocumentationSettings">[\s\S]*?<option name="format" value="[^"]*"') {
        # 已有 format 选项：改值
        $raw = [regex]::Replace($raw, '(<component name="PyDocumentationSettings">[\s\S]*?<option name="format" value=")[^"]*(")', '${1}' + $Format + '${2}')
    }
    elseif ($raw -match '<component name="PyDocumentationSettings"\s*/>') {
        # 空组件：展开成带 format 的组件
        $raw = [regex]::Replace($raw, '(?m)^([ \t]*)<component name="PyDocumentationSettings"[ \t]*/>', {
            param($m)
            $ind = $m.Groups[1].Value
            "$ind<component name=`"PyDocumentationSettings`">$eol$ind  <option name=`"format`" value=`"$Format`" />$eol$ind</component>"
        })
    }
    elseif ($raw -match '<component name="PyDocumentationSettings">') {
        # 有组件但没有 format 选项
        $raw = [regex]::Replace($raw, '(<component name="PyDocumentationSettings">)', "`$1$eol    <option name=`"format`" value=`"$Format`" />")
    }
    else {
        # 没有组件：在 </module> 前插入
        $raw = [regex]::Replace($raw, '(?m)^[ \t]*</module>', "  <component name=`"PyDocumentationSettings`">$eol    <option name=`"format`" value=`"$Format`" />$eol  </component>$eol</module>")
    }

    if ($raw -eq $orig) { return $false }
    # 校验 XML 合法后才写回
    $doc = New-Object System.Xml.XmlDocument
    try { $doc.LoadXml($raw) } catch { throw "生成的 .iml 不是合法 XML，未写入: $ImlPath ($($_.Exception.Message))" }
    if (-not $NoWrite) {
        [System.IO.File]::WriteAllText($ImlPath, $raw, (New-Object System.Text.UTF8Encoding($false)))
    }
    return $true
}

# ---------- 1. 全局配置文件 ----------
$globalChanged = 0
foreach ($rel in $globalFiles) {
    $src = Join-Path $presetDir $rel
    if (-not (Test-Path -LiteralPath $src)) { Write-Host "跳过(预设缺失): $rel"; continue }
    $dst = Join-Path $ConfigDir $rel
    $same = (Test-Path -LiteralPath $dst) -and ((Get-FileHash -LiteralPath $dst).Hash -eq (Get-FileHash -LiteralPath $src).Hash)
    if ($same) { Write-Host "已一致: $rel"; continue }
    if (Test-Path -LiteralPath $dst) {
        Write-Host "更新:   $rel"
        if (-not $DryRun) { Copy-Item -LiteralPath $dst -Destination "$dst.bak-$stamp" -Force }
    } else {
        Write-Host "新增:   $rel"
    }
    $globalChanged++
    if (-not $DryRun) {
        New-Item -ItemType Directory -Force -Path (Split-Path $dst -Parent) | Out-Null
        Copy-Item -LiteralPath $src -Destination $dst -Force
    }
}

if ($GlobalOnly) {
    Write-Host "( -GlobalOnly：跳过项目 .iml 的 docstring 设置 )"
} else {
    # ---------- 2. 各项目 Python 模块 .iml 的 docstring 格式 ----------
    $docXml = Join-Path $presetDir 'options\PyDocumentationSettings.xml'
    $format = 'NUMPY'
    if (Test-Path -LiteralPath $docXml) {
        $dx = New-Object System.Xml.XmlDocument
        $dx.LoadXml([System.IO.File]::ReadAllText($docXml))
        $opt = $dx.SelectSingleNode("//component[@name='AppPyDocumentationSettings']/option[@name='format']")
        if ($opt) { $format = $opt.GetAttribute('value') }
    }

    $imls = Get-PythonModuleImls -Roots $CodeRoots
    $imlChanged = 0
    foreach ($f in $imls) {
        if (Set-DocstringFormat -ImlPath $f -Format $format -NoWrite:$DryRun) {
            $imlChanged++
            Write-Host "更新 docstring($format): $f"
        }
    }
    Write-Host "Python 模块 .iml：共 $($imls.Count) 个，需更新 $imlChanged 个（docstring format = $format）"
}

Write-Host ''
$mode = if ($DryRun) { '（DryRun 预览，未写盘）' } else { '；重启 PyCharm 生效' }
Write-Host "完成：全局文件更新 $globalChanged 个$mode"
