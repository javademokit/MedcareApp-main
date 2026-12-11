[CmdletBinding()]
param(
    [string]$InstallRoot = 'C:\PharmaOne',
    [string]$BackendJarPath,
    [string]$FrontendBuildPath
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

function Assert-Administrator {
    $identity = [System.Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = New-Object -TypeName System.Security.Principal.WindowsPrincipal -ArgumentList $identity
    if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw 'Run this script from an elevated PowerShell window.'
    }
}

function Invoke-Checked {
    param(
        [Parameter(Mandatory = $true)][string]$FilePath,
        [Parameter(Mandatory = $true)][string[]]$ArgumentList
    )
    & $FilePath @ArgumentList
    if ($LASTEXITCODE -ne 0) {
        throw "$FilePath failed with exit code $LASTEXITCODE."
    }
}

function Refresh-Path {
    $machinePath = [Environment]::GetEnvironmentVariable('Path', 'Machine')
    $userPath = [Environment]::GetEnvironmentVariable('Path', 'User')
    $env:Path = "$machinePath;$userPath"
}

function Install-WingetPackage {
    param([Parameter(Mandatory = $true)][string]$Id)
    Invoke-Checked -FilePath $script:Winget -ArgumentList @(
        'install', '--id', $Id, '--exact', '--silent',
        '--accept-source-agreements', '--accept-package-agreements'
    )
    Refresh-Path
}

function Find-CommandPath {
    param([Parameter(Mandatory = $true)][string]$Name)
    $command = Get-Command $Name -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    throw "Required command '$Name' was not found after installing its package."
}

function Find-Java17Home {
    $candidate = Join-Path $env:ProgramFiles 'Eclipse Adoptium'
    return Get-ChildItem -LiteralPath $candidate -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -match '^jdk-17' } |
        Sort-Object Name -Descending |
        Select-Object -First 1 -ExpandProperty FullName
}

function Assert-MongoPortAvailable {
    $connection = New-Object System.Net.Sockets.TcpClient
    try {
        $connection.Connect('127.0.0.1', 27017)
        throw 'Port 27017 is already in use. The installer will not replace or reconfigure that service.'
    }
    catch [System.Net.Sockets.SocketException] {}
    finally { $connection.Close() }
}

function New-RandomToken {
    param([ValidateRange(16, 128)][int]$Length = 48)
    $bytes = New-Object byte[] $Length
    $generator = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $generator.GetBytes($bytes) } finally { $generator.Dispose() }
    $alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'
    $result = New-Object System.Text.StringBuilder
    foreach ($byte in $bytes) {
        [void]$result.Append($alphabet[[int]$byte % $alphabet.Length])
    }
    return $result.ToString()
}

function Convert-SecureStringToPlainText {
    param([Parameter(Mandatory = $true)][Security.SecureString]$Value)
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Value)
    try {
        return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
    }
    finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
    }
}

function Invoke-MongoShell {
    param([Parameter(Mandatory = $true)][string]$JavaScript)
    $temporaryScript = Join-Path (Join-Path $env:ProgramData 'PharmaOne\MongoDB') "$([guid]::NewGuid().ToString('N')).js"
    Write-Utf8File -Path $temporaryScript -Content $JavaScript
    Set-RestrictedAcl -Path $temporaryScript -Grant @(
        'NT AUTHORITY\SYSTEM:F', 'BUILTIN\Administrators:F'
    )
    try {
        $output = & $script:Mongosh '--quiet' '--host' '127.0.0.1' '--port' '27017' $temporaryScript 2>&1
        $exitCode = $LASTEXITCODE
        if ($exitCode -ne 0) {
            throw "MongoDB shell command failed with exit code $exitCode`: $output"
        }
        return ($output -join "`n").Trim()
    }
    finally {
        Remove-Item -LiteralPath $temporaryScript -Force
    }
}

function Wait-ForMongo {
    $lastError = 'no response'
    for ($attempt = 0; $attempt -lt 60; $attempt++) {
        try {
            if ((Invoke-MongoShell 'db.adminCommand({ping:1}).ok') -eq '1') { return }
        }
        catch { $lastError = $_.Exception.Message }
        Start-Sleep -Seconds 2
    }
    throw "MongoDB did not become ready: $lastError. Check the MongoDB Windows service and log."
}

function Set-RestrictedAcl {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)][string[]]$Grant
    )
    Invoke-Checked -FilePath $script:Icacls -ArgumentList (@($Path, '/inheritance:r', '/grant:r') + $Grant)
}

function Write-Utf8File {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)][string]$Content
    )
    [IO.File]::WriteAllText($Path, $Content, [System.Text.UTF8Encoding]::new($false))
}

function Configure-MongoDb {
    if (Get-Service -Name 'MongoDB' -ErrorAction SilentlyContinue) {
        throw "A MongoDB service already exists. This installer will not modify an existing database or service. Back it up and follow DEPLOYMENT.md for a planned migration."
    }

    Install-WingetPackage 'MongoDB.Server'
    if (-not (Get-Command 'mongosh.exe' -ErrorAction SilentlyContinue)) {
        Install-WingetPackage 'MongoDB.Shell'
    }
    Refresh-Path
    $script:Mongosh = Find-CommandPath 'mongosh.exe'

    $mongoService = Get-CimInstance Win32_Service -Filter "Name='MongoDB'"
    if (-not $mongoService) { throw 'MongoDB installed, but its Windows service was not found.' }
    Set-Service -Name 'MongoDB' -StartupType Automatic
    if ($mongoService.PathName -notmatch '(?i)(?:--config|-f)\s+"([^"]+)"') {
        throw 'Could not safely locate the MongoDB service configuration file.'
    }
    $mongoConfig = $Matches[1]
    if (-not (Test-Path -LiteralPath $mongoConfig)) {
        throw "MongoDB configuration file was not found at $mongoConfig."
    }

    $mongoRoot = Join-Path $env:ProgramData 'PharmaOne\MongoDB'
    $mongoData = Join-Path $mongoRoot 'data'
    $mongoLogs = Join-Path $mongoRoot 'log'
    $keyFile = Join-Path $mongoRoot 'replica-set.key'
    New-Item -ItemType Directory -Force -Path $mongoData, $mongoLogs | Out-Null
    $mongoAccount = $mongoService.StartName
    foreach ($directory in @($mongoRoot, $mongoData, $mongoLogs)) {
        Set-RestrictedAcl -Path $directory -Grant @(
            "${mongoAccount}:(OI)(CI)F",
            'NT AUTHORITY\SYSTEM:(OI)(CI)F', 'BUILTIN\Administrators:(OI)(CI)F'
        )
    }

    $rootPasswordSecure = Read-Host 'Enter a new MongoDB administrator password (at least 16 characters)' -AsSecureString
    $rootPassword = Convert-SecureStringToPlainText $rootPasswordSecure
    if ($rootPassword.Length -lt 16) { throw 'MongoDB administrator password must be at least 16 characters.' }
    $confirmationSecure = Read-Host 'Re-enter the MongoDB administrator password' -AsSecureString
    $confirmation = Convert-SecureStringToPlainText $confirmationSecure
    if ($rootPassword -cne $confirmation) { throw 'MongoDB administrator passwords did not match.' }
    Remove-Variable confirmation, confirmationSecure, rootPasswordSecure

    Stop-Service -Name 'MongoDB' -Force -ErrorAction SilentlyContinue
    $backupConfig = "$mongoConfig.backup-$(Get-Date -Format yyyyMMddHHmmss)"
    Copy-Item -LiteralPath $mongoConfig -Destination $backupConfig
    $initialConfig = @"
storage:
  dbPath: '$($mongoData -replace '\\','/')'
systemLog:
  destination: file
  path: '$(($mongoLogs + '\mongod.log') -replace '\\','/')'
  logAppend: true
net:
  port: 27017
  bindIp: 127.0.0.1
replication:
  replSetName: rs0
"@
    Write-Utf8File -Path $mongoConfig -Content $initialConfig
    Start-Service -Name 'MongoDB'
    Wait-ForMongo

    $replicaState = ''
    try { $replicaState = Invoke-MongoShell 'rs.status().myState' } catch {}
    if ($replicaState -ne '1') {
        [void](Invoke-MongoShell 'rs.initiate({_id:"rs0",members:[{_id:0,host:"127.0.0.1:27017"}]})')
    }
    $isPrimary = $false
    $replicaError = 'no response'
    for ($attempt = 0; $attempt -lt 60; $attempt++) {
        try {
            if ((Invoke-MongoShell 'rs.status().myState') -eq '1') { $isPrimary = $true; break }
        }
        catch { $replicaError = $_.Exception.Message }
        Start-Sleep -Seconds 2
    }
    if (-not $isPrimary) { throw "MongoDB replica set did not elect a primary: $replicaError" }

    $appPassword = New-RandomToken -Length 48
    $rootPasswordJson = ConvertTo-Json -InputObject $rootPassword -Compress
    $appPasswordJson = ConvertTo-Json -InputObject $appPassword -Compress
    $userSetup = @"
db.getSiblingDB('admin').createUser({user:'pharmaone_admin',pwd:$rootPasswordJson,roles:[{role:'root',db:'admin'}]});
db.getSiblingDB('pharmaone').createUser({user:'pharmaone_app',pwd:$appPasswordJson,roles:[{role:'readWrite',db:'pharmaone'}]});
"@
    [void](Invoke-MongoShell $userSetup)

    $keyBytes = New-Object byte[] 48
    $generator = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $generator.GetBytes($keyBytes) } finally { $generator.Dispose() }
    Write-Utf8File -Path $keyFile -Content ([Convert]::ToBase64String($keyBytes))
    Set-RestrictedAcl -Path $keyFile -Grant @(
        "${mongoAccount}:R", 'NT AUTHORITY\SYSTEM:F', 'BUILTIN\Administrators:F'
    )

    $secureConfig = @"
storage:
  dbPath: '$($mongoData -replace '\\','/')'
systemLog:
  destination: file
  path: '$(($mongoLogs + '\mongod.log') -replace '\\','/')'
  logAppend: true
net:
  port: 27017
  bindIp: 127.0.0.1
replication:
  replSetName: rs0
security:
  authorization: enabled
  keyFile: '$($keyFile -replace '\\','/')'
"@
    Stop-Service -Name 'MongoDB' -Force
    Write-Utf8File -Path $mongoConfig -Content $secureConfig
    Start-Service -Name 'MongoDB'

    $script:MongoUri = "mongodb://pharmaone_app:$appPassword@127.0.0.1:27017/pharmaone?authSource=pharmaone&replicaSet=rs0"
    $script:InitialMongoRootPassword = $rootPassword
    $script:GeneratedAppPassword = $appPassword
}

function Find-Nssm {
    $command = Get-Command 'nssm.exe' -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    $candidates = @(
        (Join-Path $env:ProgramFiles 'NSSM\win64\nssm.exe'),
        (Join-Path $env:ProgramFiles 'NSSM\win32\nssm.exe'),
        (Join-Path $env:LOCALAPPDATA 'Microsoft\WinGet\Packages')
    )
    foreach ($candidate in $candidates[0..1]) {
        if (Test-Path -LiteralPath $candidate) { return $candidate }
    }
    $wingetRoot = $candidates[2]
    if (Test-Path -LiteralPath $wingetRoot) {
        $found = Get-ChildItem -LiteralPath $wingetRoot -Filter 'nssm.exe' -File -Recurse -ErrorAction SilentlyContinue |
            Select-Object -First 1
        if ($found) { return $found.FullName }
    }
    return $null
}

function Configure-NssmService {
    param(
        [Parameter(Mandatory = $true)][string]$Name,
        [Parameter(Mandatory = $true)][string]$Executable,
        [Parameter(Mandatory = $true)][string]$Arguments,
        [Parameter(Mandatory = $true)][string]$WorkingDirectory,
        [Parameter(Mandatory = $true)][string]$LogPrefix
    )
    if (-not (Get-Service -Name $Name -ErrorAction SilentlyContinue)) {
        Invoke-Checked -FilePath $script:Nssm -ArgumentList @('install', $Name, $Executable)
    }
    else {
        Stop-Service -Name $Name -Force -ErrorAction SilentlyContinue
    }
    Invoke-Checked -FilePath $script:Nssm -ArgumentList @('set', $Name, 'AppParameters', $Arguments)
    Invoke-Checked -FilePath $script:Nssm -ArgumentList @('set', $Name, 'AppDirectory', $WorkingDirectory)
    Invoke-Checked -FilePath $script:Nssm -ArgumentList @('set', $Name, 'AppStdout', "$LogPrefix.out.log")
    Invoke-Checked -FilePath $script:Nssm -ArgumentList @('set', $Name, 'AppStderr', "$LogPrefix.err.log")
    Invoke-Checked -FilePath $script:Nssm -ArgumentList @('set', $Name, 'AppRotateFiles', '1')
    Invoke-Checked -FilePath $script:Nssm -ArgumentList @('set', $Name, 'AppRotateBytes', '10485760')
    Invoke-Checked -FilePath $script:Nssm -ArgumentList @('set', $Name, 'AppExit', 'Default', 'Restart')
    Invoke-Checked -FilePath $script:Nssm -ArgumentList @('set', $Name, 'AppRestartDelay', '5000')
    Invoke-Checked -FilePath $script:Nssm -ArgumentList @('set', $Name, 'Start', 'SERVICE_AUTO_START')
}

function Wait-ForBackendLogin {
    param([Parameter(Mandatory = $true)][string]$Username, [Parameter(Mandatory = $true)][string]$Password)
    $body = @{ username = $Username; password = $Password } | ConvertTo-Json -Compress
    $lastError = 'login response did not contain a token'
    for ($attempt = 0; $attempt -lt 90; $attempt++) {
        try {
            $response = Invoke-RestMethod -Uri 'http://127.0.0.1:8080/api/v1/auth/login' `
                -Method Post -ContentType 'application/json' -Body $body -TimeoutSec 5
            if ($response.token) { return }
        }
        catch { $lastError = $_.Exception.Message }
        Start-Sleep -Seconds 2
    }
    throw "The backend did not accept the bootstrap login: $lastError. See $script:LogDirectory\backend.err.log."
}

function Wait-ForFrontend {
    $lastError = 'no response'
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        try {
            $response = Invoke-WebRequest -Uri 'http://127.0.0.1:4173/' -UseBasicParsing -TimeoutSec 5
            if ($response.StatusCode -eq 200) { return }
            $lastError = "unexpected HTTP status $($response.StatusCode)"
        }
        catch { $lastError = $_.Exception.Message }
        Start-Sleep -Seconds 2
    }
    throw "The frontend did not become available: $lastError. See $script:LogDirectory\frontend.err.log."
}

Assert-Administrator
$wingetCommand = Get-Command 'winget.exe' -ErrorAction SilentlyContinue
if (-not $wingetCommand) {
    throw 'winget was not found. Install Microsoft App Installer, then run this script again.'
}
$script:Winget = $wingetCommand.Source
$script:Icacls = (Get-Command 'icacls.exe' -ErrorAction Stop).Source
$sourceRoot = $PSScriptRoot
$hasBackendJar = -not [string]::IsNullOrWhiteSpace($BackendJarPath)
$hasFrontendBuild = -not [string]::IsNullOrWhiteSpace($FrontendBuildPath)
if ($hasBackendJar -ne $hasFrontendBuild) {
    throw 'Provide both -BackendJarPath and -FrontendBuildPath, or provide neither to build from source.'
}
$useProvidedArtifacts = $hasBackendJar -and $hasFrontendBuild
if ($useProvidedArtifacts) {
    $jarSource = (Resolve-Path -LiteralPath $BackendJarPath).ProviderPath
    $frontendBuildDirectory = (Resolve-Path -LiteralPath $FrontendBuildPath).ProviderPath
    if (-not (Test-Path -LiteralPath $jarSource -PathType Leaf) -or
        [IO.Path]::GetExtension($jarSource) -ne '.jar') {
        throw '-BackendJarPath must point to an existing .jar file.'
    }
    if (-not (Test-Path -LiteralPath $frontendBuildDirectory -PathType Container) -or
        -not (Test-Path -LiteralPath (Join-Path $frontendBuildDirectory 'index.html') -PathType Leaf)) {
        throw '-FrontendBuildPath must point to a built React folder containing index.html.'
    }
}
else {
    if (-not (Test-Path (Join-Path $sourceRoot 'backend\pom.xml')) -or
        -not (Test-Path (Join-Path $sourceRoot 'frontend\package-lock.json'))) {
        throw 'Run this script from the pharmacy-app source folder, or pass both built artifact paths.'
    }
}

$resolvedInstallRoot = [IO.Path]::GetFullPath($InstallRoot)
$markerPath = Join-Path $resolvedInstallRoot '.pharmaone-deployment'
$firstInstall = -not (Test-Path -LiteralPath $markerPath)
if ($firstInstall -and (Test-Path -LiteralPath $resolvedInstallRoot)) {
    $existing = Get-ChildItem -LiteralPath $resolvedInstallRoot -Force -ErrorAction SilentlyContinue
    if ($existing) {
        throw "$resolvedInstallRoot already contains files and is not a managed PharmaOne deployment. Choose another -InstallRoot."
    }
}
if ($firstInstall) {
    if (Get-Service -Name 'MongoDB' -ErrorAction SilentlyContinue) {
        throw 'A MongoDB Windows service already exists. The installer will not modify an existing database or service.'
    }
    Assert-MongoPortAvailable
}

if (-not (Get-Command 'node.exe' -ErrorAction SilentlyContinue)) {
    Install-WingetPackage 'OpenJS.NodeJS.LTS'
}
if (-not (Find-Java17Home)) {
    Install-WingetPackage 'EclipseAdoptium.Temurin.17.JDK'
}
if (-not $useProvidedArtifacts -and -not (Get-Command 'mvn.cmd' -ErrorAction SilentlyContinue)) {
    Install-WingetPackage 'Apache.Maven'
}
if (-not (Find-Nssm)) {
    Install-WingetPackage 'NSSM.NSSM'
}
Refresh-Path

$script:Nssm = Find-Nssm
if (-not $script:Nssm) { throw 'NSSM was installed but nssm.exe could not be located.' }
$node = Find-CommandPath 'node.exe'
$nodeVersion = (& $node --version).Trim().TrimStart('v')
if ([version]$nodeVersion -lt [version]'18.0') {
    throw "Node.js 18 or newer is required; found $nodeVersion. Upgrade Node.js and rerun."
}
$javaHome = Find-Java17Home
if (-not $javaHome) { throw 'Temurin JDK 17 was not found under Program Files.' }
$env:JAVA_HOME = $javaHome
$env:Path = "$javaHome\bin;$env:Path"

if (-not $useProvidedArtifacts) {
    $npm = Find-CommandPath 'npm.cmd'
    $maven = Find-CommandPath 'mvn.cmd'
    Write-Host 'Building the Spring Boot backend and React frontend...'
    Push-Location $sourceRoot
    try {
        Invoke-Checked -FilePath $maven -ArgumentList @('-B', '-f', 'backend\pom.xml', 'clean', 'package')
        Push-Location (Join-Path $sourceRoot 'frontend')
        try {
            Invoke-Checked -FilePath $npm -ArgumentList @('ci')
            $oldApiBaseUrl = $env:VITE_API_BASE_URL
            try {
                $env:VITE_API_BASE_URL = '/api/v1'
                Invoke-Checked -FilePath $npm -ArgumentList @('run', 'build')
            }
            finally {
                if ($null -eq $oldApiBaseUrl) { Remove-Item Env:VITE_API_BASE_URL -ErrorAction SilentlyContinue }
                else { $env:VITE_API_BASE_URL = $oldApiBaseUrl }
            }
        }
        finally { Pop-Location }
    }
    finally { Pop-Location }
    $jarSource = Join-Path $sourceRoot 'backend\target\pharmacy-backend-1.0.0.jar'
    $frontendBuildDirectory = Join-Path $sourceRoot 'frontend\dist'
}

if ($firstInstall) {
    $adminUsername = Read-Host 'Choose the initial Admin username (3-50 lowercase letters, digits, dot, underscore or hyphen)'
    if ($adminUsername -notmatch '^[a-z0-9._-]{3,50}$') {
        throw 'Admin username must match ^[a-z0-9._-]{3,50}$.'
    }
    $adminFullName = Read-Host 'Enter the initial Admin full name'
    if ([string]::IsNullOrWhiteSpace($adminFullName)) { throw 'Admin full name cannot be empty.' }
    Configure-MongoDb
    $adminPassword = New-RandomToken -Length 32
    $jwtSecret = New-RandomToken -Length 64
    $backendDirectory = Join-Path $resolvedInstallRoot 'backend'
    $frontendDirectory = Join-Path $resolvedInstallRoot 'frontend'
    $script:LogDirectory = Join-Path $env:ProgramData 'PharmaOne\logs'
    New-Item -ItemType Directory -Force -Path $backendDirectory, $frontendDirectory, $script:LogDirectory | Out-Null
    Set-RestrictedAcl -Path $script:LogDirectory -Grant @(
        'NT AUTHORITY\SYSTEM:(OI)(CI)F', 'BUILTIN\Administrators:(OI)(CI)F'
    )
    $encodedMongoUri = $script:MongoUri
    $localProperties = @"
spring.data.mongodb.uri=$encodedMongoUri
server.address=127.0.0.1
server.port=8080
app.cors-origin=http://127.0.0.1:4173
app.jwt.secret=$jwtSecret
pharmacy.demo-data.enabled=false
app.default-users[0].username=$adminUsername
app.default-users[0].full-name=$adminFullName
app.default-users[0].password=$adminPassword
app.default-users[0].roles[0]=ADMIN
app.default-users[0].active=true
"@
    $configPath = Join-Path $backendDirectory 'application-local.properties'
    Write-Utf8File -Path $configPath -Content $localProperties
    Set-RestrictedAcl -Path $configPath -Grant @(
        'NT AUTHORITY\SYSTEM:F', 'BUILTIN\Administrators:F'
    )
    Write-Utf8File -Path $markerPath -Content "PharmaOne Windows deployment`r`n"
}
else {
    $adminUsername = ''
    $adminPassword = ''
    $backendDirectory = Join-Path $resolvedInstallRoot 'backend'
    $frontendDirectory = Join-Path $resolvedInstallRoot 'frontend'
    $script:LogDirectory = Join-Path $env:ProgramData 'PharmaOne\logs'
    if (-not (Test-Path (Join-Path $backendDirectory 'application-local.properties'))) {
        throw 'Managed deployment marker exists but application-local.properties is missing; refusing to recreate credentials.'
    }
}

New-Item -ItemType Directory -Force -Path $backendDirectory, $frontendDirectory, $script:LogDirectory | Out-Null
if (-not $firstInstall) {
    Stop-Service -Name 'PharmaOneBackend' -Force -ErrorAction SilentlyContinue
    Stop-Service -Name 'PharmaOneFrontend' -Force -ErrorAction SilentlyContinue
}
if (-not (Test-Path -LiteralPath $jarSource)) { throw "Backend JAR not found at $jarSource." }
Copy-Item -LiteralPath $jarSource -Destination (Join-Path $backendDirectory 'pharmacy-backend-1.0.0.jar') -Force
Copy-Item -Path (Join-Path $frontendBuildDirectory '*') -Destination $frontendDirectory -Recurse -Force

$staticServer = @'
'use strict';
const fs = require('node:fs');
const http = require('node:http');
const path = require('node:path');
const root = path.resolve(__dirname, 'frontend');
const index = path.join(root, 'index.html');
const types = {
  '.css': 'text/css; charset=utf-8', '.html': 'text/html; charset=utf-8',
  '.ico': 'image/x-icon', '.js': 'text/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8', '.png': 'image/png',
  '.svg': 'image/svg+xml', '.webp': 'image/webp', '.woff': 'font/woff',
  '.woff2': 'font/woff2'
};
http.createServer((request, response) => {
  if (request.url === '/api' || request.url.startsWith('/api/')) {
    const upstream = http.request({
      hostname: '127.0.0.1',
      port: 8080,
      path: request.url,
      method: request.method,
      headers: { ...request.headers, host: '127.0.0.1:8080' }
    }, upstreamResponse => {
      response.writeHead(upstreamResponse.statusCode || 502, upstreamResponse.headers);
      upstreamResponse.pipe(response);
    });
    upstream.on('error', error => {
      console.error('Backend proxy error:', error.message);
      if (!response.headersSent) response.writeHead(502).end('Backend unavailable');
      else response.destroy();
    });
    request.pipe(upstream);
    return;
  }
  if (request.method !== 'GET' && request.method !== 'HEAD') {
    response.writeHead(405, { Allow: 'GET, HEAD' }).end();
    return;
  }
  let rawPath;
  let pathname;
  try { rawPath = decodeURIComponent(request.url.split('?')[0]); }
  catch { response.writeHead(400).end(); return; }
  if (rawPath.split(/[\\/]/).includes('..')) {
    response.writeHead(403).end();
    return;
  }
  try { pathname = new URL(request.url, 'http://localhost').pathname; }
  catch { response.writeHead(400).end(); return; }
  const file = path.resolve(root, `.${pathname}`);
  if (file !== root && !file.startsWith(`${root}${path.sep}`)) {
    response.writeHead(403).end();
    return;
  }
  fs.stat(file, (error, stats) => {
    const target = !error && stats.isFile() ? file : (path.extname(pathname) ? null : index);
    if (!target) { response.writeHead(404).end(); return; }
    response.writeHead(200, {
      'Content-Type': types[path.extname(target).toLowerCase()] || 'application/octet-stream',
      'X-Content-Type-Options': 'nosniff'
    });
    if (request.method === 'HEAD') response.end();
    else fs.createReadStream(target).pipe(response);
  });
}).listen(4173, '127.0.0.1');
'@
$staticServerPath = Join-Path $resolvedInstallRoot 'frontend-server.cjs'
Write-Utf8File -Path $staticServerPath -Content $staticServer

$script:Nssm = Find-Nssm
if (-not $script:Nssm) { throw 'NSSM was installed but nssm.exe could not be located.' }
$java = Join-Path $javaHome 'bin\java.exe'
$backendJar = Join-Path $backendDirectory 'pharmacy-backend-1.0.0.jar'
Configure-NssmService -Name 'PharmaOneBackend' -Executable $java `
    -Arguments "-jar `"$backendJar`"" -WorkingDirectory $backendDirectory `
    -LogPrefix (Join-Path $script:LogDirectory 'backend')
Configure-NssmService -Name 'PharmaOneFrontend' -Executable $node `
    -Arguments "`"$staticServerPath`"" -WorkingDirectory $resolvedInstallRoot `
    -LogPrefix (Join-Path $script:LogDirectory 'frontend')

if ($firstInstall) {
    Start-Service -Name 'PharmaOneBackend'
    Wait-ForBackendLogin -Username $adminUsername -Password $adminPassword
    $configPath = Join-Path $backendDirectory 'application-local.properties'
    $remainingLines = @(Get-Content -LiteralPath $configPath -Encoding UTF8 |
        Where-Object { $_ -notmatch '^app\.default-users\[0\]\.' })
    Write-Utf8File -Path $configPath -Content (($remainingLines -join "`r`n") + "`r`n")
    Restart-Service -Name 'PharmaOneBackend'
    Wait-ForBackendLogin -Username $adminUsername -Password $adminPassword
    Start-Service -Name 'PharmaOneFrontend'
    Wait-ForFrontend
    Write-Host ''
    Write-Host 'Deployment complete.'
    Write-Host 'Open: http://127.0.0.1:4173'
    Write-Host "Initial Admin username: $adminUsername"
    Write-Host "Initial Admin password (change after sign-in): $adminPassword"
    Write-Host 'MongoDB administrator username: pharmaone_admin'
    Write-Host 'Use the MongoDB administrator password you entered during setup; it is not saved by this script.'
    Write-Host "Logs: $script:LogDirectory"
}
else {
    Restart-Service -Name 'PharmaOneBackend'
    Restart-Service -Name 'PharmaOneFrontend'
    Wait-ForFrontend
    Write-Host 'PharmaOne application updated and restarted.'
    Write-Host 'Open: http://127.0.0.1:4173'
    Write-Host "Logs: $script:LogDirectory"
}

Write-Warning 'This deployment binds to localhost and uses HTTP. It is for a single Windows PC only, not LAN or internet access. Follow DEPLOYMENT.md for an IIS/TLS production deployment before entering live pharmacy data.'
