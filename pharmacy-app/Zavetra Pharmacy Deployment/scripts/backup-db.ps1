# Nightly backup of the pharmacy database (scheduled by deploy.ps1). Keeps the last 14 days.
[CmdletBinding()]
param([string]$BackupRoot = 'C:\pharmacy-backup', [int]$KeepDays = 14)
$ErrorActionPreference = 'Stop'
$dump = (Get-Command mongodump.exe -ErrorAction SilentlyContinue)
if ($dump) { $dump = $dump.Source }
else {
    $dump = Get-ChildItem -Path "$env:ProgramFiles\MongoDB\Tools" -Filter mongodump.exe -Recurse -ErrorAction SilentlyContinue |
        Select-Object -First 1 -ExpandProperty FullName
}
if (-not $dump) { throw 'mongodump.exe was not found. Install MongoDB Database Tools.' }
New-Item -ItemType Directory -Force -Path $BackupRoot | Out-Null
$file = Join-Path $BackupRoot ("pharmacy-{0}.archive.gz" -f (Get-Date -Format 'yyyyMMdd-HHmm'))
& $dump "--uri=mongodb://127.0.0.1:27017/pharmacy?replicaSet=rs0" "--archive=$file" '--gzip'
if ($LASTEXITCODE -ne 0) { throw "mongodump failed with exit code $LASTEXITCODE." }
Get-ChildItem -Path $BackupRoot -Filter 'pharmacy-*.archive.gz' |
    Where-Object { $_.LastWriteTime -lt (Get-Date).AddDays(-$KeepDays) } | Remove-Item -Force
Write-Host "Backup written: $file"
