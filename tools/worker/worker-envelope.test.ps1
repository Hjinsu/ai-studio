$ErrorActionPreference = 'Stop'
$tool = Join-Path $PSScriptRoot 'worker-envelope.ps1'
$windowsPowerShell = Join-Path $PSHOME 'powershell.exe'
$utf8 = [Text.UTF8Encoding]::new($false, $true)
$utf8Bom = [Text.UTF8Encoding]::new($true, $true)
$tempRoot = (Get-Item -LiteralPath ([IO.Path]::GetTempPath())).FullName
$root = Join-Path $tempRoot ('ai-studio-envelope-test-' + [Guid]::NewGuid().ToString('N'))
$name = '7-1-2.json'
$request = Join-Path $root "requestScript/$name"
$draft = Join-Path $root "draftScript/$name"
$result = Join-Path $root "resultScript/$name"
$payload = Join-Path $root 'payload.json'

function Get-Hash([string]$text) {
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        return ([BitConverter]::ToString($sha.ComputeHash($utf8.GetBytes($text)))).Replace('-', '').ToLowerInvariant()
    } finally {
        $sha.Dispose()
    }
}

function Invoke-Envelope([string]$kind) {
    $arguments = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $tool, '-RequestId', '123',
                  '-Request', $request, '-Kind', $kind, '-Payload', $payload)
    if ($kind -eq 'result') { $arguments += @('-Draft', $draft) }
    $ErrorActionPreference = 'Continue'
    $output = & $windowsPowerShell @arguments 2>&1
    return @{ Code = $LASTEXITCODE; Output = ($output | Out-String) }
}

function Assert-Refused([string]$kind, [string]$reason, [string]$target) {
    $reply = Invoke-Envelope $kind
    if ($reply.Code -ne 1 -or $reply.Output -notmatch [regex]::Escape($reason) -or
            $reply.Output.Contains('payloadSha256=') -or (Test-Path -LiteralPath $target)) {
        throw "Expected refusal without an envelope or hash. Got $($reply.Code): $($reply.Output)"
    }
    if (Get-ChildItem -LiteralPath (Split-Path -Parent $target) -Force -Filter '.envelope-*.tmp') {
        throw 'A temporary envelope remained after refusal'
    }
}

try {
    foreach ($folder in 'requestScript', 'draftScript', 'resultScript') {
        New-Item -ItemType Directory -Path (Join-Path $root $folder) | Out-Null
    }

    $inputJson = '{}'
    $requestEnvelope = @{
        schemaVersion = 1; type = 'requestScript'; input = $inputJson
        identity = [ordered]@{
            schemaVersion = 1; requestId = 123; stepId = 4; jobId = 7; attempt = 1; epoch = 2
            stage = 'RESEARCH'; inputSha256 = (Get-Hash $inputJson)
        }
        output = @{ draft = "draftScript/$name"; review = "resultScript/$name" }
    } | ConvertTo-Json -Depth 5 -Compress
    [IO.File]::WriteAllText($request, $requestEnvelope, $utf8)

    # Malformed byte inside a JSON string. Replacement decoding would turn this into valid JSON.
    $invalid = [byte[]](123,34,97,34,58,34,255,34,125)
    [IO.File]::WriteAllBytes($payload, $invalid)
    Assert-Refused 'draft' 'Payload file must be valid UTF-8' $draft
    [IO.File]::WriteAllBytes($request, $invalid)
    Assert-Refused 'draft' 'Request file must be valid UTF-8' $draft
    [IO.File]::WriteAllText($request, $requestEnvelope, $utf8)

    $hangul = [string][char]0xd55c
    $emoji = [char]::ConvertFromUtf32(0x1f600)
    $raw = ' { "\uD83D\uDE00": "\/<>", "\uE000": true, "a": [-0, null, "' + $hangul + $emoji + '"] } '
    $expected = '{"a":[0,null,"' + $hangul + $emoji + '"],"' + [char]0xe000 + '":true,"' + $emoji + '":"/<>"}'
    [IO.File]::WriteAllText($payload, $raw, $utf8Bom)
    $draftReply = Invoke-Envelope 'draft'
    if ($draftReply.Code -ne 0) { throw "Draft generation failed: $($draftReply.Output)" }
    $draftJson = [IO.File]::ReadAllText($draft, $utf8)
    $draftEnvelope = $draftJson | ConvertFrom-Json
    if ($draftEnvelope.payload -cne $expected -or $draftEnvelope.payloadSha256 -cne (Get-Hash $expected)) {
        throw 'Draft payload or canonical hash mismatch'
    }

    [IO.File]::WriteAllText($payload, $raw, [Text.Encoding]::Unicode)
    Assert-Refused 'result' 'Payload file must be valid UTF-8' $result
    [IO.File]::WriteAllText($payload, $raw, $utf8)
    [IO.File]::WriteAllBytes($draft, $invalid)
    Assert-Refused 'result' 'Draft file must be valid UTF-8' $result
    $draftEnvelope.identity.epoch = 3
    [IO.File]::WriteAllText($draft, ($draftEnvelope | ConvertTo-Json -Depth 5 -Compress), $utf8)
    Assert-Refused 'result' 'The draft belongs to another request' $result

    [IO.File]::WriteAllText($draft, $draftJson, $utf8)
    $resultReply = Invoke-Envelope 'result'
    if ($resultReply.Code -ne 0) { throw "Review generation failed: $($resultReply.Output)" }
    $review = [IO.File]::ReadAllText($result, $utf8) | ConvertFrom-Json
    if ($review.payload -cne $expected -or $review.payloadSha256 -cne (Get-Hash $expected) -or
            $review.draftSha256 -cne $draftEnvelope.payloadSha256 -or $review.identity.epoch -ne 2) {
        throw 'Review payload, canonical hash or draft lineage mismatch'
    }
    Write-Output 'PASS: strict decoding of all input files, UTF-8 BOM, canonical JSON hashes, and draft lineage'
} finally {
    if (Test-Path -LiteralPath $root) {
        $resolved = (Resolve-Path -LiteralPath $root).Path
        if ((Split-Path -Parent $resolved).TrimEnd('\') -ine $tempRoot.TrimEnd('\') -or
                (Split-Path -Leaf $resolved) -notmatch '^ai-studio-envelope-test-[0-9a-f]{32}$') {
            throw 'Unexpected test directory'
        }
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}
