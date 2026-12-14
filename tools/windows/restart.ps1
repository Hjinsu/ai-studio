param([string]$Root='C:\AI-Studio',[switch]$Build)
& "$PSScriptRoot/stop.ps1" -Root $Root
& "$PSScriptRoot/start.ps1" -Root $Root -Build:$Build
