param(
    [string]$TargetUserProfile = $env:USERPROFILE,
    [string]$TargetLocalAppData = $env:LOCALAPPDATA,
    [string]$AgyHome = (Join-Path $env:USERPROFILE '.agy-remote'),
    [string]$LogFile = ''
)

$ErrorActionPreference = 'Stop'

$transcriptStarted = $false
if (-not [string]::IsNullOrWhiteSpace($LogFile)) {
    $logDir = Split-Path -Parent $LogFile
    if (-not [string]::IsNullOrWhiteSpace($logDir) -and -not (Test-Path $logDir)) {
        New-Item -ItemType Directory -Path $logDir -Force | Out-Null
    }
    Start-Transcript -Path $LogFile -Force | Out-Null
    $transcriptStarted = $true
}

try {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = [Security.Principal.WindowsPrincipal]$identity
    if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw 'Please run activate-all-admin.ps1 from an Administrator PowerShell prompt.'
    }

    $repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
    $msiPath = Join-Path $repoRoot 'desktop\bundle\wireguard-amd64.msi'
    $wgConfPath = Join-Path $repoRoot 'desktop\bundle\desktop-wg0.conf'
    $wgExe = 'C:\Program Files\WireGuard\wireguard.exe'
    $wgCli = 'C:\Program Files\WireGuard\wg.exe'
    $installServiceScript = Join-Path $PSScriptRoot 'install-service.ps1'

    if (-not (Test-Path $wgConfPath)) {
        throw "Missing WireGuard config: $wgConfPath"
    }
    if (-not (Test-Path $installServiceScript)) {
        throw "Missing install-service.ps1: $installServiceScript"
    }

    Write-Host '[1/4] Checking WireGuard installation...'
    if (-not (Test-Path $wgExe)) {
        if (-not (Test-Path $msiPath)) {
            throw "Missing WireGuard MSI installer: $msiPath"
        }
        Write-Host "Installing WireGuard silently from $msiPath ..."
        $msiProc = Start-Process -FilePath 'msiexec.exe' -ArgumentList @('/i', "`"$msiPath`"", 'DO_NOT_OPEN_GUI=1', '/qn', '/norestart') -Wait -PassThru
        if ($msiProc.ExitCode -ne 0 -and $msiProc.ExitCode -ne 3010) {
            throw "WireGuard MSI install failed with exit code $($msiProc.ExitCode)"
        }
        if (-not (Test-Path $wgExe)) {
            throw "WireGuard executable not found at $wgExe after MSI install."
        }
        Write-Host "[OK] WireGuard installed (msiexec exit code $($msiProc.ExitCode))."
    } else {
        Write-Host "[OK] WireGuard already installed at $wgExe"
    }

    Write-Host '[2/4] Configuring WireGuard tunnel service desktop-wg0...'
    $wgSvcName = 'WireGuardTunnel$desktop-wg0'
    $existingAgySvc = Get-Service -Name 'AgyServer' -ErrorAction SilentlyContinue
    if ($existingAgySvc -and $existingAgySvc.Status -ne 'Stopped') {
        Stop-Service -Name 'AgyServer' -Force -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 2
    }
    $existingWgSvc = Get-Service -Name $wgSvcName -ErrorAction SilentlyContinue
    if ($existingWgSvc) {
        if ($existingWgSvc.Status -ne 'Stopped') {
            Stop-Service -Name $wgSvcName -Force -ErrorAction SilentlyContinue
            Start-Sleep -Seconds 2
        }
        $wgUninst = Start-Process -FilePath $wgExe -ArgumentList @('/uninstalltunnelservice', 'desktop-wg0') -Wait -PassThru
        if ($wgUninst.ExitCode -ne 0) {
            throw "Failed to uninstall existing WireGuard tunnel service (exit code $($wgUninst.ExitCode))"
        }
        Start-Sleep -Seconds 2
    }

    $wgInst = Start-Process -FilePath $wgExe -ArgumentList @('/installtunnelservice', "`"$wgConfPath`"") -Wait -PassThru
    if ($wgInst.ExitCode -ne 0) {
        throw "Failed to install WireGuard tunnel service from $wgConfPath (exit code $($wgInst.ExitCode))"
    }

    $wgReady = $false
    for ($i = 0; $i -lt 15; $i++) {
        $svc = Get-Service -Name $wgSvcName -ErrorAction SilentlyContinue
        $ip = Get-NetIPAddress -IPAddress '10.8.0.2' -ErrorAction SilentlyContinue
        if ($svc -and $svc.Status -eq 'Running' -and $ip) {
            $wgReady = $true
            break
        }
        Start-Sleep -Seconds 1
    }
    if (-not $wgReady) {
        throw 'Timed out waiting for WireGuardTunnel$desktop-wg0 Running state and 10.8.0.2 interface IP.'
    }
    Write-Host '[OK] WireGuardTunnel$desktop-wg0 is Running with IP 10.8.0.2'

    Write-Host '[3/4] Installing firewall rule and AgyServer Windows service...'
    & $installServiceScript `
        -TargetUserProfile $TargetUserProfile `
        -TargetLocalAppData $TargetLocalAppData `
        -AgyHome $AgyHome

    Write-Host '[4/4] Waiting for agy-server listener on 10.8.0.2:8765...'
    $listenReady = $false
    for ($i = 0; $i -lt 15; $i++) {
        $conn = Get-NetTCPConnection -LocalAddress '10.8.0.2' -LocalPort 8765 -State Listen -ErrorAction SilentlyContinue
        if ($conn) {
            $listenReady = $true
            break
        }
        Start-Sleep -Seconds 1
    }
    if (-not $listenReady) {
        throw 'Timed out waiting for TCP listener on 10.8.0.2:8765.'
    }

    if (Test-Path $wgCli) {
        Write-Host '=== WireGuard Status ==='
        & $wgCli show
    }

    Write-Host '=== Windows Services ==='
    Get-Service -Name $wgSvcName, 'AgyServer' | Format-Table Name, Status, StartType -AutoSize | Out-String | Write-Host
}
catch {
    Write-Error $_
    throw
}
finally {
    if ($transcriptStarted) {
        Stop-Transcript -ErrorAction SilentlyContinue | Out-Null
    }
}
