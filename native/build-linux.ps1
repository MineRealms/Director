param(
    [string]$Zig = 'zig',
    [ValidateSet('x86_64','aarch64','all')][string]$Arch = 'all'
)
$ErrorActionPreference = 'Stop'
if (!(Test-Path -LiteralPath "$env:JAVA_HOME/include/jni.h")) { throw 'Set JAVA_HOME first' }
$targets = if ($Arch -eq 'all') { 'x86_64','aarch64' } else { $Arch }
foreach ($cpu in $targets) {
    $dest = Join-Path $PSScriptRoot "../common/src/main/resources/director/native/linux-$cpu"
    New-Item -ItemType Directory -Path $dest -Force | Out-Null
    & $Zig c++ -target "$cpu-linux-gnu.2.28" -O2 -std=c++17 -fPIC -fvisibility=hidden -shared -s -ldl "-I$env:JAVA_HOME/include" "-I$PSScriptRoot/cross" "$PSScriptRoot/encode.cpp" -o "$dest/libdirector_nv.so"
    if ($LASTEXITCODE) { throw "Zig failed for Linux $cpu ($LASTEXITCODE)" }
    Write-Output "Built linux-$cpu/libdirector_nv.so"
}
