param([string]$Root='C:\AI-Studio',[int]$DatabasePort)
. "$PSScriptRoot/common.ps1"
if (!$DatabasePort) { $DatabasePort=(Get-Content (Join-Path $Root config/installation.json) -Raw | ConvertFrom-Json).dbPort }
foreach($name in @('frontend','backend')) {
 $process=Owned $name
 if ($process) { Stop-Process -Id $process.Id; Wait-Process -Id $process.Id -ErrorAction SilentlyContinue }
}
$database=Owned 'maria'
if ($database) {
 $listener=Get-NetTCPConnection -LocalPort $DatabasePort -State Listen -ErrorAction SilentlyContinue |
  Where-Object OwningProcess -eq $database.Id
 if (!$listener) { throw 'Tracked database does not own the requested port.' }
 Maria 'mariadb-admin' $DatabasePort @('-u','root','shutdown') (Join-Path $Secrets db-root.pw)
}
