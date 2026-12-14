param([string]$Root='C:\AI-Studio',[int]$DatabasePort,[int]$BackendPort,[int]$FrontendPort,[switch]$Build)
. "$PSScriptRoot/common.ps1"
$cfg=Get-Content (Join-Path $Root config/installation.json) -Raw | ConvertFrom-Json
if (!$DatabasePort) { $DatabasePort=$cfg.dbPort }; if (!$BackendPort) { $BackendPort=$cfg.backendPort }; if (!$FrontendPort) { $FrontendPort=$cfg.frontendPort }
if ($Build) {
 Push-Location $App
 try { .\gradlew.bat :backend:bootJar; if ($LASTEXITCODE) { throw 'Backend build failed.' } } finally { Pop-Location }
 Push-Location (Join-Path $App frontend)
 try { npm.cmd ci; if ($LASTEXITCODE) { throw 'Frontend install failed.' } } finally { Pop-Location }
}
$jar=Get-ChildItem (Join-Path $App backend/build/libs) -Filter '*.jar' | Where-Object Name -notlike '*-plain.jar' | Select-Object -First 1
$frontend=Join-Path $App frontend
if (!$jar -or !(Test-Path (Join-Path $frontend 'node_modules/vite/bin/vite.js'))) { throw 'Build first using start.ps1 -Build.' }
$db=Join-Path $Root data/database
foreach($pair in @(@('maria',$DatabasePort),@('backend',$BackendPort),@('frontend',$FrontendPort))) {
 $listener=Get-NetTCPConnection -LocalPort $pair[1] -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
 $ours=Owned $pair[0]
 if ($listener -and (!$ours -or $ours.Id -ne $listener.OwningProcess)) { throw "Port $($pair[1]) is owned by another installation." }
}
if (!(Owned 'maria')) {
 Start-Owned maria (Join-Path $Maria 'mariadbd.exe') "--defaults-file=`"$db/my.ini`" --bind-address=127.0.0.1 --port=$DatabasePort" $db | Out-Null
 for($i=0;$i -lt 30;$i++) {
  if (Get-NetTCPConnection -LocalPort $DatabasePort -State Listen -ErrorAction SilentlyContinue) { break }
  Start-Sleep 1
 }
}
Maria 'mariadb-admin' $DatabasePort @('-u','root','ping') (Join-Path $Secrets db-root.pw)
if (!(Owned 'backend')) {
 $saved=@{}
 $vars=[ordered]@{AI_STUDIO_DB_URL="jdbc:mariadb://127.0.0.1:$DatabasePort/ai_studio";
   AI_STUDIO_DB_USER='ai_studio_app';AI_STUDIO_DB_PASSWORD=(Read-Key (Join-Path $Secrets db-app.pw))}
 foreach($key in $Keys.Keys) { if (Test-Path (Join-Path $Secrets $Keys[$key])) { $vars[$key]=Read-Key (Join-Path $Secrets $Keys[$key]) } }
 try {
  foreach($key in $vars.Keys) {
   $saved[$key]=[Environment]::GetEnvironmentVariable($key,'Process')
   [Environment]::SetEnvironmentVariable($key,$vars[$key],'Process')
  }
  $props=Join-Path $Secrets 'application-source.properties'
  $arguments=@('-jar',('"{0}"' -f $jar.FullName),'--spring.profiles.active=local','--spring.flyway.enabled=false',
   "--server.port=$BackendPort",'--server.address=127.0.0.1','--ai-studio.local-worker.enabled=false',
   '--ai-studio.production.media.real-dispatch-enabled=false','--ai-studio.production.executor.auto-start=false')
  if (Test-Path $props) { $arguments+=('"--spring.config.additional-location=file:{0}"' -f $props.Replace('\','/')) }
  $paths=[ordered]@{'production.worker.exchange-root'='data/exchange';'production.media.storage-root'='data/generated';
    'production.research.verified-documents-root'='data/research-verified';'production.media.audio-library-root'='assets/audio';
    'production.media.character-reference-root'='assets/characters'}
  foreach($key in $paths.Keys) { $arguments+=('"--ai-studio.{0}={1}"' -f $key,(Join-Path $Root $paths[$key]).Replace('\','/')) }
  $arguments+=('"--ai-studio.production.media.scratch-root={0}"' -f $cfg.scratch)
  Start-Owned backend (Java21) ($arguments -join ' ') $App | Out-Null
 } finally { foreach($key in $saved.Keys) { [Environment]::SetEnvironmentVariable($key,$saved[$key],'Process') } }
}
Wait-Http "http://127.0.0.1:$BackendPort/actuator/health"
if (!(Owned 'frontend')) {
 $prior=$env:AI_STUDIO_BACKEND_URL
 try {
  $env:AI_STUDIO_BACKEND_URL="http://127.0.0.1:$BackendPort"
  Start-Owned frontend (Get-Command node.exe).Source "node_modules/vite/bin/vite.js --host 127.0.0.1 --port $FrontendPort --strictPort" $frontend | Out-Null
 } finally { $env:AI_STUDIO_BACKEND_URL=$prior }
}
Wait-Http "http://127.0.0.1:$FrontendPort/"
"Backend http://127.0.0.1:$BackendPort/actuator/health"
"Frontend http://127.0.0.1:$FrontendPort/"
