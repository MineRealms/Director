param(
    [string]$Gson,
    [switch]$CheckPrototype
)

$ErrorActionPreference = 'Stop'
$director = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
if (-not $Gson) {
    $workspace = Split-Path -Parent $director
    $gsonCache = Join-Path $workspace 'work/gradle-home/caches/modules-2/files-2.1/com.google.code.gson/gson/2.10.1'
    if (Test-Path -LiteralPath $gsonCache) {
        $Gson = Get-ChildItem -LiteralPath $gsonCache -Recurse -File -Filter 'gson-2.10.1.jar' |
            Select-Object -First 1 -ExpandProperty FullName
    }
}
if (-not $Gson) {
    throw 'Pass the local Gson 2.10.1 JAR path with -Gson.'
}
$gsonPath = (Resolve-Path -LiteralPath $Gson).Path
$sources = @(
    Join-Path $director 'common/src/main/java/director/timeline/Shot.java'
    Join-Path $director 'common/src/main/java/director/timeline/Overlay.java'
    Join-Path $director 'common/src/main/java/director/timeline/OverlayJson.java'
    Join-Path $director 'common/src/main/java/director/timeline/ShotJson.java'
    Join-Path $PSScriptRoot 'TimelineTest.java'
)
$scratch = (Resolve-Path -LiteralPath ([IO.Path]::GetTempPath())).Path
$classes = Join-Path $scratch ('director-timeline-' + [Guid]::NewGuid().ToString('N'))
[IO.Directory]::CreateDirectory($classes) | Out-Null
try {
    & javac --release 17 -encoding UTF-8 -Xlint:all -cp $gsonPath -d $classes @sources
    if ($LASTEXITCODE -ne 0) {
        throw "Timeline compilation failed ($LASTEXITCODE)."
    }
    $classpath = $classes + [IO.Path]::PathSeparator + $gsonPath
    $testArguments = @()
    if ($CheckPrototype) {
        $prototype = Join-Path $director 'research/kubejs/client_scripts/director/orbit.js'
        $json = & node -e 'globalThis.Director = { submit: console.log }; require(process.argv[1]);' $prototype
        if ($LASTEXITCODE -ne 0 -or -not $json) {
            throw 'The prototype did not submit a shot.'
        }
        $testArguments += $json
    }
    & java -cp $classpath director.timeline.TimelineTest @testArguments
    if ($LASTEXITCODE -ne 0) {
        throw "Timeline tests failed ($LASTEXITCODE)."
    }
} finally {
    $resolved = (Resolve-Path -LiteralPath $classes).Path
    if ((Split-Path -Parent $resolved) -eq $scratch -and
        (Split-Path -Leaf $resolved) -match '^director-timeline-[a-f0-9]{32}$') {
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}
