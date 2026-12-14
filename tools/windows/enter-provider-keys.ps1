param([string]$Root = 'C:/AI-Studio')

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/common.ps1"
$Host.UI.RawUI.WindowTitle = 'AI Studio - Provider Keys'
foreach ($name in $Keys.Keys) {
    if (!(Test-Path -LiteralPath (Join-Path $Secrets $Keys[$name]) -PathType Leaf)) {
        & "$PSScriptRoot/set-provider-key.ps1" -Root $Root -Name $name
    }
}
& "$PSScriptRoot/check-env.ps1" -Root $Root -Auth | Format-Table
