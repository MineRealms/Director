param([Parameter(Mandatory)][string]$Gson)
$ErrorActionPreference = 'Stop'
$project = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$src = "$project/common/src/main/java/director"
$classes = "$project/build/tests/playback"
$cp = @($classes, $Gson) -join [IO.Path]::PathSeparator
& "$PSScriptRoot/timeline/verify.ps1" -Gson $Gson
& javac -proc:none -encoding UTF-8 --release 17 -cp $Gson -d $classes "$src/timeline/Shot.java" "$src/timeline/Overlay.java" "$src/timeline/OverlayJson.java" "$src/timeline/ShotJson.java" "$src/editor/EditProject.java" "$src/editor/ProjectFiles.java" "$src/Playback.java" "$src/script/ActorScript.java" "$src/script/ScriptSubmissions.java" "$src/script/ScriptWatch.java" "$PSScriptRoot/PlaybackTest.java" "$PSScriptRoot/ScriptBridgeTest.java" "$PSScriptRoot/EditorTest.java"
if ($LASTEXITCODE -ne 0) { throw 'Compile failed' }
& java -cp $cp director.PlaybackTest "$project/common/src/main/resources/assets/director/shots/reveal.json"
if ($LASTEXITCODE -ne 0) { throw 'Playback test failed' }
& java -cp $cp director.EditorTest
if ($LASTEXITCODE -ne 0) { throw 'Editor test failed' }
& java -cp $cp director.script.ScriptBridgeTest
if ($LASTEXITCODE -ne 0) { throw 'Script test failed' }
$checks = @(
    "$src/clock/FrameClock.java", "$PSScriptRoot/FrameClockTest.java"
    "$src/clock/LiveClock.java", "$PSScriptRoot/LiveClockTest.java"
    "$src/capture/ExportPlan.java", "$PSScriptRoot/ExportPlanTest.java"
    "$src/replay/Tape.java", "$PSScriptRoot/ReplayTapeTest.java"
    "$src/replay/ReplayMotion.java", "$PSScriptRoot/ReplayMotionTest.java"
)
& javac -proc:none -encoding UTF-8 --release 17 -d $classes @checks
if ($LASTEXITCODE -ne 0) { throw 'Clock, export and replay compilation failed' }
foreach($test in 'director.clock.FrameClockTest','director.clock.LiveClockTest','director.capture.ExportPlanTest','director.replay.ReplayTapeTest','director.replay.ReplayMotionTest') {
    & java -cp $classes $test
    if ($LASTEXITCODE -ne 0) { throw "$test failed" }
}
