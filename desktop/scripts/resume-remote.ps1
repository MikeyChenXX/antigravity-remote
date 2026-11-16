$ErrorActionPreference = 'Stop'

$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = [Security.Principal.WindowsPrincipal]$identity
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw "Please run resume-remote.ps1 from an Administrator PowerShell prompt."
}

Write-Host "[1/3] Enabling firewall rule Antigravity-Remote-WG-Only..."
Enable-NetFirewallRule -DisplayName 'Antigravity-Remote-WG-Only' -ErrorAction SilentlyContinue

Write-Host "[2/3] Starting WireGuard tunnel service(s)..."
Get-Service -Name 'WireGuardTunnel$*' -ErrorAction SilentlyContinue | ForEach-Object {
    if ($_.Status -ne 'Running') {
        Start-Service -Name $_.Name
        Write-Host "  Started $($_.Name)"
    }
}

Start-Sleep -Seconds 2

Write-Host "[3/3] Starting AgyServer service..."
Start-Service -Name 'AgyServer'

Get-Service -Name 'AgyServer' | Format-Table Name, Status, StartType -AutoSize
