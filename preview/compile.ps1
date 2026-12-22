# 生成 out/：编译 shipdata 模块 → 算 classpath → 调 CompileOut → 写出 out/
# 用法（在仓库任意目录）：
#   powershell -ExecutionPolicy Bypass -File preview\compile.ps1
#   powershell -ExecutionPolicy Bypass -File preview\compile.ps1 -GameParams <path> -Out <dir>
param(
    [string]$GameParams = "temp\wows-data\data-15.10.0.0.13533378\live\GameParams.data",
    [string]$Out = "out",
    [string]$Mvn = $env:MVN
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

if (-not $Mvn) {
    $candidates = @(
        (Join-Path $env:USERPROFILE ".m2\wrapper\dists\apache-maven-3.9.9\977a63e90f436cd6ade95b4c0e10c20c\bin\mvn.cmd")
    )
    foreach ($c in $candidates) { if (Test-Path $c) { $Mvn = $c; break } }
}
if (-not $Mvn -or -not (Test-Path $Mvn)) {
    throw '找不到 mvn：请设置环境变量 MVN 或传 -Mvn <mvn.cmd 路径>'
}

Write-Host '[1/4] mvn compile ...'
& $Mvn -o -q -pl wows-replay-wg-shipdata -am '-DskipTests' compile
if ($LASTEXITCODE -ne 0) { throw 'mvn compile 失败' }

Write-Host '[2/4] dependency classpath ...'
& $Mvn -o -q -pl wows-replay-wg-shipdata dependency:build-classpath '-Dmdep.outputFile=target\cp.txt'
if ($LASTEXITCODE -ne 0 -or -not (Test-Path 'wows-replay-wg-shipdata\target\cp.txt')) { throw 'dependency:build-classpath 失败' }
$deps = (Get-Content 'wows-replay-wg-shipdata\target\cp.txt' -Raw).Trim()
$cp = "wows-replay-wg-shipdata\target\classes;$deps"

Write-Host '[3/4] compile CompileOut ...'
$toolClasses = Join-Path $PSScriptRoot 'tools\classes'
New-Item -ItemType Directory -Force -Path $toolClasses | Out-Null
javac -encoding UTF-8 -cp $cp -d $toolClasses (Join-Path $PSScriptRoot 'tools\CompileOut.java')
if ($LASTEXITCODE -ne 0) { throw 'javac 失败' }

Write-Host '[4/4] compile GameParams -> ' $Out
java -Xmx2g -cp "$cp;$toolClasses" CompileOut $GameParams $Out
if ($LASTEXITCODE -ne 0) { throw 'CompileOut 失败' }

Write-Host ''
Write-Host 'done. start preview:'
Write-Host '  python preview\serve.py   ->  http://127.0.0.1:8000/preview/'
