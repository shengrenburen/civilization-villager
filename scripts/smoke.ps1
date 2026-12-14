# 端到端冒烟：Java 客户端 ↔ Python 推理服务
#
# 用法：  .\scripts\smoke.ps1
# 它会：1) 后台起 ai-service（echo 后端）2) 编译并运行 ProtocolSmoke 3) 收尾杀进程
#
# 注意：本脚本只验证协议互通，不需要启动 Minecraft。

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$javaHome = Join-Path $root 'tools\jdk21\jdk-21.0.13.1+2'
if (-not (Test-Path $javaHome)) { throw "缺少 JDK21：$javaHome" }
$env:JAVA_HOME = $javaHome
$env:Path = "$javaHome\bin;$env:Path"

$python = Join-Path $root 'ai-service\.venv\Scripts\python.exe'
if (-not (Test-Path $python)) { throw "缺少 ai-service 虚拟环境：$python（先按 ai-service/README.md 建一次）" }

$gson = Get-ChildItem "$env:USERPROFILE\.gradle\caches\modules-2\files-2.1\com.google.code.gson\gson" -Recurse -Filter 'gson-*.jar' -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike '*sources*' } | Select-Object -First 1
if (-not $gson) { throw "找不到 gson jar（先跑一次 gradle build 让依赖进缓存）" }

Write-Output '== 1/4 启动推理服务（echo 后端，端口 8765）=='
$svc = Start-Process -FilePath $python -ArgumentList '-m', 'uvicorn', 'app.main:app', '--host', '127.0.0.1', '--port', '8765' `
    -WorkingDirectory (Join-Path $root 'ai-service') -PassThru -WindowStyle Hidden
try {
    $ready = $false
    for ($i = 0; $i -lt 40; $i++) {
        Start-Sleep -Milliseconds 250
        try {
            $r = Invoke-RestMethod 'http://127.0.0.1:8765/healthz' -TimeoutSec 2
            if ($r.status -eq 'ok') { $ready = $true; break }
        } catch { }
    }
    if (-not $ready) { throw '推理服务未在 10 秒内就绪' }
    Write-Output ("   healthz = " + ($r | ConvertTo-Json -Compress))

    Write-Output '== 2/4 编译冒烟程序 =='
    $classes = Join-Path $root 'scripts\smoke\out'
    New-Item -ItemType Directory -Force -Path $classes | Out-Null
    $cp = @(
        (Join-Path $root 'core\build\classes\java\main'),
        (Join-Path $root 'mod\build\classes\java\main'),
        $gson.FullName
    ) -join ';'
    & javac -encoding UTF-8 -cp $cp -d $classes (Join-Path $root 'scripts\smoke\ProtocolSmoke.java')
    if ($LASTEXITCODE -ne 0) { throw '冒烟程序编译失败' }

    Write-Output '== 3/4 运行 =='
    & java "-Dfile.encoding=UTF-8" "-Dstdout.encoding=UTF-8" -cp "$classes;$cp" ProtocolSmoke 'http://127.0.0.1:8765'
    $code = $LASTEXITCODE

    Write-Output '== 4/4 收尾 =='
    if ($code -ne 0) { throw "冒烟失败，退出码 $code" }
    Write-Output 'SMOKE OK'
}
finally {
    if ($svc -and -not $svc.HasExited) { Stop-Process -Id $svc.Id -Force -ErrorAction SilentlyContinue }
    Get-Process -Name python -ErrorAction SilentlyContinue |
        Where-Object { $_.Path -like '*ai-service*' } |
        ForEach-Object { Stop-Process -Id $_.Id -Force -ErrorAction SilentlyContinue }
}
