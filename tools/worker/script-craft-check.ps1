<#
.SYNOPSIS
Read-only check that an IFNOVA SCRIPT request was issued with the script craft, and that a result recorded its hook choice.

.DESCRIPTION
Reads a Worker request file (requestScript/<name>.json) and optionally the matching result envelope
(resultScript/<name>.json). It never writes, moves or renames anything.

Exit codes:
  0  craft applied (and, with -Result, the hook choice is recorded at the start of editorialIntent)
  1  invalid input: unreadable file, not strict UTF-8, instruction hash mismatch, or result for another request
  2  not applicable: not a SCRIPT request, or a request frozen without the craft (for example ifnova-strategy-1)
  3  craft applied but the result's editorialIntent does not start with "Hook: <pattern>"
#>
param(
    [Parameter(Mandatory = $true)][string]$Request,
    [string]$Result
)
$ErrorActionPreference = 'Stop'
$utf8 = [Text.UTF8Encoding]::new($false, $true)

function Read-Json([string]$path) {
    try {
        $text = [IO.File]::ReadAllText((Resolve-Path -LiteralPath $path).Path, $utf8)
        return $text | ConvertFrom-Json
    } catch {
        Write-Output "status=INVALID"
        Write-Output ("reason=cannot read strict UTF-8 JSON: " + $path)
        exit 1
    }
}

function Get-Sha256([string]$text) {
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        return ([BitConverter]::ToString($sha.ComputeHash($utf8.GetBytes($text)))).Replace('-', '').ToLowerInvariant()
    } finally {
        $sha.Dispose()
    }
}

$req = Read-Json $Request
$stage = [string]$req.identity.stage
$version = [string]$req.instructionsVersion
Write-Output ("request=" + (Split-Path -Leaf $Request))
Write-Output ("stage=" + $stage)
Write-Output ("instructionsVersion=" + $version)
Write-Output ("instructionsSha256=" + [string]$req.instructionsSha256)

$text = [string]$req.instructions
if ((Get-Sha256 $text) -ne [string]$req.instructionsSha256) {
    Write-Output "status=INVALID"
    Write-Output "reason=instructions do not match instructionsSha256"
    exit 1
}
if ($stage -ne 'SCRIPT') {
    Write-Output "status=NOT_APPLICABLE"
    Write-Output "reason=not a SCRIPT request"
    exit 2
}
$strategy = if ($version -match '\+(ifnova-strategy-\d+)$') { $Matches[1] } else { '' }
$crafts = [regex]::Matches($text, 'Craft version: (ifnova-script-craft-\d+)\.')
Write-Output ("strategyVersion=" + $strategy)
if ($crafts.Count -ne 1) {
    Write-Output ("craftVersion=")
    Write-Output "status=NOT_APPLIED"
    Write-Output "reason=the frozen instructions of this request do not contain the script craft"
    exit 2
}
Write-Output ("craftVersion=" + $crafts[0].Groups[1].Value)

if (-not $Result) {
    Write-Output "status=APPLIED"
    exit 0
}
$res = Read-Json $Result
if (($req.identity | ConvertTo-Json -Compress -Depth 10) -ne ($res.identity | ConvertTo-Json -Compress -Depth 10)) {
    Write-Output "status=INVALID"
    Write-Output "reason=the result identity differs from the request identity"
    exit 1
}
$payload = $res.payload
if ($payload -is [string]) {
    try {
        $payload = $payload | ConvertFrom-Json
    } catch {
        Write-Output "status=INVALID"
        Write-Output "reason=the result payload is not JSON"
        exit 1
    }
}
$intent = [string]$payload.editorialIntent
$dashes = "-" + [char]0x2014 + [char]0x2013
if ($intent -match ("^Hook: ([^.`r`n]+?) [" + $dashes + "] ")) {
    Write-Output ("hookPattern=" + $Matches[1])
    Write-Output "status=APPLIED"
    exit 0
}
Write-Output "hookPattern="
Write-Output "status=HOOK_RECORD_MISSING"
Write-Output "reason=editorialIntent does not start with 'Hook: <pattern> - <reason>'"
exit 3
