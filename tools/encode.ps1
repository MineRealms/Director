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
$limit = if ($info.clock -eq 'live' -and $info.uncapped -eq 'true') { 999999 } else { [Math]::Max(3600, 1800 * $fps) }
if ($fps -lt 1 -or $fps -gt 60 -or $count -lt 1 -or $count -gt $limit) { throw 'Invalid sequence header' }
for ($i = 0; $i -lt $count; $i++) {
    $file = [IO.Path]::Combine($folder, ('{0:D6}.png' -f $i))
    if (![IO.File]::Exists($file)) { throw "Missing frame $file" }
}
if (!$Output) { $Output = "$folder.mp4" }
$sourceArgs = @('-framerate', $fps, '-start_number', 0, '-i', (Join-Path $folder '%06d.png'))
$timingArgs = @()
$manifest = $null
try {
    if ($info.clock -eq 'live') {
        # Generate the manifest from numeric timestamps and local frame numbers only.
        $times = [IO.File]::ReadAllLines((Join-Path $folder 'timestamps-us.txt'))
        if ($times.Length -ne $count + 1 -or $times[0] -ne '0' -or
                $times[$count] -ne $info.durationUs -or [long]$info.durationUs -gt 3600000001) {
            throw 'Invalid live sequence duration or frame count'
        }
        $manifest = Join-Path $folder ([IO.Path]::GetRandomFileName())
        $writer = [IO.StreamWriter]::new($manifest, $false, [Text.Encoding]::ASCII)
        try {
            $writer.WriteLine('ffconcat version 1.0')
            for ($i = 0; $i -lt $count; $i++) {
                if ($times[$i + 1] -notmatch '^[0-9]{1,10}$') { throw 'Invalid timestamp' }
                $delta = [long]$times[$i + 1] - [long]$times[$i]
                if ($delta -le 0) { throw 'Non-increasing live timestamps' }
                $writer.WriteLine(('file {0:D6}.png' -f $i))
                $writer.WriteLine('option framerate 1000000')
                $writer.WriteLine(('duration ' + ($delta / 1000000.0).ToString('F6', [Globalization.CultureInfo]::InvariantCulture)))
            }
        } finally { $writer.Dispose() }
        # concat positions the next packet. Set the last packet duration explicitly so a
        # one-frame clip or a long final hold needs no duplicate sentinel frame.
        $sourceArgs = @('-f', 'concat', '-safe', 0, '-i', $manifest)
        $tail = "setts=duration=if(eq(N\,$($count - 1))\,$delta\,DURATION)"
        $timingArgs = @('-fps_mode','passthrough','-enc_time_base','1:1000000','-bf',0,
            '-bsf:v',$tail,'-video_track_timescale',1000000,'-movie_timescale',1000000)
    }
    & $FFmpeg -nostdin -hide_banner -loglevel error -n @sourceArgs -frames:v $count -vf 'pad=ceil(iw/2)*2:ceil(ih/2)*2' -c:v libx264 -preset fast -threads 3 -crf 16 -pix_fmt yuv420p @timingArgs -movflags +faststart $Output
    if ($LASTEXITCODE -ne 0) { throw 'Video encoding failed' }
} finally {
    if ($manifest) { Remove-Item -LiteralPath $manifest -Force -ErrorAction SilentlyContinue }
}
Get-Item -LiteralPath $Output
