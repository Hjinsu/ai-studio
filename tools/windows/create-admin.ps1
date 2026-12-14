param([string]$Root='C:\AI-Studio',[string]$Login='admin')
. "$PSScriptRoot/common.ps1"
$cfg=Get-Content (Join-Path $Root config/installation.json) -Raw | ConvertFrom-Json
$db=Owned 'maria'
$listener=Get-NetTCPConnection -LocalPort $cfg.dbPort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
if (!$db -or !$listener -or $db.Id -ne $listener.OwningProcess) { throw 'Start the standard installation first.' }
$jar=Get-ChildItem (Join-Path $App backend/build/libs) -Filter '*.jar' | Where-Object Name -notlike '*-plain.jar' | Select-Object -First 1
if (!$jar) { throw 'Build first using start.ps1 -Build.' }
$saved=@{}
$vars=@{AI_STUDIO_DB_URL="jdbc:mariadb://127.0.0.1:$($cfg.dbPort)/ai_studio";
 AI_STUDIO_DB_USER='ai_studio_app';AI_STUDIO_DB_PASSWORD=(Read-Key (Join-Path $Secrets db-app.pw))}
try {
 foreach($key in $vars.Keys) {
  $saved[$key]=[Environment]::GetEnvironmentVariable($key,'Process')
  [Environment]::SetEnvironmentVariable($key,$vars[$key],'Process')
 }
 Write-Host 'Choose a new AI Studio password of at least 12 characters (maximum 72 UTF-8 bytes). Enter it twice at the hidden prompts.'
 & (Java21) -jar $jar.FullName admin create "--login=$Login" '--spring.profiles.active=local' '--spring.flyway.enabled=false' '--ai-studio.local-worker.enabled=false' '--ai-studio.production.executor.auto-start=false'
 if ($LASTEXITCODE) { throw "Administrator creation exited with code $LASTEXITCODE. See the reason printed above." }
} finally {
 foreach($key in $saved.Keys) { [Environment]::SetEnvironmentVariable($key,$saved[$key],'Process') }
}
