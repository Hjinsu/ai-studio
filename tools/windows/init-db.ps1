param([string]$Root='C:\AI-Studio',[int]$Port=3320,[string]$Backup)
. "$PSScriptRoot/common.ps1"
$dir=Join-Path $Root 'data/database'
if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) { throw 'Database port already in use.' }
if (Get-ChildItem -LiteralPath $dir -Force | Select-Object -First 1) { throw 'Database directory must be empty.' }
& (Join-Path $Maria 'mariadb-install-db.exe') "--datadir=$dir" "--port=$Port"
if ($LASTEXITCODE) { throw 'Database initialization failed.' }
$key=Join-Path $Secrets db-root.pw
if (!(Test-Path $key)) {
 $a=[guid]::NewGuid().ToString('N')+[guid]::NewGuid().ToString('N')
 [IO.File]::WriteAllText($key,$a,[Text.UTF8Encoding]::new($false))
}
$pw=(Read-Key $key).Replace('\','\\').Replace("'","''")
$init=Join-Path $Secrets 'initialize-db.sql'
[IO.File]::WriteAllText($init,"ALTER USER 'root'@'localhost' IDENTIFIED BY '$pw';"+[Environment]::NewLine+
 "CREATE USER IF NOT EXISTS 'root'@'127.0.0.1' IDENTIFIED BY '$pw';"+[Environment]::NewLine+
 "ALTER USER 'root'@'127.0.0.1' IDENTIFIED BY '$pw';"+[Environment]::NewLine+
 "GRANT ALL PRIVILEGES ON *.* TO 'root'@'127.0.0.1' WITH GRANT OPTION;",[Text.UTF8Encoding]::new($false))
try {
 $server=Start-Owned maria (Join-Path $Maria 'mariadbd.exe') "--defaults-file=`"$dir/my.ini`" --bind-address=127.0.0.1 --port=$Port --init-file=`"$init`"" $dir
 for($i=0;$i -lt 30;$i++) {
  if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) { break }
  if ($server.HasExited) { throw 'MariaDB startup failed. Check local database logs.' }
  Start-Sleep 1
 }
 Maria 'mariadb-admin' $Port @('-u','root','ping') $key
 if ($Backup) { & "$PSScriptRoot/restore.ps1" -Root $Root -Backup $Backup -Port $Port }
} finally {
 if (Test-Path -LiteralPath $init) { Remove-Item -LiteralPath $init }
}
