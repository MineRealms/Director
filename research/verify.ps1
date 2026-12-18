# Run with JDK 21. Supply local jar files, not a game instance or a live save.
param(
    [Parameter(Mandatory)][ValidateSet('forge', 'neo')][string]$Loader,
    [Parameter(Mandatory)][string]$KubeJS,
    [Parameter(Mandatory)][string]$Rhino,
    [Parameter(Mandatory)][string]$Gson,
    [Parameter(Mandatory)][string]$Lang3
)
$ErrorActionPreference = 'Stop'
foreach ($file in @($KubeJS, $Rhino, $Gson, $Lang3)) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing jar $file" }
}
$target = if ($Loader -eq 'forge') { 17 } else { 21 }
$classes = Join-Path $PSScriptRoot "../build/$Loader"
$runtime = @($Gson, $Lang3, $Rhino) -join [IO.Path]::PathSeparator
$compile = @($runtime, $KubeJS) -join [IO.Path]::PathSeparator
$sources = @(
    "$PSScriptRoot/common/director/ShotBank.java"
    "$PSScriptRoot/$Loader/director/DirectorPlugin.java"
    "$PSScriptRoot/$Loader/test/Engine.java"
    "$PSScriptRoot/test/ReloadTest.java"
)
& javac -proc:none --release $target -encoding UTF-8 -cp $compile -d $classes @sources
if ($LASTEXITCODE -ne 0) { throw "KubeJS $Loader adapter compile failed" }
# KubeJS has game dependencies. Only the Rhino bridge and the shot data run in this offline test.
& java -cp (@($classes, $runtime) -join [IO.Path]::PathSeparator) test.ReloadTest "$PSScriptRoot/kubejs/client_scripts/director/orbit.js"
if ($LASTEXITCODE -ne 0) { throw "$Loader offline test failed" }
