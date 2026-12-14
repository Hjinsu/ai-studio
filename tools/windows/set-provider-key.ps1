param([string]$Root='C:\AI-Studio',[Parameter(Mandatory)][ValidateSet('GEMINI_API_KEY','FAL_KEY','FAL_BILLING_KEY')][string]$Name)
. "$PSScriptRoot/common.ps1"
Protect-Directory $Secrets
$value=Read-Host "Enter $Name" -AsSecureString
$p=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($value)
try {
 $plain=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($p).Trim()
 if (!$plain -or $plain -match '\s') { throw 'Empty value or unexpected whitespace.' }
 [IO.File]::WriteAllText((Join-Path $Secrets $Keys[$Name]),$plain,[Text.UTF8Encoding]::new($false))
} finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($p) }
