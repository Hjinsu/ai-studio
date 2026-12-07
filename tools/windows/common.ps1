$ErrorActionPreference='Stop'
$Root=[IO.Path]::GetFullPath($Root).TrimEnd('\')
$App=Join-Path $Root app
$Secrets=Join-Path $Root config/secrets
$Logs=Join-Path $Root data/logs
$Maria=Join-Path $env:ProgramFiles 'MariaDB 11.8/bin'
$Keys=[ordered]@{GEMINI_API_KEY='gemini.key';FAL_KEY='fal.key';FAL_BILLING_KEY='fal-billing.key'}
function Read-Key($file) {
 $v=[IO.File]::ReadAllText($file).Trim().TrimStart([char]0xFEFF).Trim()
 if (!$v -or $v -match '\s') { throw 'Empty secret or unexpected whitespace.' }
 $v
}
function Protect-Directory($path) {
 $acl=New-Object Security.AccessControl.DirectorySecurity
 $sid=[Security.Principal.WindowsIdentity]::GetCurrent().User
 $acl.SetOwner($sid)
 $acl.SetAccessRuleProtection($true,$false)
 foreach($principal in @($sid,[Security.Principal.SecurityIdentifier]::new('S-1-5-18'))) {
  $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($principal,'FullControl','ContainerInherit,ObjectInherit','None','Allow'))
 }
 Set-Acl -LiteralPath $path -AclObject $acl
}
function Maria($tool,$port,$argv,$secret) {
 $previous=$env:MYSQL_PWD
 try {
  $env:MYSQL_PWD=Read-Key $secret
  & (Join-Path $Maria "$tool.exe") --protocol=TCP -h 127.0.0.1 -P $port @argv
  if ($LASTEXITCODE) { throw "MariaDB command failed on port $port." }
 } finally { $env:MYSQL_PWD=$previous }
}
function Java21 {
 $values=@()
 if ($env:JAVA_HOME) { $values+=Join-Path $env:JAVA_HOME bin/java.exe }
 $values+=@(Get-ChildItem "$env:USERPROFILE/.gradle/jdks" -Recurse -Filter java.exe -ErrorAction SilentlyContinue | Select-Object -Expand FullName)
 foreach ($value in $values) {
  if ((Test-Path $value) -and ((Get-Item $value).Directory.Parent.Name -match '21')) { return $value }
 }
 throw 'Java 21 not found. Run the Gradle Wrapper to provision its toolchain.'
}
function Start-Owned($name,$exe,$argv,$dir) {
 $opts=@{FilePath=$exe;ArgumentList=$argv;WorkingDirectory=$dir;PassThru=$true;WindowStyle='Hidden';
   RedirectStandardOutput=(Join-Path $Logs "$name.stdout.log");RedirectStandardError=(Join-Path $Logs "$name.stderr.log")}
 $p=Start-Process @opts
 @{pid=$p.Id;ticks=$p.StartTime.ToUniversalTime().Ticks.ToString()} |
  ConvertTo-Json | Set-Content (Join-Path $Root "runtime/$name.pid.json") -Encoding Ascii
 $p
}
function Owned($name) {
 $path=Join-Path $Root "runtime/$name.pid.json"
 if (Test-Path $path) {
  $record=Get-Content $path -Raw | ConvertFrom-Json
  $p=Get-Process -Id $record.pid -ErrorAction SilentlyContinue
  if ($p -and $p.StartTime.ToUniversalTime().Ticks.ToString() -eq $record.ticks) { $p }
 }
}
function Wait-Http($uri) {
 for ($i=0;$i -lt 60;$i++) {
  try { if ((Invoke-WebRequest -UseBasicParsing -Uri $uri -TimeoutSec 2).StatusCode -eq 200) { return } } catch {}
  Start-Sleep 1
 }
 throw "Readiness failed at $uri."
}
