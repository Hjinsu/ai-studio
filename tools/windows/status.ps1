param([string]$Root='C:\AI-Studio')
. "$PSScriptRoot/common.ps1"
foreach($name in @('maria','backend','frontend')) {
 $process=Owned $name
 [pscustomobject]@{Service=$name;Running=[bool]$process;ProcessId=if ($process) {$process.Id}}
}
