# PyCharm External Tool: full format pass on the current file
# 1) pymend --write   : add/update numpydoc docstrings (keeps existing descriptions)
# 2) ruff check --fix : remove unused imports (F401) and sort imports (I)
# 3) ruff format      : reformat to project standard (88 cols, double quotes)
# NOTE: keep this file ASCII-only; non-ASCII comments break PowerShell 5.1 parsing
param([string]$FilePath)

# Force UTF-8 so pymend/ruff non-ASCII output is not garbled by the GBK console
$ErrorActionPreference = 'Continue'
try {
    [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
    $OutputEncoding = [System.Text.Encoding]::UTF8
} catch {
}

$root = "E:\HOME\Code\ai\ecommerce"
function Resolve-Ruff {
    $candidates = @(
        (Join-Path $root ".venv\Scripts\ruff.exe"),
        (Join-Path $root "customer-service\.venv\Scripts\ruff.exe"),
        (Join-Path $root "customer-service-my\.venv\Scripts\ruff.exe"),
        (Join-Path $root "ecommerce-service\.venv\Scripts\ruff.exe"),
        (Join-Path $root "ai-service\.venv\Scripts\ruff.exe"),
        (Join-Path $root "ai-service-my\.venv\Scripts\ruff.exe"),
        "D:\programs\Scoop\persist\uv\tools\shims\ruff.exe"
    )
    foreach ($c in $candidates) {
        if (Test-Path -LiteralPath $c) { return $c }
    }
    $cmd = Get-Command ruff -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    return $null
}
$venvRuff = Resolve-Ruff
$ext = [System.IO.Path]::GetExtension($FilePath).ToLowerInvariant()

if ($ext -ne '.py') {
    Write-Host "skip: not a python file"
    exit 0
}

if (-not $venvRuff) {
    Write-Host "error: ruff executable not found (checked project .venv, module .venv and PATH)"
    exit 1
}

$uvExe = "C:\Users\alvisliu\.local\bin\uv.exe"
if (-not (Test-Path -LiteralPath $uvExe)) {
    $cmdUv = Get-Command uv -ErrorAction SilentlyContinue
    if ($cmdUv) { $uvExe = $cmdUv.Source }
}

# Merge stderr into stdout and print as plain text, so PowerShell does not
# report pymend's stderr progress lines as NativeCommandError.
function Show-Output([scriptblock]$cmd) {
    & $cmd 2>&1 | ForEach-Object { Write-Host "$_" }
}

# step 1: generate/update docstrings, write directly to the file
Push-Location (Join-Path $root "customer-service")
try {
    Show-Output { & $uvExe tool run pymend --quiet --output-style numpydoc --write $FilePath }
} finally {
    Pop-Location
}

# step 2: remove unused imports + sort imports (pymend may disturb them)
Show-Output { & $venvRuff check --select F401,I --fix $FilePath }

# step 3: reformat to project standard
Show-Output { & $venvRuff format $FilePath }

Write-Host "format done"
