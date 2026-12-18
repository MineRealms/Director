param([string]$Zig = 'zig')
$ErrorActionPreference = 'Stop'
if (!(Test-Path -LiteralPath "$env:JAVA_HOME/include/jni.h")) { throw 'Set JAVA_HOME first' }
$dest = Join-Path $PSScriptRoot '../common/src/main/resources/director/native/linux-x86_64'
New-Item -ItemType Directory -Path $dest -Force | Out-Null
& $Zig c++ -target x86_64-linux-gnu.2.28 -O2 -std=c++17 -fPIC -fvisibility=hidden -shared -s -ldl "-I$env:JAVA_HOME/include" "-I$PSScriptRoot/cross/linux-x86_64" "$PSScriptRoot/encode.cpp" -o "$dest/libdirector_nv.so"
if ($LASTEXITCODE) { throw "Zig returned $LASTEXITCODE" }
