param([string]$Root='C:\AI-Studio',[Parameter(Mandatory)][string]$Backup,[int]$Port=3320)
. "$PSScriptRoot/common.ps1"
$dump=Join-Path $Backup ai_studio.sql
if ((Get-FileHash -LiteralPath $dump).Hash -ne (Get-Content (Join-Path $Backup ai_studio.sha256) -Raw).Trim()) { throw 'Backup SHA-256 differs.' }
$key=Join-Path $Secrets db-root.pw
$exists=Maria mariadb $Port @('-u','root','-NB','-e',"SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name='ai_studio'") $key
if ($exists -ne '0') { throw 'Restore requires a fresh database instance with no ai_studio schema.' }
foreach($file in @($dump,(Join-Path $Backup 'accounts.sql'))) {
 $path=$file.Replace('\','/')
 Maria mariadb $Port @('-u','root','-e',"source $path") $key | Out-Null
}
'Restored ai_studio and its app and migration grants.'
