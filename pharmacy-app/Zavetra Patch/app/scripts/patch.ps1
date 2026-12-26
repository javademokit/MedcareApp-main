<#
  Zavetra Pharmacy - PATCH for a laptop where Zavetra is already installed and working.
  1. checks the patch files          2. makes sure Ollama (bill reader) is installed
  3. backs up the database           4. saves the current JAR and screen files
  5. puts in the new JAR + screen    6. starts the app and checks it; if it fails, the old version comes back by itself
  The database, Java, Node.js and MongoDB are not changed. In application.properties only the bill reader
  address is added, and only when it is missing.
  -Undo   puts back the version that was there before the last patch.
#>
[CmdletBinding()]
param([switch]$Undo, [switch]$SkipOllama, [int]$UiPort = 4173)
$ErrorActionPreference = 'Stop'
$patchApp = Split-Path -Parent $PSScriptRoot
$top = Split-Path -Parent $patchApp
$regKey = 'HKLM:\SOFTWARE\Zavetra\Pharmacy'
$script:RuntimeDir = Join-Path $top 'runtime'

# same values as the installer: Zavetra's own Ollama on its own port
$aiPort = 11534
$aiService = 'ZavetraOllama'
$aiModels = @('llama3.2', 'qwen2.5vl:7b')
$aiZipUrl = 'https://github.com/ollama/ollama/releases/latest/download/ollama-windows-amd64.zip'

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

function Test-Bundle([string]$Name) {
    $src = Join-Path $script:RuntimeDir $Name
    if (-not (Test-Path $src)) { return $false }
    return [bool](Get-ChildItem -LiteralPath $src -Force | Where-Object { $_.Name -notmatch '^(README|\.)' } | Select-Object -First 1)
}

function Expand-Bundle([string]$Name, [string]$Dest) {
    if (-not (Test-Bundle $Name)) { return $false }
    $src = Join-Path $script:RuntimeDir $Name
    # the program is not usable in $Dest (that is why we are here): start from an empty folder
    if (Test-Path $Dest) { Remove-Item -LiteralPath $Dest -Recurse -Force -ErrorAction SilentlyContinue }
    New-Item -ItemType Directory -Force -Path $Dest | Out-Null
    $zips = @(Get-ChildItem -LiteralPath $src -Filter '*.zip' -File)
    if ($zips.Count -gt 0) {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        foreach ($z in $zips) {
            Write-Host "  unpacking $($z.Name) (offline) ..."
            [IO.Compression.ZipFile]::ExtractToDirectory($z.FullName, $Dest)
        }
    } else {
        Write-Host "  copying runtime\$Name (offline) ..."
        Get-ChildItem -LiteralPath $src -Force | Where-Object { $_.Name -notmatch '^(README|\.)' } |
            ForEach-Object { Copy-Item -LiteralPath $_.FullName -Destination $Dest -Recurse -Force }
    }
    return $true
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

function Invoke-Nssm([string[]]$NssmArgs) {
    $out = & $script:Nssm @NssmArgs 2>&1
    if ($LASTEXITCODE -ne 0) {
        $text = (($out | Out-String) -replace "`0", '').Trim()
        throw "nssm $($NssmArgs -join ' ') failed (exit code $LASTEXITCODE): $text"
    }
}

function Set-Service-Nssm([string]$Name, [string]$Exe, [string]$AppArgs, [string]$Dir, [string]$Log) {
    if (-not $Exe -or -not (Test-Path -LiteralPath $Exe)) { throw "Cannot create service $($Name): program not found ($Exe)." }
    if (-not $AppArgs) { throw "Cannot create service $($Name): no start arguments." }
    if (-not (Get-Service -Name $Name -ErrorAction SilentlyContinue)) {
        Invoke-Nssm @('install', $Name, $Exe)
    } else { Stop-Service -Name $Name -Force -ErrorAction SilentlyContinue }
    Invoke-Nssm @('set', $Name, 'Application', $Exe)
    Invoke-Nssm @('set', $Name, 'AppParameters', $AppArgs)
    Invoke-Nssm @('set', $Name, 'AppDirectory', $Dir)
    Invoke-Nssm @('set', $Name, 'AppStdout', "$Log.out.log")
    Invoke-Nssm @('set', $Name, 'AppStderr', "$Log.err.log")
    Invoke-Nssm @('set', $Name, 'AppRotateFiles', '1')
    Invoke-Nssm @('set', $Name, 'AppRotateBytes', '10485760')
    Invoke-Nssm @('set', $Name, 'AppExit', 'Default', 'Restart')
    Invoke-Nssm @('set', $Name, 'AppRestartDelay', '5000')
    Invoke-Nssm @('set', $Name, 'Start', 'SERVICE_AUTO_START')
}

function Set-ServiceRecovery([string]$Name) {
    if (-not (Get-Service -Name $Name -ErrorAction SilentlyContinue)) { return }
    & sc.exe failure $Name reset= 86400 actions= restart/5000/restart/10000/restart/60000 | Out-Null
    & sc.exe failureflag $Name 1 | Out-Null
}

function Save-WebFile([string]$Url, [string]$Dest) {
    $curl = Join-Path $env:SystemRoot 'System32\curl.exe'
    if (Test-Path $curl) {
        # curl continues a broken download (-C -) and shows its own progress
        & $curl -fL --retry 5 --retry-delay 5 -C - -o $Dest $Url
        if ($LASTEXITCODE -eq 0) { return }
        Write-Host '  download interrupted - trying another way ...' -ForegroundColor DarkYellow
        Remove-Item -LiteralPath $Dest -Force -ErrorAction SilentlyContinue
    }
    $old = $ProgressPreference; $ProgressPreference = 'SilentlyContinue'   # the progress bar makes this very slow
    try {
        [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
        Invoke-WebRequest -Uri $Url -OutFile $Dest -UseBasicParsing
    } finally { $ProgressPreference = $old }
}

function Find-Ollama([string]$OllamaDir) {
    if (-not (Test-Path $OllamaDir)) { return $null }
    return Get-ChildItem -Path $OllamaDir -Filter 'ollama.exe' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName
}

function Install-Ollama([string]$OllamaDir) {
    if (Find-Ollama $OllamaDir) { return 'have' }
    if ((Expand-Bundle 'ollama' $OllamaDir) -and (Find-Ollama $OllamaDir)) { return 'offline' }
    if ((Get-FreeGB $InstallDrive) -lt 6) { throw "not enough free space on drive $($InstallDrive): for Ollama." }
    Write-Host '  downloading Ollama (about 2 GB, internet) ...'
    $zip = Join-Path $tempDir 'ollama-windows-amd64.zip'
    Remove-Item -LiteralPath $zip -Force -ErrorAction SilentlyContinue
    Save-WebFile $aiZipUrl $zip
    Write-Host '  unpacking Ollama ...'
    if (Test-Path $OllamaDir) { Remove-Item -LiteralPath $OllamaDir -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $OllamaDir | Out-Null
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    try { [IO.Compression.ZipFile]::ExtractToDirectory($zip, $OllamaDir) }
    catch { Remove-Item -LiteralPath $OllamaDir -Recurse -Force -ErrorAction SilentlyContinue; throw }
    finally { Remove-Item -LiteralPath $zip -Force -ErrorAction SilentlyContinue }
    if (-not (Find-Ollama $OllamaDir)) { throw 'ollama.exe was not found in the download.' }
    return 'internet'
}

function Get-ModelManifest([string]$ModelsDir, [string]$Model) {
    $name, $tag = $Model -split ':', 2
    if (-not $tag) { $tag = 'latest' }
    return [IO.Path]::Combine($ModelsDir, 'manifests', 'registry.ollama.ai', 'library', $name, $tag)
}

function Get-MissingModels([string]$ModelsDir) {
    return @($aiModels | Where-Object { -not (Test-Path -LiteralPath (Get-ModelManifest $ModelsDir $_)) })
}

function Install-AiModels([string]$OllamaExe, [string]$ModelsDir) {
    if ((Get-MissingModels $ModelsDir) -and (Test-Bundle 'ollama-models')) {
        Write-Host '  copying the AI models (offline, about 8 GB) ...'
        & robocopy.exe (Join-Path $script:RuntimeDir 'ollama-models') $ModelsDir /E /R:2 /W:2 /XF README.txt /NFL /NDL /NJH /NJS /NP | Out-Null
        if ($LASTEXITCODE -ge 8) { Write-Warning "Copying the AI models failed (robocopy code $LASTEXITCODE)." }
        $global:LASTEXITCODE = 0
    }
    $missing = @(Get-MissingModels $ModelsDir)
    if ($missing.Count -eq 0) { return @() }
    if ((Get-FreeGB $InstallDrive) -lt 10) { Write-Warning "Drive $($InstallDrive): needs at least 10 GB free for the AI models."; return $missing }
    $env:OLLAMA_HOST = "127.0.0.1:$aiPort"
    foreach ($model in $missing) {
        for ($try = 1; $try -le 3; $try++) {
            Write-Host "  downloading $model (internet, try $try of 3) ..."
            # no output capture: Ollama shows its own progress. A repeated try continues where it stopped.
            & $OllamaExe pull $model | Out-Host
            if ($LASTEXITCODE -eq 0) { break }
            Start-Sleep -Seconds 5
        }
    }
    $global:LASTEXITCODE = 0
    return @(Get-MissingModels $ModelsDir)
}

function Test-AiAnswer {
    $body = @{ model = $aiModels[0]; prompt = 'Say OK'; stream = $false; options = @{ num_predict = 5 } } | ConvertTo-Json
    try {
        $r = Invoke-RestMethod -Uri "http://127.0.0.1:$aiPort/api/generate" -Method Post -Body $body -ContentType 'application/json' -TimeoutSec 300
        return [bool]$r.response
    } catch { return $false }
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

# ------------------------------------------------------------------ Ollama (the app keeps running meanwhile)
$aiNote = 'not checked'
$aiReady = $false
$aiModelsDir = Join-Path $T 'OllamaModels'
if (-not $SkipOllama) {
    Step 'Ollama (reads supplier bills)'
    $tempDir = Join-Path $T 'temp'
    New-Item -ItemType Directory -Force -Path $tempDir, $aiModelsDir | Out-Null
    try {
        if (Get-Service -Name $aiService -ErrorAction SilentlyContinue) {
            Set-Service -Name $aiService -StartupType Automatic
            if ((Get-Service -Name $aiService).Status -ne 'Running') { Start-Service -Name $aiService }
            Good 'already installed as a Windows service - kept as it is'
        } else {
            if (-not $script:Nssm) { throw 'nssm.exe was not found. Run the full installer once.' }
            $how = Install-Ollama (Join-Path $T 'Ollama')
            $exe = Find-Ollama (Join-Path $T 'Ollama')
            Set-Service-Nssm $aiService $exe 'serve' (Split-Path $exe) (Join-Path $logs 'ollama')
            Invoke-Nssm @('set', $aiService, 'AppEnvironmentExtra', "OLLAMA_HOST=127.0.0.1:$aiPort", "OLLAMA_MODELS=$aiModelsDir")
            Set-ServiceRecovery $aiService
            Start-Service -Name $aiService
            Good "Ollama installed ($how)"
        }
        Wait-Url "http://127.0.0.1:$aiPort/api/version" 90 'Ollama'
        $aiReady = $true
        $aiNote = 'running'
    } catch {
        Write-Warning "Ollama: $($_.Exception.Message)"
        Write-Warning 'The rest of the patch continues. Billing and stock work without Ollama.'
        $aiNote = 'NOT ready - run the patch again'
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
    if ($aiReady -and (Test-Path $props) -and -not (Select-String -Path $props -Pattern 'local-bill.base-url' -SimpleMatch -Quiet)) {
        Add-Settings $props @(
            "pharmacy.ai.local-bill.base-url=http://127.0.0.1:$aiPort",
            'pharmacy.ai.local-bill.timeout-seconds=600',
            'pharmacy.ai.local-bill.vision-timeout-seconds=900')
    }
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
foreach ($n in @($mongoName, $aiService, 'PharmacyBackend', 'PharmacyUI') | Where-Object { $_ }) {
    if (-not (Get-Service -Name $n -ErrorAction SilentlyContinue)) { Write-Warning "$n is not installed as a service."; $autoBad += $n; continue }
    try {
        Set-Service -Name $n -StartupType Automatic
        Set-ServiceRecovery $n   # Windows starts it again if it stops
        $mode = (Get-CimInstance Win32_Service -Filter "Name='$n'").StartMode
        if ($mode -ne 'Auto') { throw "start type is $mode" }
        Good "$n starts by itself"
    } catch { Write-Warning "$($n): $($_.Exception.Message)"; $autoBad += $n }
}
$autoNote = if ($autoBad.Count) { "CHECK: $($autoBad -join ', ')" } else { 'yes, all 4 services' }

# keep the last 3 saved versions
Get-ChildItem -LiteralPath $saveRoot -Directory | Sort-Object Name -Descending | Select-Object -Skip 3 | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue

# ------------------------------------------------------------------ AI models (last: the app already works)
if ($aiReady) {
    Step 'AI models of the bill reader'
    try {
        if (@(Get-MissingModels $aiModelsDir).Count -eq 0) { Good 'already installed' }
        else {
            Write-Host '  The app is ready to use now. Do not close this window: the AI models are being added (up to 8 GB).' -ForegroundColor Green
            $exe = Find-Ollama (Join-Path $T 'Ollama')
            if (-not $exe) { throw 'ollama.exe was not found.' }
            $missing = @(Install-AiModels $exe $aiModelsDir)
            if ($missing.Count -gt 0) { throw "missing: $($missing -join ', '). Connect to the internet and run the patch again." }
            Restart-Service -Name $aiService -Force
            Wait-Url "http://127.0.0.1:$aiPort/api/version" 90 'Ollama'
            Good ($aiModels -join ' + ')
        }
        Write-Host '  testing the bill reader (up to 5 minutes the first time) ...'
        if (Test-AiAnswer) { Good 'the bill reader answers'; $aiNote = 'running and tested' }
        else { Write-Warning "The bill reader gave no answer. See $logs\ollama.err.log"; $aiNote = 'installed, but the test gave no answer' }
    } catch { Write-Warning "AI models: $($_.Exception.Message)"; $aiNote = 'AI models not complete - run the patch again with internet' }
}

Write-Host ''
Write-Host '  ==================== PATCH COMPLETE ====================' -ForegroundColor Green
Write-Host "   Version      : $version"
Write-Host "   App          : http://localhost:$UiPort   (press Ctrl+F5 once in the browser)"
Write-Host "   Bill reader  : $aiNote"
Write-Host "   Auto start   : $autoNote"
Write-Host "   Old version  : $save   (to go back: Undo Patch.bat)"
Write-Host '   Your data and the licence date were not changed.'
