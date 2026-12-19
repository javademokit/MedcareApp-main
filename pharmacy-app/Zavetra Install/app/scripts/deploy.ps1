<#
  Pharmacy deployment for a single Windows laptop. Safe to run again to install a new release.

  Installs (only what is missing): Java 17, Node.js LTS, MongoDB Server, MongoDB Shell,
  MongoDB Compass, MongoDB Database Tools, NSSM (runs the app as Windows services).
  The database is stored in C:\pharmacy-db (never in a temp folder) and is never wiped or restarted
  by this script unless it has to apply the one-time configuration on the first install.
#>
[CmdletBinding()]
param(
    [string]$InstallRoot = 'C:\Pharmacy',
    [string]$DbRoot = 'C:\pharmacy-db',
    [string]$BackupRoot = 'C:\pharmacy-backup',
    [int]$UiPort = 4173
)
$ErrorActionPreference = 'Stop'
$release = Split-Path -Parent $PSScriptRoot   # the 'app' folder
$top = Split-Path -Parent $release

function Step([string]$text) { Write-Host ''; Write-Host "== $text" -ForegroundColor Cyan }

function Assert-Admin {
    $id = [Security.Principal.WindowsIdentity]::GetCurrent()
    $p = New-Object Security.Principal.WindowsPrincipal($id)
    if (-not $p.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { throw 'Run Install Zavetra Software.bat (it asks for administrator permission).' }
}

function Refresh-Path {
    $env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' + [Environment]::GetEnvironmentVariable('Path', 'User')
}

function Write-Utf8([string]$Path, [string]$Text) {
    [IO.File]::WriteAllText($Path, $Text, (New-Object System.Text.UTF8Encoding($false)))
}

function Install-Package([string]$Id, [bool]$Required = $true) {
    Write-Host "  installing $Id ..."
    & winget install --id $Id --exact --silent --accept-source-agreements --accept-package-agreements | Out-Host
    # -1978335189 = already installed / nothing to upgrade
    if ($LASTEXITCODE -ne 0 -and $LASTEXITCODE -ne -1978335189) {
        if ($Required) { throw "winget could not install $Id (exit code $LASTEXITCODE). Check the internet connection and run Install Zavetra Software.bat again." }
        Write-Warning "Could not install $Id (exit code $LASTEXITCODE). Continuing."
    }
    Refresh-Path
}

function Find-Java17 {
    $roots = @("$env:ProgramFiles\Eclipse Adoptium", "$env:ProgramFiles\Java", "$env:ProgramFiles\Microsoft", "$env:ProgramFiles\Zulu")
    foreach ($root in $roots) {
        if (-not (Test-Path $root)) { continue }
        $hit = Get-ChildItem -Path $root -Directory -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -match '(jdk|jre)-?(17|[2-9]\d)' -and (Test-Path (Join-Path $_.FullName 'bin\java.exe')) } |
            Sort-Object Name -Descending | Select-Object -First 1
        if ($hit) { return (Join-Path $hit.FullName 'bin\java.exe') }
    }
    $cmd = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($cmd) {
        $out = (& cmd /c "`"$($cmd.Source)`" -version 2>&1") -join ' '
        if ($out -match 'version "(\d+)' -and [int]$Matches[1] -ge 17) { return $cmd.Source }
    }
    return $null
}

function Find-Exe([string]$Name, [string[]]$SearchRoots) {
    $cmd = Get-Command $Name -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    foreach ($root in $SearchRoots) {
        if (-not (Test-Path $root)) { continue }
        $f = Get-ChildItem -Path $root -Filter $Name -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($f) { return $f.FullName }
    }
    return $null
}

function Run-Mongosh([string]$Js) {
    $tmp = Join-Path $env:TEMP ('pharmacy-' + [guid]::NewGuid().ToString('N') + '.js')
    Write-Utf8 $tmp $Js
    try {
        $out = & $script:Mongosh 'mongodb://127.0.0.1:27017/?directConnection=true' '--quiet' $tmp 2>&1
        if ($LASTEXITCODE -ne 0) { throw "mongosh failed: $out" }
        return (($out | Out-String)).Trim()
    } finally { Remove-Item $tmp -Force -ErrorAction SilentlyContinue }
}

function Wait-Mongo {
    for ($i = 0; $i -lt 60; $i++) {
        try { if ((Run-Mongosh 'print(db.adminCommand({ping:1}).ok)') -eq '1') { return } } catch { }
        Start-Sleep -Seconds 2
    }
    throw "MongoDB did not start. Check $DbRoot\log\mongod.log"
}

function Wait-Url([string]$Url, [int]$Seconds, [string]$Name) {
    $deadline = (Get-Date).AddSeconds($Seconds)
    while ((Get-Date) -lt $deadline) {
        try { if ((Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 4).StatusCode -eq 200) { Write-Host "  $Name is up."; return } } catch { }
        Start-Sleep -Seconds 2
    }
    throw "$Name did not start in $Seconds seconds. Look at the logs in $InstallRoot\logs."
}

function Set-Service-Nssm([string]$Name, [string]$Exe, [string]$Args, [string]$Dir, [string]$Log) {
    if (-not (Get-Service -Name $Name -ErrorAction SilentlyContinue)) {
        & $script:Nssm install $Name $Exe | Out-Null
    } else { Stop-Service -Name $Name -Force -ErrorAction SilentlyContinue }
    & $script:Nssm set $Name Application $Exe | Out-Null
    & $script:Nssm set $Name AppParameters $Args | Out-Null
    & $script:Nssm set $Name AppDirectory $Dir | Out-Null
    & $script:Nssm set $Name AppStdout "$Log.out.log" | Out-Null
    & $script:Nssm set $Name AppStderr "$Log.err.log" | Out-Null
    & $script:Nssm set $Name AppRotateFiles 1 | Out-Null
    & $script:Nssm set $Name AppRotateBytes 10485760 | Out-Null
    & $script:Nssm set $Name AppExit Default Restart | Out-Null
    & $script:Nssm set $Name AppRestartDelay 5000 | Out-Null
    & $script:Nssm set $Name Start SERVICE_AUTO_START | Out-Null
}

# ------------------------------------------------------------------ checks
Assert-Admin
Step 'Checking the release files'
$jarSource = Join-Path $release 'build-jar\pharmacy-backend.jar'
$uiSource = Join-Path $release 'frontend-build'
$serverSource = Join-Path $release 'ui-server\server.cjs'
foreach ($p in @($jarSource, (Join-Path $uiSource 'index.html'), $serverSource)) {
    if (-not (Test-Path $p)) { throw "Missing $p. Unzip the whole 'Zavetra Install' package first. If the jar is missing, it was not built: run 'Build Zavetra Installer.command' on the Mac." }
}
if (-not (Get-Command winget.exe -ErrorAction SilentlyContinue)) {
    throw 'winget is not available. Install "App Installer" from the Microsoft Store, then run Install Zavetra Software.bat again.'
}

# ------------------------------------------------------------------ prerequisites
Step 'Installing what is missing (Java 17, Node.js, MongoDB, Compass, tools)'
$java = Find-Java17
if (-not $java) { Install-Package 'EclipseAdoptium.Temurin.17.JRE'; $java = Find-Java17 }
if (-not $java) { throw 'Java 17 was not found after installing it.' }
if (-not (Get-Command node.exe -ErrorAction SilentlyContinue)) { Install-Package 'OpenJS.NodeJS.LTS' }
$node = (Get-Command node.exe -ErrorAction Stop).Source
$existingMongo = [bool](Get-Service -Name 'MongoDB*' -ErrorAction SilentlyContinue) -or
    [bool](Get-NetTCPConnection -LocalPort 27017 -State Listen -ErrorAction SilentlyContinue) -or
    [bool](Get-Command mongod.exe -ErrorAction SilentlyContinue) -or
    [bool](Get-ChildItem -Path "$env:ProgramFiles\MongoDB\Server" -Filter mongod.exe -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1)
if ($existingMongo) { Write-Host '  MongoDB is already installed - not installing it again.' } else { Install-Package 'MongoDB.Server' }
$script:Mongosh = Find-Exe 'mongosh.exe' @("$env:ProgramFiles\mongosh", "$env:LOCALAPPDATA\Programs\mongosh", "$env:ProgramFiles\MongoDB")
if (-not $script:Mongosh) { Install-Package 'MongoDB.Shell'; $script:Mongosh = Find-Exe 'mongosh.exe' @("$env:ProgramFiles\mongosh", "$env:LOCALAPPDATA\Programs\mongosh", "$env:ProgramFiles\MongoDB") }
if (-not $script:Mongosh) { throw 'mongosh was not found after installing it.' }
if (-not (Find-Exe 'MongoDBCompass.exe' @("$env:LOCALAPPDATA\MongoDBCompass", "$env:ProgramFiles\MongoDB Compass"))) { Install-Package 'MongoDB.Compass.Full' $false }
if (-not (Find-Exe 'mongodump.exe' @("$env:ProgramFiles\MongoDB\Tools"))) { Install-Package 'MongoDB.DatabaseTools' $false }
$script:Nssm = Find-Exe 'nssm.exe' @("$env:ProgramFiles\NSSM", "$env:LOCALAPPDATA\Microsoft\WinGet\Packages")
if (-not $script:Nssm) { Install-Package 'NSSM.NSSM'; $script:Nssm = Find-Exe 'nssm.exe' @("$env:ProgramFiles\NSSM", "$env:LOCALAPPDATA\Microsoft\WinGet\Packages") }
if (-not $script:Nssm) { throw 'NSSM was not found after installing it.' }
Write-Host "  Java: $java"
Write-Host "  Node: $node"

# ------------------------------------------------------------------ MongoDB in C:\pharmacy-db
$mongoUri = 'mongodb://127.0.0.1:27017/pharmacy'
if ($existingMongo) {
    Step 'MongoDB was already on this laptop - leaving its data and settings untouched'
    $existingSvc = Get-Service -Name 'MongoDB*' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($existingSvc -and $existingSvc.Status -ne 'Running') { Start-Service -Name $existingSvc.Name }
    Wait-Mongo
    $mongoUri = 'mongodb://127.0.0.1:27017/pharmacy'
} else {
    Step "Setting up MongoDB data in $DbRoot"
    $svc = Get-CimInstance Win32_Service -Filter "Name='MongoDB'"
    if (-not $svc) { throw 'The MongoDB Windows service was not found.' }
    if ($svc.PathName -notmatch '(?i)(?:--config|-f)\s+"?([^"]+?\.cfg)"?') { throw 'Could not find the MongoDB config file from the service.' }
    $cfg = $Matches[1]
    $dataDir = Join-Path $DbRoot 'data'
    $logDir = Join-Path $DbRoot 'log'
    New-Item -ItemType Directory -Force -Path $dataDir, $logDir | Out-Null
    $cfgText = Get-Content -LiteralPath $cfg -Raw
    $wanted = ($dataDir -replace '\\', '/')
    $configured = ($cfgText -match [regex]::Escape($wanted))
    if (-not $configured) {
        Stop-Service -Name 'MongoDB' -Force -ErrorAction SilentlyContinue
        # never switch away from a database that already holds real data
        if ($cfgText -match '(?m)^\s*dbPath:\s*[''"]?([^''"\r\n]+?)[''"]?\s*$') {
            $oldDir = $Matches[1].Trim()
            $oldSize = 0
            if (($oldDir -ne $wanted) -and (Test-Path $oldDir) -and -not (Test-Path (Join-Path $dataDir 'WiredTiger'))) {
                $oldSize = (Get-ChildItem -Path $oldDir -Recurse -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum
                if ($oldSize -gt 200MB) {
                    Start-Service -Name 'MongoDB' -ErrorAction SilentlyContinue
                    throw "MongoDB already holds data in $oldDir. Copy that folder's contents to $dataDir first (service stopped), then run Install Zavetra Software.bat again."
                }
            }
        }
        Copy-Item -LiteralPath $cfg -Destination "$cfg.backup-$(Get-Date -Format yyyyMMddHHmmss)"
        $newCfg = (@(
            'storage:', "  dbPath: $wanted",
            'systemLog:', '  destination: file', "  path: $(($logDir -replace '\\', '/'))/mongod.log", '  logAppend: true',
            'net:', '  port: 27017', '  bindIp: 127.0.0.1'
        ) -join "`n") + "`n"
        Write-Utf8 $cfg $newCfg
        & icacls $DbRoot /grant "$($svc.StartName):(OI)(CI)F" /T /C | Out-Null
        & icacls $DbRoot /grant "NT AUTHORITY\SYSTEM:(OI)(CI)F" "BUILTIN\Administrators:(OI)(CI)F" /T /C | Out-Null
    }
    Set-Service -Name 'MongoDB' -StartupType Automatic
    if ((Get-Service 'MongoDB').Status -ne 'Running') { Start-Service -Name 'MongoDB' }
    Wait-Mongo
    Write-Host "  MongoDB is running. Data folder: $dataDir"
}

# ------------------------------------------------------------------ copy the app
Step "Installing the app into $InstallRoot"
$backendDir = Join-Path $InstallRoot 'backend'
$frontendDir = Join-Path $InstallRoot 'frontend'
$uiDir = Join-Path $InstallRoot 'ui-server'
$scriptsDir = Join-Path $InstallRoot 'scripts'
$logs = Join-Path $InstallRoot 'logs'
New-Item -ItemType Directory -Force -Path $backendDir, (Join-Path $backendDir 'config'), $frontendDir, $uiDir, $scriptsDir, $logs | Out-Null
foreach ($n in 'PharmacyUI', 'PharmacyBackend') { Stop-Service -Name $n -Force -ErrorAction SilentlyContinue }
Copy-Item -LiteralPath $jarSource -Destination (Join-Path $backendDir 'pharmacy-backend.jar') -Force
Get-ChildItem -LiteralPath $frontendDir -Force | Remove-Item -Recurse -Force
Copy-Item -Path (Join-Path $uiSource '*') -Destination $frontendDir -Recurse -Force
Copy-Item -LiteralPath $serverSource -Destination (Join-Path $uiDir 'server.cjs') -Force
Copy-Item -Path (Join-Path $release 'scripts\*.ps1') -Destination $scriptsDir -Force
Copy-Item -LiteralPath (Join-Path $top 'Restart Zavetra.bat') -Destination $InstallRoot -Force
Copy-Item -LiteralPath (Join-Path $top 'Backup Database.bat') -Destination $InstallRoot -Force
$props = Join-Path $backendDir 'config\application.properties'
if (-not (Test-Path $props)) {
    Write-Utf8 $props @"
# Local overrides for this laptop (kept when a new release is deployed).
spring.data.mongodb.uri=$mongoUri
server.address=127.0.0.1
server.port=8080
app.cors-origin=http://localhost:$UiPort,http://127.0.0.1:$UiPort
"@
}

# ------------------------------------------------------------------ services
Step 'Creating Windows services (start automatically when the laptop starts)'
Set-Service-Nssm 'PharmacyBackend' $java ('-Xms256m -Xmx1024m -Dfile.encoding=UTF-8 -jar "' + (Join-Path $backendDir 'pharmacy-backend.jar') + '"') $backendDir (Join-Path $logs 'backend')
& $script:Nssm set 'PharmacyBackend' DependOnService MongoDB | Out-Null
Set-Service-Nssm 'PharmacyUI' $node ('"' + (Join-Path $uiDir 'server.cjs') + '"') $InstallRoot (Join-Path $logs 'ui')
& $script:Nssm set 'PharmacyUI' AppEnvironmentExtra "PORT=$UiPort" "API_PORT=8080" "FRONTEND_DIR=$frontendDir" | Out-Null

Start-Service -Name 'PharmacyBackend'
Wait-Url 'http://127.0.0.1:8080/api/v1/license/status' 180 'Backend'
Start-Service -Name 'PharmacyUI'
Wait-Url "http://127.0.0.1:$UiPort/" 40 'UI'

# ------------------------------------------------------------------ backup and shortcuts
Step 'Nightly backup and desktop shortcuts'
try {
    $action = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument "-NoProfile -ExecutionPolicy Bypass -File `"$(Join-Path $scriptsDir 'backup-db.ps1')`" -BackupRoot `"$BackupRoot`""
    $trigger = New-ScheduledTaskTrigger -Daily -At 2:00AM
    $principal = New-ScheduledTaskPrincipal -UserId 'SYSTEM' -LogonType ServiceAccount -RunLevel Highest
    Register-ScheduledTask -TaskName 'PharmacyDbBackup' -Action $action -Trigger $trigger -Principal $principal -Force | Out-Null
    Write-Host "  Backup runs every night at 2:00 AM into $BackupRoot (last 14 days kept)."
} catch { Write-Warning "Could not schedule the backup: $($_.Exception.Message)" }
try {
    $desk = [Environment]::GetFolderPath('CommonDesktopDirectory')
    Write-Utf8 (Join-Path $desk 'Zavetra Pharmacy.url') "[InternetShortcut]`r`nURL=http://localhost:$UiPort`r`n"
    $shell = New-Object -ComObject WScript.Shell
    $lnk = $shell.CreateShortcut((Join-Path $desk 'Restart Zavetra.lnk'))
    $lnk.TargetPath = (Join-Path $InstallRoot 'Restart Zavetra.bat')
    $lnk.WorkingDirectory = $InstallRoot
    $lnk.Save()
    Copy-Item -LiteralPath (Join-Path $InstallRoot 'Backup Database.bat') -Destination (Join-Path $desk 'Backup Zavetra Database.bat') -Force
} catch { Write-Warning "Could not create desktop shortcuts: $($_.Exception.Message)" }

Write-Host ''
Write-Host 'Deployment complete.' -ForegroundColor Green
Write-Host "  Open the app:      http://localhost:$UiPort   (desktop shortcut: Zavetra Pharmacy)"
Write-Host "  Restart app only:  desktop shortcut 'Restart Zavetra' (the database is not restarted)"
Write-Host "  Database folder:   $dataDir"
Write-Host "  Compass:           connect to  mongodb://127.0.0.1:27017/pharmacy"
Write-Host "  Logs:              $logs"
