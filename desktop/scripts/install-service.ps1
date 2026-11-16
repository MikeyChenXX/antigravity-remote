param(
    [string]$TargetUserProfile = $env:USERPROFILE,
    [string]$TargetLocalAppData = $env:LOCALAPPDATA,
    [string]$AgyHome = (Join-Path $env:USERPROFILE '.agy-remote')
)

$ErrorActionPreference = 'Stop'

$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = [Security.Principal.WindowsPrincipal]$identity
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw "Please run install-service.ps1 from an Administrator PowerShell prompt."
}

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$agyExe = Join-Path $repoRoot 'desktop\bin\agy-server.exe'
$winswDir = Join-Path $repoRoot 'desktop\winsw'
$winswTemplate = Join-Path $winswDir 'AgyServer.xml'
$winswExe = Join-Path $winswDir 'AgyServer-service.exe'
$winswXml = Join-Path $winswDir 'AgyServer-service.xml'
$winswLogs = Join-Path $winswDir 'logs'

if (-not (Test-Path $agyExe)) {
    throw "Missing custom binary: $agyExe"
}
if (-not (Test-Path $winswTemplate)) {
    throw "Missing WinSW template: $winswTemplate"
}

if (-not (Test-Path $winswLogs)) {
    New-Item -ItemType Directory -Path $winswLogs -Force | Out-Null
}

if (-not (Test-Path $winswExe)) {
    $winswUrl = 'https://github.com/winsw/winsw/releases/download/v2.12.0/WinSW-x64.exe'
    Write-Host "Downloading WinSW-x64.exe (v2.12.0) to $winswExe ..."
    $proxyOk = $false
    try {
        $tcp = New-Object System.Net.Sockets.TcpClient
        $tcp.Connect('127.0.0.1', 7899)
        $tcp.Close()
        $proxyOk = $true
    } catch {}

    if ($proxyOk) {
        curl.exe -fsSL -x socks5h://127.0.0.1:7899 -o $winswExe $winswUrl
    } else {
        curl.exe -fsSL -o $winswExe $winswUrl
    }
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $winswExe)) {
        throw "Failed to download WinSW-x64.exe from $winswUrl"
    }
    Unblock-File -Path $winswExe -ErrorAction SilentlyContinue
}

$utf8NoBom = [System.Text.UTF8Encoding]::new($false)
$xmlRaw = [IO.File]::ReadAllText($winswTemplate, $utf8NoBom)
$xmlRendered = $xmlRaw.Replace('__USERPROFILE__', $TargetUserProfile).Replace('__LOCALAPPDATA__', $TargetLocalAppData).Replace('__AGY_HOME__', $AgyHome)
[IO.File]::WriteAllText($winswXml, $xmlRendered, $utf8NoBom)
Write-Host "[OK] Rendered $winswXml"

$existingSvc = Get-Service -Name 'AgyServer' -ErrorAction SilentlyContinue
if ($existingSvc) {
    Write-Host "Stopping and removing existing AgyServer service..."
    if ($existingSvc.Status -ne 'Stopped') {
        Stop-Service -Name 'AgyServer' -Force -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 2
    }
    & $winswExe uninstall | Out-Null
    Start-Sleep -Seconds 1
}

Write-Host "Installing AgyServer Windows service..."
& $winswExe install
if ($LASTEXITCODE -ne 0) {
    throw "WinSW install failed with exit code $LASTEXITCODE"
}

$ruleName = 'Antigravity-Remote-WG-Only'
Get-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue | Remove-NetFirewallRule -ErrorAction SilentlyContinue
New-NetFirewallRule `
    -DisplayName $ruleName `
    -Direction Inbound `
    -Action Allow `
    -Protocol TCP `
    -LocalPort 8765 `
    -RemoteAddress '10.8.0.1' `
    -Profile Any `
    -Description 'Allow Antigravity agy-server traffic only from ECS WireGuard gateway 10.8.0.1' | Out-Null
Write-Host "[OK] Firewall rule '$ruleName' allows TCP 8765 only from 10.8.0.1"

Write-Host "Starting AgyServer service..."
& $winswExe start
if ($LASTEXITCODE -ne 0) {
    throw "WinSW start failed with exit code $LASTEXITCODE"
}

Get-Service -Name 'AgyServer' | Format-Table Name, Status, StartType -AutoSize
