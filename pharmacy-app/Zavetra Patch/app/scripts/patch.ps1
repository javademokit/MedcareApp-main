<#
  Zavetra Pharmacy - PATCH for a laptop where Zavetra is already installed and working.
  1. checks the patch files          2. puts in Tesseract (reads scanned bills; no AI, no internet)
  3. backs up the database           4. saves the current JAR and screen files
  5. puts in the new JAR + screen    6. starts the app and checks it; if it fails, the old version comes back by itself
  The database, Java, Node.js and MongoDB are not changed. In application.properties only the place of
  Tesseract is set. An Ollama that is already on the laptop is not used by the bill reader and is not touched.
  -Undo   puts back the version that was there before the last patch.
#>
[CmdletBinding()]
param([switch]$Undo, [int]$UiPort = 4173)
$ErrorActionPreference = 'Stop'
$patchApp = Split-Path -Parent $PSScriptRoot
$regKey = 'HKLM:\SOFTWARE\Zavetra\Pharmacy'

function Step([string]$text) { Write-Host ''; Write-Host "== $text" -ForegroundColor Cyan }
function Good([string]$text) { Write-Host "  [ OK ] $text" -ForegroundColor Green }

function Write-Utf8([string]$Path, [string]$Text) {
    [IO.File]::WriteAllText($Path, $Text, (New-Object System.Text.UTF8Encoding($false)))
}

function Add-Settings([string]$Path, [string[]]$Lines) {
    $text = [IO.File]::ReadAllText($Path) -replace '(?m)^(app\.cors-origin=.*?:\d+)(pharmacy\.)', "`$1`n`$2"
    if ($text -and -not $text.EndsWith("`n")) { $text += "`n" }
    Write-Utf8 $Path ($text + (($Lines | ForEach-Object { "$_`n" }) -join ''))
}

function Find-Nssm([string[]]$Roots) {
    $cmd = Get-Command nssm.exe -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    foreach ($root in $Roots) {
        if (-not (Test-Path $root)) { continue }   # roots may contain wildcards (all user profiles)
        $all = @(Get-ChildItem -Path $root -Filter 'nssm.exe' -Recurse -ErrorAction SilentlyContinue | Where-Object { -not $_.PSIsContainer })
        $hit = $all | Where-Object { $_.FullName -match '\\win64\\' } | Select-Object -First 1
        if (-not $hit) { $hit = $all | Select-Object -First 1 }
        if ($hit) { return $hit.FullName }
    }
    return $null
}

function Get-FixedDrives {
    Get-CimInstance Win32_LogicalDisk -Filter 'DriveType=3' | Sort-Object DeviceID | ForEach-Object {
        [pscustomobject]@{
            Letter = $_.DeviceID.Substring(0, 1).ToUpper()
            Label  = $_.VolumeName
            FreeGB = [math]::Round($_.FreeSpace / 1GB, 1)
            SizeGB = [math]::Round($_.Size / 1GB, 1)
        }
    }
}

function Get-FreeGB([string]$Letter) {
    $d = Get-CimInstance Win32_LogicalDisk -Filter "DeviceID='$($Letter):'"
    if (-not $d) { return 0 }
    return [math]::Round($d.FreeSpace / 1GB, 1)
}

function Set-ServiceRecovery([string]$Name) {
    if (-not (Get-Service -Name $Name -ErrorAction SilentlyContinue)) { return }
    & sc.exe failure $Name reset= 86400 actions= restart/5000/restart/10000/restart/60000 | Out-Null
    & sc.exe failureflag $Name 1 | Out-Null
}

function Start-PharmacyService([string]$Name, [string]$Log) {
    try {
        Start-Service -Name $Name -ErrorAction Stop
    } catch {
        Write-Host ''
        Write-Host "  $Name could not be started. Details:" -ForegroundColor Red
        try { Write-Host ("  nssm status: " + ((& $script:Nssm status $Name 2>&1 | Out-String) -replace "`0", '').Trim()) } catch { }
        try {
            $cmd = (Get-CimInstance Win32_Service -Filter "Name='$Name'").PathName
            Write-Host "  service command: $cmd"
            Write-Host ("  program: " + ((& $script:Nssm get $Name Application 2>&1 | Out-String) -replace "`0", '').Trim())
            Write-Host ("  arguments: " + ((& $script:Nssm get $Name AppParameters 2>&1 | Out-String) -replace "`0", '').Trim())
        } catch { }
        foreach ($f in "$Log.err.log", "$Log.out.log") {
            if (Test-Path $f) {
                Write-Host "  --- last lines of $f ---" -ForegroundColor Yellow
                Get-Content -LiteralPath $f -Tail 25 | ForEach-Object { Write-Host "  $_" }
            }
        }
        try {
            Get-WinEvent -FilterHashtable @{ LogName = 'System'; ProviderName = 'Service Control Manager'; StartTime = (Get-Date).AddMinutes(-5) } -MaxEvents 3 -ErrorAction Stop |
                ForEach-Object { Write-Host "  Windows: $($_.Message)" -ForegroundColor Yellow }
        } catch { }
        throw "$Name did not start. See the details above (logs folder: $(Split-Path $Log))."
    }
}

function Wait-Url([string]$Url, [int]$Seconds, [string]$Name) {
    $deadline = (Get-Date).AddSeconds($Seconds)
    while ((Get-Date) -lt $deadline) {
        try { if ((Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 4).StatusCode -eq 200) { Write-Host "  $Name is up."; return } } catch { }
        Start-Sleep -Seconds 2
    }
    throw "$Name did not start in $Seconds seconds. Look at the logs in $InstallRoot\logs."
}

# true when this tesseract.exe starts and has the English letters
function Test-Tesseract([string]$Exe) {
    if (-not (Test-Path -LiteralPath $Exe)) { return $false }
    $old = $ErrorActionPreference; $ErrorActionPreference = 'Continue'   # its messages must not stop the patch
    try { $langs = & $Exe --list-langs 2>$null | Out-String; return ($LASTEXITCODE -eq 0 -and $langs -match '(?m)^eng\s*$') }
    catch { return $false }
    finally { $ErrorActionPreference = $old; $global:LASTEXITCODE = 0 }
}

# one line in application.properties tells the server which Tesseract to use
function Set-Tesseract([string]$Path, [string]$Exe) {
    New-Item -ItemType Directory -Force -Path (Split-Path $Path) | Out-Null
    if (Test-Path -LiteralPath $Path) {
        $text = [IO.File]::ReadAllText($Path) -replace '(?m)^[ \t]*pharmacy\.ocr\.tesseract-command[ \t]*[=:].*(\r?\n|\z)', ''
        Write-Utf8 $Path $text
    } else { Write-Utf8 $Path '' }
    Add-Settings $Path @("pharmacy.ocr.tesseract-command=$($Exe -replace '\\', '/')")
}

function Get-RegValue([string]$Name) {
    try { return (Get-ItemProperty -Path $regKey -Name $Name -ErrorAction Stop).$Name } catch { return $null }
}

function Find-InstallRoot {
    $r = Get-RegValue 'InstallRoot'
    if ($r -and (Test-Path (Join-Path $r 'backend\pharmacy-backend.jar'))) { return $r }
    foreach ($d in Get-FixedDrives) {
        $r = "$($d.Letter):\Pharmacy"
        if (Test-Path (Join-Path $r 'backend\pharmacy-backend.jar')) { return $r }
    }
    throw 'Zavetra is not installed on this laptop. Use the full "Zavetra Install" package first. This patch only updates an existing installation.'
}

function Stop-App {
    foreach ($n in 'PharmacyUI', 'PharmacyBackend') { Stop-Service -Name $n -Force -ErrorAction SilentlyContinue }
    # the jar stays locked for a moment after the service stops
    $jar = Join-Path $backendDir 'pharmacy-backend.jar'
    for ($i = 0; $i -lt 30; $i++) {
        try { $s = [IO.File]::Open($jar, 'Open', 'ReadWrite', 'None'); $s.Close(); return } catch { Start-Sleep -Seconds 1 }
    }
    throw 'The pharmacy server did not stop, so its file is still in use. Restart the laptop and run the patch again.'
}

function Start-App {
    Start-PharmacyService 'PharmacyBackend' (Join-Path $logs 'backend')
    Wait-Url 'http://127.0.0.1:8080/api/v1/license/status' 180 'Backend'
    Start-PharmacyService 'PharmacyUI' (Join-Path $logs 'ui')
    Wait-Url "http://127.0.0.1:$UiPort/" 40 'UI'
}

function Set-AppFiles([string]$Jar, [string]$Ui) {
    Copy-Item -LiteralPath $Jar -Destination (Join-Path $backendDir 'pharmacy-backend.jar') -Force
    New-Item -ItemType Directory -Force -Path $frontendDir | Out-Null
    Get-ChildItem -LiteralPath $frontendDir -Force | Remove-Item -Recurse -Force
    Copy-Item -Path (Join-Path $Ui '*') -Destination $frontendDir -Recurse -Force
}

function Restore-Version([string]$Saved) {
    Stop-App
    Set-AppFiles (Join-Path $Saved 'pharmacy-backend.jar') (Join-Path $Saved 'frontend')
    $savedProps = Join-Path $Saved 'application.properties'
    if (Test-Path $savedProps) { Copy-Item -LiteralPath $savedProps -Destination $props -Force }
    Start-App
}

# ------------------------------------------------------------------ find the installation
$version = (Get-Content -LiteralPath (Join-Path $patchApp 'VERSION.txt') -TotalCount 1).Trim()
Write-Host ''
Write-Host '  ZAVETRA PHARMACY SOFTWARE - PATCH' -ForegroundColor Cyan
Write-Host "  $version"
Write-Host '  Zavetra Tech & AI  |  9742446492 / 8095042235  |  zavetratech@gmail.com' -ForegroundColor DarkGray

$me = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $me.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { throw 'Run "Install Patch.bat" (it asks for administrator permission).' }

Step 'Looking for Zavetra on this laptop'
$InstallRoot = Find-InstallRoot
$InstallDrive = (Split-Path -Qualifier $InstallRoot).Substring(0, 1)
foreach ($n in 'PharmacyBackend', 'PharmacyUI') {
    if (-not (Get-Service -Name $n -ErrorAction SilentlyContinue)) { throw "The Windows service $n was not found. Run the full installer first." }
}
$backendDir = Join-Path $InstallRoot 'backend'
$frontendDir = Join-Path $InstallRoot 'frontend'
$logs = Join-Path $InstallRoot 'logs'
$props = Join-Path $backendDir 'config\application.properties'
$saveRoot = Join-Path $InstallRoot 'patch-backup'
$T = Get-RegValue 'ToolsRoot'; if (-not $T) { $T = "$($InstallDrive):\Zavetra-Tools" }
New-Item -ItemType Directory -Force -Path $logs, $saveRoot, $T | Out-Null
Good "found in $InstallRoot"
$nssmRoots = @("$T\NSSM", "$env:ProgramFiles\NSSM", "$env:ProgramFiles\WinGet\Packages", "$env:SystemDrive\Users\*\AppData\Local\Microsoft\WinGet\Packages")
$script:Nssm = Find-Nssm $nssmRoots

# ------------------------------------------------------------------ undo
if ($Undo) {
    Step 'Putting back the version from before the last patch'
    $last = Get-ChildItem -LiteralPath $saveRoot -Directory | Where-Object { $_.Name -notlike '*restored' -and (Test-Path (Join-Path $_.FullName 'complete.txt')) } | Sort-Object Name -Descending | Select-Object -First 1
    if (-not $last) { throw "No saved version was found in $saveRoot." }
    if ((Read-Host "  Go back to the version saved on $($last.Name)? The data is kept. (y/N)") -notmatch '^(?i)y') { Write-Host '  Nothing was changed.'; return }
    Restore-Version $last.FullName
    Rename-Item -LiteralPath $last.FullName -NewName "$($last.Name)-restored"
    Remove-ItemProperty -Path $regKey -Name 'PatchVersion' -ErrorAction SilentlyContinue
    Good "The old version is running again: http://localhost:$UiPort"
    return
}

# ------------------------------------------------------------------ check the patch files
Step 'Checking the patch files'
$newJar = Join-Path $patchApp 'build-jar\pharmacy-backend.jar'
$newUi = Join-Path $patchApp 'frontend-build'
foreach ($line in Get-Content -LiteralPath (Join-Path $patchApp 'checksums.txt')) {
    if ($line -notmatch '^([0-9a-fA-F]{64})\s+(.+)$') { continue }
    $want = $Matches[1]; $file = Join-Path $patchApp $Matches[2]
    if (-not (Test-Path -LiteralPath $file)) { throw "Missing file: $file. Extract the whole zip first (right-click > Extract All)." }
    if ((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ne $want) { throw "Damaged file: $file. Copy the patch again." }
}
if ((Get-FreeGB $InstallDrive) -lt 2) { throw "Drive $($InstallDrive): has less than 2 GB free. Free some space and run the patch again." }
Good 'all files are complete'

# ------------------------------------------------------------------ Tesseract (the app keeps running meanwhile)
Step 'Tesseract (reads scanned bills and photos)'
$tessDir = Join-Path $T 'Tesseract-Zavetra'
$tessExe = Join-Path $tessDir 'tesseract.exe'
$tessReady = $false
if (Test-Tesseract $tessExe) { $tessReady = $true; Good 'already there' }
else {
    try {
        New-Item -ItemType Directory -Force -Path $tessDir | Out-Null
        Copy-Item -Path (Join-Path $patchApp 'tesseract\*') -Destination $tessDir -Recurse -Force
        Get-ChildItem -LiteralPath $tessDir -Recurse -File | Unblock-File -ErrorAction SilentlyContinue
        if (-not (Test-Tesseract $tessExe)) { throw 'it does not start. An antivirus may have blocked it.' }
        $tessReady = $true
        Good "put in $tessDir"
    } catch {
        Write-Warning "Tesseract: $($_.Exception.Message)"
        Write-Warning 'The rest of the patch continues. Only scanned bills and photos cannot be read until this is fixed.'
    }
}

# ------------------------------------------------------------------ database backup
Step 'Backing up the database'
$backupScript = Join-Path $InstallRoot 'scripts\backup-db.ps1'
try {
    if (-not (Test-Path $backupScript)) { throw "$backupScript was not found." }
    & $backupScript
    Good 'database backup done'
} catch {
    Write-Warning "The database backup failed: $($_.Exception.Message)"
    if ((Read-Host '  Continue WITHOUT a database backup? (y/N)') -notmatch '^(?i)y') { throw 'Stopped. The app was not changed.' }
}

# ------------------------------------------------------------------ save the current version
Step 'Saving the current version'
$save = Join-Path $saveRoot (Get-Date -Format 'yyyyMMdd-HHmmss')
New-Item -ItemType Directory -Force -Path (Join-Path $save 'frontend') | Out-Null
Copy-Item -LiteralPath (Join-Path $backendDir 'pharmacy-backend.jar') -Destination $save
Copy-Item -Path (Join-Path $frontendDir '*') -Destination (Join-Path $save 'frontend') -Recurse -Force
if (Test-Path $props) { Copy-Item -LiteralPath $props -Destination $save }
Write-Utf8 (Join-Path $save 'complete.txt') "Saved before: $version`r`n"
Good "saved in $save"

# ------------------------------------------------------------------ put in the new version
Step 'Installing the new version (the app is closed for about one minute)'
try {
    Stop-App
    Set-AppFiles $newJar $newUi
    if ($tessReady) { Set-Tesseract $props $tessExe }
    Start-App
} catch {
    Write-Host ''
    Write-Host "  The new version did not start: $($_.Exception.Message)" -ForegroundColor Red
    Write-Host '  Putting the old version back ...' -ForegroundColor Yellow
    Restore-Version $save
    Rename-Item -LiteralPath $save -NewName "$(Split-Path $save -Leaf)-restored"
    throw "The patch was NOT installed. The old version is running again and no data was lost. Send the files in $logs to Zavetra Tech & AI."
}
Set-ItemProperty -Path $regKey -Name 'PatchVersion' -Value $version -ErrorAction SilentlyContinue
Good 'new JAR and new screen are running'

# ------------------------------------------------------------------ everything must start by itself after a restart
Step 'Automatic start when the laptop is switched on'
$autoBad = @()
$mongoName = Get-Service -Name 'MongoDB*' -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty Name
if (-not $mongoName) { Write-Warning 'MongoDB is not a Windows service on this laptop, so it does not start by itself.'; $autoBad += 'MongoDB' }
foreach ($n in @($mongoName, 'PharmacyBackend', 'PharmacyUI') | Where-Object { $_ }) {
    if (-not (Get-Service -Name $n -ErrorAction SilentlyContinue)) { Write-Warning "$n is not installed as a service."; $autoBad += $n; continue }
    try {
        Set-Service -Name $n -StartupType Automatic
        Set-ServiceRecovery $n   # Windows starts it again if it stops
        $mode = (Get-CimInstance Win32_Service -Filter "Name='$n'").StartMode
        if ($mode -ne 'Auto') { throw "start type is $mode" }
        Good "$n starts by itself"
    } catch { Write-Warning "$($n): $($_.Exception.Message)"; $autoBad += $n }
}
$autoNote = if ($autoBad.Count) { "CHECK: $($autoBad -join ', ')" } else { 'yes, all 3 services' }

# keep the last 3 saved versions
Get-ChildItem -LiteralPath $saveRoot -Directory | Sort-Object Name -Descending | Select-Object -Skip 3 | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue

Write-Host ''
Write-Host '  ==================== PATCH COMPLETE ====================' -ForegroundColor Green
Write-Host "   Version      : $version"
Write-Host "   App          : http://localhost:$UiPort   (press Ctrl+F5 once in the browser)"
Write-Host "   Bill reader  : $(if ($tessReady) { 'ready (Tesseract, no internet needed)' } else { 'scanned bills NOT ready - see the message above' })"
Write-Host "   Auto start   : $autoNote"
Write-Host "   Old version  : $save   (to go back: Undo Patch.bat)"
Write-Host '   Your data and the licence date were not changed.'
