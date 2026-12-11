param([string]$Root='C:\AI-Studio',[string]$Repository='https://github.com/Hjinsu/ai-studio.git',
 [string]$Revision='origin/feat/v2-05c-local-worker',[string]$SourceEnvironment,[string]$AudioSource,
 [string]$CharacterSource,[string]$ScratchRoot)
. "$PSScriptRoot/common.ps1"
foreach($dir in @('app','assets','config/secrets','data/database','data/exchange','data/scratch','data/generated','data/output','data/logs','data/research-verified','runtime','scripts','backup')) {
 New-Item -ItemType Directory -Force (Join-Path $Root $dir) | Out-Null
}
foreach($dir in @('config/secrets','backup','data/database','data/exchange')) { Protect-Directory (Join-Path $Root $dir) }
foreach($file in (Get-ChildItem $PSScriptRoot -File -Filter '*.ps1')) {
 $target=Join-Path $Root "scripts/$($file.Name)"
 if ($target -ne $file.FullName) { Copy-Item -LiteralPath $file.FullName -Destination $target -Force }
}
if (!(Test-Path -LiteralPath (Join-Path $App '.git'))) {
 git clone --no-hardlinks $Repository $App
 if ($LASTEXITCODE) { throw 'Clone failed.' }
 git -C $App switch --detach $Revision
 if ($LASTEXITCODE) { throw 'Source selection failed.' }
}
function Copy-Tree($from,$to) {
 if (Test-Path -LiteralPath $from) {
  robocopy.exe $from $to /E /XJ /COPY:DAT /R:1 /W:1 /NFL /NDL /NJH /NJS /NP /XC /XN /XO | Out-Null
  if ($LASTEXITCODE -ge 8) { throw 'Data copy failed.' }
 }
}
if ($SourceEnvironment) {
 foreach($name in @($Keys.Values)+@('db-root.pw','db-app.pw','db-migration.pw')) {
  $from=Join-Path $SourceEnvironment "secrets/$name"; $to=Join-Path $Secrets $name
  if ((Test-Path $from) -and !(Test-Path $to)) { [IO.File]::WriteAllText($to,(Read-Key $from),[Text.UTF8Encoding]::new($false)) }
 }
 $from=Join-Path $SourceEnvironment 'application-realtest.properties'
 $to=Join-Path $Secrets 'application-source.properties'
 if ((Test-Path $from) -and !(Test-Path $to)) { Copy-Item -LiteralPath $from -Destination $to }
 foreach($pair in @(@('storage','generated'),@('exchange','exchange'),@('research-verified','research-verified'))) {
  Copy-Tree (Join-Path $SourceEnvironment $pair[0]) (Join-Path $Root "data/$($pair[1])")
 }
}
if ($AudioSource) {
 $audioRoot=Join-Path $Root 'assets/audio'
 Copy-Tree $AudioSource $audioRoot
 $manifest=Get-Content (Join-Path $App 'tools/windows/ifnova-audio.sha256') -Raw
 foreach($entry in ($manifest.Trim() -split '\r?\n')) {
  $hash,$relative=$entry -split '  ',2
  if ((Get-FileHash -LiteralPath (Join-Path $audioRoot $relative)).Hash -ne $hash) {
   throw "Audio asset hash differs: $relative"
  }
 }
}
if ($CharacterSource) {
 $manifest=Join-Path $App 'docs/guides/nova-1.0-references.json'
 foreach($r in (Get-Content $manifest -Raw | ConvertFrom-Json).references) {
  $from=Join-Path $CharacterSource $r.file; $to=Join-Path $Root "assets/characters/$($r.file)"
  if ((Get-FileHash -LiteralPath $from).Hash -ne $r.sha256) { throw 'NOVA source hash differs.' }
  New-Item -ItemType Directory -Force (Split-Path $to) | Out-Null
  if (!(Test-Path $to)) { Copy-Item -LiteralPath $from -Destination $to }
  if ((Get-FileHash -LiteralPath $to).Hash -ne $r.sha256) { throw 'Existing NOVA file differs.' }
 }
 Copy-Item -LiteralPath $manifest -Destination (Join-Path $Root 'assets/characters/references.json') -Force
}
if (!$ScratchRoot) { $ScratchRoot=Join-Path $Root data/scratch }
New-Item -ItemType Directory -Force $ScratchRoot | Out-Null
$settings=Join-Path $Root config/installation.json
if (!(Test-Path $settings)) {
 @{dbPort=3320;backendPort=18090;frontendPort=5180;scratch=$ScratchRoot} | ConvertTo-Json | Set-Content $settings -Encoding UTF8
}
git -C $App rev-parse HEAD
