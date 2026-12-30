# PyCharm External Tool: ruff-only format (NO pymend, docstrings untouched)
# 1) ruff check --fix : remove unused imports (F401) and sort imports (I)
# 2) ruff format      : reformat to project standard (88 cols, double quotes)
# NOTE: keep this file ASCII-only; non-ASCII comments break PS 5.1 parsing
param([string]$FilePath)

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

function Show-Output([scriptblock]$cmd) {
    & $cmd 2>&1 | ForEach-Object { Write-Host "$_" }
}

Show-Output { & $venvRuff check --select F401,I --fix $FilePath }
Show-Output { & $venvRuff format $FilePath }

Write-Host "format done (docstrings untouched)"
