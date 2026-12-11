param(
 [string]$Root='C:\AI-Studio',
 [string]$Repository='https://github.com/Hjinsu/ai-studio.git',
 [string]$Revision,
 [Parameter(Mandatory)][string]$SourceEnvironment,
 [Parameter(Mandatory)][string]$ScratchRoot,
 [string]$ResourceRoot=(Join-Path $PSScriptRoot assets),
 [string]$DatabaseBackup,
 [int]$SourceDatabasePort=3320
)
$ErrorActionPreference='Stop'
if (!$Revision) { $Revision=(Get-Content (Join-Path $PSScriptRoot REVISION) -Raw).Trim() }
if ($Revision -notmatch '^[a-f0-9]{40}$') { throw 'A full Git commit SHA is required.' }
$SourceEnvironment=(Resolve-Path -LiteralPath $SourceEnvironment).Path
$ResourceRoot=(Resolve-Path -LiteralPath $ResourceRoot).Path
foreach($file in @('audio/library.json','characters/nova/1.0/reference.png')) {
 if (!(Test-Path -LiteralPath (Join-Path $ResourceRoot $file) -PathType Leaf)) {
  throw "The approved resource bundle must be extracted first: $file"
 }
}
foreach($name in @('db-root.pw','db-app.pw','db-migration.pw')) {
 if (!(Test-Path -LiteralPath (Join-Path $SourceEnvironment "secrets/$name") -PathType Leaf)) {
  throw "The PC-local database credential file is missing: $name"
 }
}
if (!$DatabaseBackup -and $SourceDatabasePort -eq 3320) {
 throw 'Provide a local backup when the source uses 3320, or specify an independently running source database on another port.'
}
foreach($port in @(3320,18090,5180)) {
 if (Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue) {
  throw "Standard port $port is occupied. Stop the original installation using its management script."
 }
}
if ($DatabaseBackup) { $DatabaseBackup=(Resolve-Path -LiteralPath $DatabaseBackup).Path }
& "$PSScriptRoot/setup.ps1" -Root $Root -Repository $Repository -Revision $Revision -SourceEnvironment $SourceEnvironment `
 -AudioSource (Join-Path $ResourceRoot audio) -CharacterSource (Join-Path $ResourceRoot characters) -ScratchRoot $ScratchRoot
$actual=git -C (Join-Path $Root app) rev-parse HEAD
if ($LASTEXITCODE -or $actual -ne $Revision) { throw 'Installed source differs from the bundle revision.' }
if (!$DatabaseBackup) {
 $backupOutput=& "$PSScriptRoot/backup.ps1" -Root $Root -SourcePort $SourceDatabasePort -SourceSecrets (Join-Path $SourceEnvironment secrets)
 $DatabaseBackup=$backupOutput | Select-Object -Last 1
}
& "$PSScriptRoot/init-db.ps1" -Root $Root -Backup $DatabaseBackup
& "$PSScriptRoot/start.ps1" -Root $Root -Build
