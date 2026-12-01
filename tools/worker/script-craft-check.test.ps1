$ErrorActionPreference = 'Stop'
$tool = Join-Path $PSScriptRoot 'script-craft-check.ps1'
$windowsPowerShell = Join-Path $PSHOME 'powershell.exe'
$utf8 = [Text.UTF8Encoding]::new($false, $true)
$tempRoot = (Get-Item -LiteralPath ([IO.Path]::GetTempPath())).FullName
$root = Join-Path $tempRoot ('ai-studio-craft-check-test-' + [Guid]::NewGuid().ToString('N'))
$dash = [string][char]0x2014

function Get-Hash([string]$text) {
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        return ([BitConverter]::ToString($sha.ComputeHash($utf8.GetBytes($text)))).Replace('-', '').ToLowerInvariant()
    } finally {
        $sha.Dispose()
    }
}

function Write-Json([string]$path, $value) {
    [IO.File]::WriteAllText($path, ($value | ConvertTo-Json -Depth 10), $utf8)
}

function New-Request([string]$name, [string]$stage, [string]$version, [string]$text, [string]$sha) {
    if (-not $sha) { $sha = Get-Hash $text }
    $path = Join-Path $root $name
    Write-Json $path ([ordered]@{
        identity = [ordered]@{ requestId = 2; stage = $stage; attempt = 1 }
        instructions = $text; instructionsSha256 = $sha; instructionsVersion = $version
    })
    return $path
}

function New-Result([string]$name, [string]$stage, [string]$intent, [int]$requestId = 2) {
    $path = Join-Path $root $name
    $payload = ([ordered]@{ editorialIntent = $intent; language = 'en-US' } | ConvertTo-Json -Compress)
    Write-Json $path ([ordered]@{ identity = [ordered]@{ requestId = $requestId; stage = $stage; attempt = 1 }
        payload = $payload })
    return $path
}

function Assert-Check([string]$label, [int]$code, [string]$expect, [string[]]$arguments) {
    $ErrorActionPreference = 'Continue'
    $output = (& $windowsPowerShell -NoProfile -ExecutionPolicy Bypass -File $tool @arguments 2>&1 | Out-String)
    $ErrorActionPreference = 'Stop'
    if ($LASTEXITCODE -ne $code -or -not $output.Contains($expect)) {
        throw "$label expected exit $code with '$expect'. Got $($LASTEXITCODE): $output"
    }
}

New-Item -ItemType Directory -Path $root | Out-Null
try {
    $craft = "rules`n# SCRIPT craft`nCraft version: ifnova-script-craft-1. Ideas adapted.`nmore $dash text"
    $v2 = New-Request 'v2.json' 'SCRIPT' 'worker-instructions-10+ifnova-strategy-2' $craft
    Assert-Check 'applied' 0 'status=APPLIED' @('-Request', $v2)
    Assert-Check 'craft version' 0 'craftVersion=ifnova-script-craft-1' @('-Request', $v2)

    $good = New-Result 'good.json' 'SCRIPT' "Hook: Contradiction $dash the belief is shown, then corrected. Ends on eye contact."
    Assert-Check 'hook recorded' 0 'hookPattern=Contradiction' @('-Request', $v2, '-Result', $good)
    $ascii = New-Result 'ascii.json' 'SCRIPT' 'Hook: The Question - asked by the character. Distinct angle.'
    Assert-Check 'ascii dash' 0 'hookPattern=The Question' @('-Request', $v2, '-Result', $ascii)
    $missing = New-Result 'missing.json' 'SCRIPT' 'The stargazer tries to peek behind a marked ball.'
    Assert-Check 'hook missing' 3 'status=HOOK_RECORD_MISSING' @('-Request', $v2, '-Result', $missing)
    $other = New-Result 'other.json' 'SCRIPT' "Hook: The Reveal $dash shown." 3
    Assert-Check 'other request' 1 'result identity differs' @('-Request', $v2, '-Result', $other)

    $v1 = New-Request 'v1.json' 'SCRIPT' 'worker-instructions-6+ifnova-strategy-1' "rules`n# SCRIPT strategy (IFNOVA, v1)"
    Assert-Check 'v1 not applied' 2 'status=NOT_APPLIED' @('-Request', $v1)
    $scenes = New-Request 'scenes.json' 'SCENES' 'worker-instructions-10+ifnova-strategy-2' $craft
    Assert-Check 'not script' 2 'status=NOT_APPLICABLE' @('-Request', $scenes)
    $tampered = New-Request 'tampered.json' 'SCRIPT' 'worker-instructions-10+ifnova-strategy-2' $craft ('0' * 64)
    Assert-Check 'hash mismatch' 1 'do not match instructionsSha256' @('-Request', $tampered)
    $twice = New-Request 'twice.json' 'SCRIPT' 'worker-instructions-10+ifnova-strategy-2' ($craft + "`n" + $craft)
    Assert-Check 'duplicated craft' 2 'status=NOT_APPLIED' @('-Request', $twice)
    $bad = Join-Path $root 'bad.json'
    [IO.File]::WriteAllBytes($bad, [byte[]](0x7B, 0xC3, 0x28, 0x7D))
    Assert-Check 'invalid utf8' 1 'status=INVALID' @('-Request', $bad)

    Write-Output 'script-craft-check tests passed'
} finally {
    Remove-Item -LiteralPath $root -Recurse -Force
}
