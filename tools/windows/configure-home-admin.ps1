param([string]$Root = 'C:/AI-Studio')

$ErrorActionPreference = 'Stop'
Import-Module Microsoft.PowerShell.Utility -ErrorAction Stop
$config = Get-Content -LiteralPath (Join-Path $Root 'config/installation.json') -Raw | ConvertFrom-Json
$base = "http://127.0.0.1:$($config.frontendPort)/api/v1"
$report = Join-Path $Root 'backup/home-admin-configuration.txt'
$Host.UI.RawUI.WindowTitle = 'AI Studio Home - Administrator Setup'
$initialCsrf = Invoke-RestMethod "$base/auth/csrf" -UseBasicParsing -SessionVariable session
function Submit($path, $body) {
    $csrf = Invoke-RestMethod "$base/auth/csrf" -UseBasicParsing -WebSession $session
    $header = @{}
    $header[$csrf.headerName] = $csrf.token
    Invoke-RestMethod "$base/$path" -Method Post -UseBasicParsing -WebSession $session -Headers $header -ContentType 'application/json' -Body (ConvertTo-Json -InputObject $body -Depth 25 -Compress)
}
try {
    $secret = Read-Host 'AI Studio admin password (hidden)' -AsSecureString
    try {
        $credential = [pscredential]::new('admin', $secret)
        $actor = Submit 'auth/login' @{ login = 'admin'; password = $credential.GetNetworkCredential().Password }
    } finally {
        Remove-Variable credential -ErrorAction SilentlyContinue
        $secret.Dispose()
    }
    if ($actor.login -ne 'admin') { throw 'Unexpected login response.' }
    'Admin login verified' | Set-Content -LiteralPath $report -Encoding UTF8
    $policies = (Invoke-RestMethod "$base/budget-policies?size=50" -UseBasicParsing -WebSession $session).items
    foreach ($period in 'DAY','MONTH') {
        $limit = if ($period -eq 'DAY') { '10000' } else { '100000' }
        $policy = @($policies | Where-Object { $_.scope -eq 'SYSTEM' -and $_.periodType -eq $period })
        if ($policy.Count -ne 1) { throw "Unexpected number of system policies for $period." }
        $existing = Invoke-RestMethod "$base/budget-policies/$($policy.id)" -UseBasicParsing -WebSession $session
        $latest = $existing.currentRevision
        if ($null -eq $latest) { throw 'Current policy revision not returned.' }
        if ([decimal]$latest.limitKrw -ne [decimal]$limit) {
            $existing = Submit "budget-policies/$($policy.id)/revisions" @{ baseRevisionNo = $latest.revisionNo; limitKrw = $limit; timezone = 'Asia/Seoul'; changeNote = 'Windows operating setup' }
        }
        if ([decimal]$existing.currentRevision.limitKrw -ne [decimal]$limit) { throw 'Budget revision could not be verified.' }
        "System $period configured: $limit KRW" | Add-Content -LiteralPath $report
    }
    $control = Invoke-RestMethod "$base/budget/control" -UseBasicParsing -WebSession $session
    if ($control.spendingEnabled -ne $false) { throw 'Spending control is not OFF.' }
    'Spending OFF' | Add-Content -LiteralPath $report
    $worker = Invoke-RestMethod "$base/operating-worker" -UseBasicParsing -WebSession $session
    if (-not $worker.startConfirmed -and (Test-Path (Join-Path $Root 'config/secrets/worker-activation.dpapi'))) {
        Submit 'operating-worker/start-confirmation' @{ bootId = $worker.bootId } | Out-Null
        'Worker boot confirmed' | Add-Content -LiteralPath $report
    }
    Submit 'auth/logout' @{} | Out-Null
    Write-Host 'Administrator login and system budgets verified.'
} catch {
    $response = $_.Exception.Response
    $status = if ($response) { [int]$response.StatusCode } else { 'local validation' }
    "Configuration stopped: $status (line $($_.InvocationInfo.ScriptLineNumber))" | Add-Content -LiteralPath $report
    Write-Host "Configuration stopped: $status"
}
