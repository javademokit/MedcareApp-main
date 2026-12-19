# Restarts the pharmacy backend and UI. MongoDB is never restarted (it is only started if it is stopped).
[CmdletBinding()]
param([string]$InstallRoot = (Split-Path -Parent $PSScriptRoot), [int]$UiPort = 4173)
$ErrorActionPreference = 'Stop'

function Wait-Url([string]$Url, [int]$Seconds, [string]$Name) {
    $deadline = (Get-Date).AddSeconds($Seconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $r = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 4
            if ($r.StatusCode -eq 200) { Write-Host "  $Name is up."; return }
        } catch { }
        Start-Sleep -Seconds 2
    }
    throw "$Name did not start within $Seconds seconds. See the logs in $InstallRoot\logs."
}

foreach ($name in 'PharmacyBackend', 'PharmacyUI') {
    if (-not (Get-Service -Name $name -ErrorAction SilentlyContinue)) { throw "Service $name is not installed. Run Install Zavetra Software.bat first." }
}
$mongo = Get-Service -Name 'MongoDB' -ErrorAction SilentlyContinue
if ($mongo -and $mongo.Status -ne 'Running') { Write-Host 'Starting MongoDB (it was stopped)...'; Start-Service MongoDB }

Write-Host 'Stopping UI and backend...'
Stop-Service -Name 'PharmacyUI' -Force -ErrorAction SilentlyContinue
Stop-Service -Name 'PharmacyBackend' -Force -ErrorAction SilentlyContinue
Write-Host 'Starting backend...'
Start-Service -Name 'PharmacyBackend'
Wait-Url 'http://127.0.0.1:8080/api/v1/license/status' 150 'Backend'
Write-Host 'Starting UI...'
Start-Service -Name 'PharmacyUI'
Wait-Url "http://127.0.0.1:$UiPort/" 40 'UI'
Write-Host ''
Write-Host "Pharmacy restarted. Open http://localhost:$UiPort"
