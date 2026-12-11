param([string]$Root='C:\AI-Studio',[Parameter(Mandatory)][string]$Revision)
. "$PSScriptRoot/common.ps1"
if (@(git -C $App status --porcelain).Count) { throw 'Working tree has local changes.' }
git -C $App fetch origin
if ($LASTEXITCODE) { throw 'Fetch failed.' }
git -C $App switch --detach $Revision
if ($LASTEXITCODE) { throw 'Checkout failed.' }
git -C $App rev-parse HEAD
