param([string]$Root='C:\AI-Studio',[switch]$Auth)
. "$PSScriptRoot/common.ps1"
function Probe($name,$uri,$headers) {
 try { $response=Invoke-WebRequest -Uri $uri -Headers $headers -UseBasicParsing -Method Get -MaximumRedirection 0 -TimeoutSec 20
  [pscustomobject]@{ Check=$name; HTTP=[int]$response.StatusCode }
 } catch {
  $status=if ($_.Exception.Response) {[int]$_.Exception.Response.StatusCode} else {'transport error'}
  [pscustomobject]@{ Check=$name; HTTP=$status }
 }
}
if ($Auth) {
 $gem=Read-Key (Join-Path $Secrets gemini.key); $fal=Read-Key (Join-Path $Secrets fal.key)
 $billing=Read-Key (Join-Path $Secrets fal-billing.key)
 if ($fal -ceq $billing) { throw 'General and Billing credentials must be distinct.' }
 Probe 'Gemini TTS metadata' 'https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash-tts' @{'x-goog-api-key'=$gem}
 Probe 'fal authenticated assets' 'https://api.fal.ai/v1/assets?limit=1' @{Authorization="Key $fal"}
 Probe 'fal unauthenticated control' 'https://api.fal.ai/v1/assets?limit=1' @{}
 Probe 'fal Billing Events' 'https://api.fal.ai/v1/models/billing-events?limit=1' @{Authorization="Key $billing"}
} else {
 foreach($tool in @('git','node','ffmpeg','ffprobe','claude.cmd','codex.cmd')) {
  [pscustomobject]@{Check=$tool;Available=[bool](Get-Command $tool -ErrorAction SilentlyContinue)}
 }
 foreach($file in $Keys.Values) {
  $present=Test-Path -LiteralPath (Join-Path $Secrets $file)
  [pscustomobject]@{Check=$file;Available=$present}
 }
}
