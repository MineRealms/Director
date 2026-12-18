param([Parameter(Mandatory)][string]$Gson)
$ErrorActionPreference = 'Stop'
$project = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$src = "$project/common/src/main/java/director"
$classes = "$project/build/tests/playback"
$cp = @($classes, $Gson) -join [IO.Path]::PathSeparator
& "$PSScriptRoot/timeline/verify.ps1" -Gson $Gson
& javac -proc:none -encoding UTF-8 --release 17 -cp $Gson -d $classes "$src/timeline/Shot.java" "$src/timeline/ShotJson.java" "$src/editor/EditProject.java" "$src/editor/ProjectFiles.java" "$src/Playback.java" "$src/script/ScriptSubmissions.java" "$src/script/ScriptWatch.java" "$PSScriptRoot/PlaybackTest.java" "$PSScriptRoot/ScriptBridgeTest.java" "$PSScriptRoot/EditorTest.java"
if ($LASTEXITCODE -ne 0) { throw 'Compile failed' }
& java -cp $cp director.PlaybackTest "$project/common/src/main/resources/assets/director/shots/reveal.json"
if ($LASTEXITCODE -ne 0) { throw 'Playback test failed' }
& java -cp $cp director.EditorTest
if ($LASTEXITCODE -ne 0) { throw 'Editor test failed' }
& java -cp $cp director.script.ScriptBridgeTest
if ($LASTEXITCODE -ne 0) { throw 'Script test failed' }
& javac -proc:none -encoding UTF-8 --release 17 -d $classes "$src/clock/FrameClock.java" "$src/replay/Tape.java" "$PSScriptRoot/FrameClockTest.java" "$PSScriptRoot/ReplayTapeTest.java"
if ($LASTEXITCODE -ne 0) { throw 'Clock and tape compilation failed' }
foreach($test in 'director.clock.FrameClockTest','director.replay.ReplayTapeTest') {
    & java -cp $classes $test
    if ($LASTEXITCODE -ne 0) { throw "$test failed" }
}
