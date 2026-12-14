param([string]$Root = 'C:/AI-Studio')

. "$PSScriptRoot/common.ps1"
Protect-Directory $Secrets
$target = Join-Path $Secrets 'mybox.key'
if (Test-Path -LiteralPath $target) {
    throw 'A MYBOX token file already exists. Retire the old token before replacing it.'
}

$token = Read-Host 'Enter MYBOX personal access token' -AsSecureString
$buffer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($token)
try {
    $value = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($buffer).Trim()
    if ($value -cnotmatch '^mbx_pat_[!-~]+$') { throw 'Unexpected MYBOX token format.' }
    $stream = [IO.File]::Open($target, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
    try {
        $bytes = [Text.Encoding]::UTF8.GetBytes($value)
        try { $stream.Write($bytes, 0, $bytes.Length) }
        finally { [Array]::Clear($bytes, 0, $bytes.Length) }
    } finally { $stream.Dispose() }
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($buffer)
    $token.Dispose()
    Remove-Variable value -ErrorAction SilentlyContinue
}
'MYBOX token saved. No network request was made.'
