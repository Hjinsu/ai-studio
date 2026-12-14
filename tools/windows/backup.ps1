param([string]$Root='C:\AI-Studio',[int]$SourcePort=3320,[string]$SourceSecrets)
. "$PSScriptRoot/common.ps1"
if (!$SourceSecrets) { $SourceSecrets=$Secrets }
$dir=Join-Path $Root ('backup/db-'+(Get-Date -Format yyyyMMdd-HHmmss)+'-'+[guid]::NewGuid().ToString('N').Substring(0,8))
New-Item -ItemType Directory $dir | Out-Null
$rootKey=Join-Path $SourceSecrets db-root.pw
$dump=Join-Path $dir ai_studio.sql
Maria 'mariadb-dump' $SourcePort @('-u','root','--single-transaction','--routines','--events','--triggers','--databases','ai_studio',"--result-file=$dump") $rootKey
$commands=@()
foreach($who in @('ai_studio_app','ai_studio_migrate')) {
 $account="'$who'@'127.0.0.1'"
 $definition=@(Maria mariadb $SourcePort @('-u','root','-NBr','-e',"SHOW CREATE USER $account") $rootKey)
 $creation=($definition[0] -split "`t",2)[-1]
 if ($creation -notmatch '^CREATE USER') { throw 'Cannot read account definition.' }
 $commands+=$creation+';'
 $commands+=@(Maria mariadb $SourcePort @('-u','root','-NBr','-e',"SHOW GRANTS FOR $account") $rootKey | ForEach-Object { $_+';' })
}
[IO.File]::WriteAllLines((Join-Path $dir 'accounts.sql'),$commands,[Text.UTF8Encoding]::new($false))
(Get-FileHash -LiteralPath $dump).Hash | Set-Content (Join-Path $dir 'ai_studio.sha256') -Encoding Ascii
$dir
