<#
.SYNOPSIS
    启动 CIV 本地推理服务（协议 v1）。

.EXAMPLE
    .\run.ps1
    .\run.ps1 -Backend ollama -Model qwen2.5:0.5b
    .\run.ps1 -Backend openai -Model local-model -OpenaiBase http://127.0.0.1:8080/v1
    .\run.ps1 -Port 8765 -LogLevel debug
#>
param(
    [ValidateSet('echo', 'ollama', 'openai')]
    [string]$Backend = 'echo',
    [string]$Model = '',
    [string]$BindHost = '127.0.0.1',
    [int]$Port = 8765,
    [string]$OllamaUrl = '',
    [string]$OpenaiBase = '',
    [int]$TimeoutMs = 0,
    [ValidateSet('debug', 'info', 'warning', 'error')]
    [string]$LogLevel = 'info',
    [switch]$Reload
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$python = Join-Path $root '.venv\Scripts\python.exe'

if (-not (Test-Path $python)) {
    Write-Error "找不到 $python。请先在 ai-service 目录执行：python -m venv .venv 然后 .\.venv\Scripts\python.exe -m pip install -r requirements.txt"
    exit 1
}

$env:CIV_BACKEND = $Backend
$env:CIV_HOST = $BindHost
$env:CIV_PORT = "$Port"
$env:CIV_LOG_LEVEL = $LogLevel.ToUpperInvariant()
$env:PYTHONUTF8 = '1'
$env:PYTHONIOENCODING = 'utf-8'

if ($Model -ne '') { $env:CIV_MODEL = $Model } else { Remove-Item Env:CIV_MODEL -ErrorAction SilentlyContinue }
if ($OllamaUrl -ne '') { $env:CIV_OLLAMA_URL = $OllamaUrl }
if ($OpenaiBase -ne '') { $env:CIV_OPENAI_BASE = $OpenaiBase }
if ($TimeoutMs -gt 0) { $env:CIV_TIMEOUT_MS = "$TimeoutMs" }

$uvicornArgs = @('-m', 'uvicorn', 'app.main:app', '--host', $BindHost, '--port', "$Port", '--log-level', $LogLevel)
if ($Reload) { $uvicornArgs += '--reload' }

$modelLabel = if ($Model -ne '') { $Model } else { '(默认)' }
Write-Host "启动 CIV AI 服务：backend=$Backend model=$modelLabel http://${BindHost}:${Port}"

Push-Location $root
try {
    & $python @uvicornArgs
}
finally {
    Pop-Location
}
