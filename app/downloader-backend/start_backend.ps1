$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

$spotdlPy = $null
foreach ($cand in @(
    "$PSScriptRoot\.venv\Scripts\python.exe",
    "$PSScriptRoot\..\..\SPDL\.venv\Scripts\python.exe",
    "$env:USERPROFILE\Desktop\SPDL\.venv\Scripts\python.exe"
)) {
    if (Test-Path $cand) {
        $spotdlPy = (Resolve-Path $cand).Path
        break
    }
}

if ($spotdlPy) {
    $env:REXMUSIC_SPOTDL_PYTHON = $spotdlPy
    Write-Output "Using spotDL Python: $spotdlPy"
}

$pyServer = "python"
if ((& python -c "import fastapi, uvicorn, dotenv" 2>$null; $LASTEXITCODE) -ne 0 -and $spotdlPy) {
    $pyServer = $spotdlPy
}

Write-Output "Starting RexMusic spotDL Backend ($pyServer) on 0.0.0.0:8765..."
& $pyServer -m uvicorn app:app --host 0.0.0.0 --port 8765
