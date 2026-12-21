# Example: ./tools/encode.ps1 -Sequence 'D:\Minecraft\director\frames\reveal-...'
param(
    [Parameter(Mandatory)][string]$Sequence,
    [string]$Output,
    [string]$FFmpeg = 'ffmpeg'
)
$ErrorActionPreference = 'Stop'
$folder = (Resolve-Path -LiteralPath $Sequence).Path
if (!(Test-Path -LiteralPath (Join-Path $folder 'complete') -PathType Leaf)) {
    throw 'This shot is incomplete. No video written.'
}
$info = Get-Content -LiteralPath (Join-Path $folder 'sequence.txt') -Raw | ConvertFrom-StringData
$fps = [int]$info.fps
$count = [int]$info.frames
if ($fps -lt 1 -or $fps -gt 60 -or $count -lt 1 -or $count -gt [Math]::Max(3600, 1800 * $fps)) { throw 'Invalid sequence header' }
for ($i = 0; $i -lt $count; $i++) {
    $file = [IO.Path]::Combine($folder, ('{0:D6}.png' -f $i))
    if (![IO.File]::Exists($file)) { throw "Missing frame $file" }
}
if (!$Output) { $Output = "$folder.mp4" }
& $FFmpeg -nostdin -hide_banner -loglevel error -n -framerate $fps -start_number 0 -i (Join-Path $folder '%06d.png') -frames:v $count -vf 'pad=ceil(iw/2)*2:ceil(ih/2)*2' -c:v libx264 -preset fast -threads 3 -crf 16 -pix_fmt yuv420p -movflags +faststart $Output
if ($LASTEXITCODE -ne 0) { throw 'Video encoding failed' }
Get-Item -LiteralPath $Output
