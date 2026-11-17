param(
    [switch]$KeepLegacyWireGuardApp
)

$ErrorActionPreference = 'Stop'

$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = [Security.Principal.WindowsPrincipal]$identity
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Please run switch-to-standalone.ps1 from an Administrator PowerShell prompt.'
}

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$standaloneExe = Join-Path $repoRoot 'desktop\bin\AntigravityRemote.exe'
$winswExe = Join-Path $repoRoot 'desktop\winsw\AgyServer-service.exe'
$wgExe = 'C:\Program Files\WireGuard\wireguard.exe'
$wgSvcName = 'WireGuardTunnel$desktop-wg0'

if (-not (Test-Path $standaloneExe)) {
    throw "Missing standalone executable: $standaloneExe"
}

Write-Host '[1/4] Stopping and removing legacy AgyServer Windows service...'
$agySvc = Get-Service -Name 'AgyServer' -ErrorAction SilentlyContinue
if ($agySvc) {
    if ($agySvc.Status -ne 'Stopped') {
        Stop-Service -Name 'AgyServer' -Force -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 2
    }
    if (Test-Path $winswExe) {
        & $winswExe uninstall | Out-Null
    } else {
        sc.exe delete AgyServer | Out-Null
    }
    Write-Host '[OK] Legacy AgyServer service removed.'
} else {
    Write-Host '[SKIP] Legacy AgyServer service not installed.'
}

Write-Host '[2/4] Stopping and removing legacy WireGuard tunnel service...'
$wgSvc = Get-Service -Name $wgSvcName -ErrorAction SilentlyContinue
if ($wgSvc) {
    if ($wgSvc.Status -ne 'Stopped') {
        Stop-Service -Name $wgSvcName -Force -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 2
    }
    if (Test-Path $wgExe) {
        & $wgExe /uninstalltunnelservice desktop-wg0 | Out-Null
    } else {
        sc.exe delete $wgSvcName | Out-Null
    }
    Write-Host '[OK] Legacy WireGuardTunnel$desktop-wg0 removed.'
} else {
    Write-Host '[SKIP] Legacy WireGuardTunnel$desktop-wg0 not installed.'
}

Write-Host '[3/4] Removing legacy TCP 8765 inbound firewall rule...'
Get-NetFirewallRule -DisplayName 'Antigravity-Remote-WG-Only' -ErrorAction SilentlyContinue |
    Remove-NetFirewallRule -ErrorAction SilentlyContinue
Write-Host '[OK] Inbound port 8765 firewall exception cleaned (no longer needed in userspace netstack mode).'

if (-not $KeepLegacyWireGuardApp) {
    Write-Host '[INFO] Official WireGuard desktop app (if installed) is left untouched; you may keep or uninstall it in Windows Apps.'
}

Write-Host '[4/4] Launching standalone AntigravityRemote.exe (no admin privileges required)...'
Start-Process -FilePath $standaloneExe
Write-Host '[DONE] AntigravityRemote.exe is running in the system tray.'
