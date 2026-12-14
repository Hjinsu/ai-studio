[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Video,
    [Parameter(Mandatory)][ValidatePattern('^[0-9a-fA-F]{64}$')][string]$ExpectedSha256,
    [Parameter(Mandatory)][ValidatePattern('^[0-9]+$')][string]$RequestId,
    [Parameter(Mandatory)][ValidatePattern('^[A-Za-z0-9_.-]+$')][string]$Subject,
    [Parameter(Mandatory)][string]$OutputDirectory,
    [ValidateRange(2, 12)][int]$FrameCount = 6,
    [string]$Ffmpeg = 'ffmpeg',
    [string]$Ffprobe = 'ffprobe'
)

$ErrorActionPreference = 'Stop'
$invariant = [Globalization.CultureInfo]::InvariantCulture
$source = Get-Item -LiteralPath $Video
if ($source.PSIsContainer) { throw 'Video must be a file.' }
$expected = $ExpectedSha256.ToLowerInvariant()
if ((Get-FileHash -LiteralPath $source.FullName -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) {
    throw 'Video does not match the expected SHA-256.'
}

$target = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputDirectory)
$parent = Split-Path -Parent $target
if ((Test-Path -LiteralPath $target) -or !(Test-Path -LiteralPath $parent -PathType Container)) {
    throw 'Use a new output directory under an existing local parent.'
}
$probe = & $Ffprobe -v error -select_streams v:0 -show_entries stream=duration -of json $source.FullName
if ($LASTEXITCODE -ne 0) { throw 'ffprobe failed.' }
$streams = @(($probe -join [Environment]::NewLine | ConvertFrom-Json).streams)
$duration = 0.0
if ($streams.Count -ne 1 -or ![double]::TryParse($streams[0].duration,
        [Globalization.NumberStyles]::Float, $invariant, [ref]$duration) -or
        [double]::IsNaN($duration) -or [double]::IsInfinity($duration) -or $duration -le 0) {
    throw 'A video stream with a finite positive duration is required.'
}

$staging = Join-Path $parent ('.vision-frames-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $staging | Out-Null
try {
    $frames = @(for ($i = 0; $i -lt $FrameCount; $i++) {
        $at = $duration * $i / $FrameCount
        $name = 'frame-{0:D2}.jpg' -f $i
        $file = Join-Path $staging $name
        $argsForFrame = @('-hide_banner', '-loglevel', 'error', '-nostdin', '-n', '-ss',
            $at.ToString('0.######', $invariant), '-i', $source.FullName, '-map', '0:v:0',
            '-frames:v', '1', '-vf', 'scale=-2:640:flags=lanczos', '-q:v', '3', '-update', '1', $file)
        & $Ffmpeg @argsForFrame
        if ($LASTEXITCODE -ne 0 -or !(Test-Path -LiteralPath $file -PathType Leaf) -or
            (Get-Item -LiteralPath $file).Length -eq 0) {
            throw "Could not extract $name."
        }
        [ordered]@{
            file = $name
            seekMilliseconds = [long][math]::Round($at * 1000)
            sha256 = (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant()
        }
    })
    if ((Get-FileHash -LiteralPath $source.FullName -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) {
        throw 'Video changed during extraction.'
    }
    $manifest = [ordered]@{
        schema = 'vision-frame-input-1'
        requestId = $RequestId
        subject = $Subject
        videoSha256 = $expected
        frames = $frames
        audio = 'NOT_EVALUATED'
        continuousMotion = 'NOT_EVALUATED'
        visionVerdict = 'NOT_EVALUATED'
    }
    $manifestPath = Join-Path $staging 'manifest.json'
    [IO.File]::WriteAllText($manifestPath, ($manifest | ConvertTo-Json -Depth 5), [Text.UTF8Encoding]::new($false))
    [IO.Directory]::Move($staging, $target)
    Get-FileHash -LiteralPath (Join-Path $target 'manifest.json') -Algorithm SHA256
} catch {
    Write-Warning "Frame package incomplete at $staging."
    throw
}
