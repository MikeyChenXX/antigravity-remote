$ErrorActionPreference = 'Stop'

$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = [Security.Principal.WindowsPrincipal]$identity
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw "Please run emergency-stop.ps1 from an Administrator PowerShell prompt."
}

Write-Host "[1/3] Stopping AgyServer service and processes..."
$svc = Get-Service -Name 'AgyServer' -ErrorAction SilentlyContinue
if ($svc -and $svc.Status -ne 'Stopped') {
    Stop-Service -Name 'AgyServer' -Force -ErrorAction SilentlyContinue
}
Get-Process -Name 'agy-server' -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue

Write-Host "[2/3] Stopping WireGuard tunnel service(s)..."
Get-Service -Name 'WireGuardTunnel$*' -ErrorAction SilentlyContinue | ForEach-Object {
    if ($_.Status -ne 'Stopped') {
        Stop-Service -Name $_.Name -Force -ErrorAction SilentlyContinue
        Write-Host "  Stopped $($_.Name)"
    }
}

Write-Host "[3/3] Disabling firewall rule Antigravity-Remote-WG-Only..."
Disable-NetFirewallRule -DisplayName 'Antigravity-Remote-WG-Only' -ErrorAction SilentlyContinue

Write-Host "[DONE] Remote access is completely shut down."
