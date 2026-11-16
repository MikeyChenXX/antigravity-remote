param(
    [string]$WorkspaceRoot = 'D:\Workspaces',
    [string]$Password = '',
    [switch]$Force
)

$ErrorActionPreference = 'Stop'

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$agyExe = Join-Path $repoRoot 'desktop\bin\agy-server.exe'
$cfgTemplatePath = Join-Path $repoRoot 'desktop\config\config.json.template'

if (-not (Test-Path $agyExe)) {
    throw "Missing custom binary: $agyExe"
}
if (-not (Test-Path $cfgTemplatePath)) {
    throw "Missing template: $cfgTemplatePath"
}

if (-not (Test-Path $WorkspaceRoot)) {
    New-Item -ItemType Directory -Path $WorkspaceRoot -Force | Out-Null
    Write-Host "[OK] Created workspace root: $WorkspaceRoot"
}

$agyHome = Join-Path $env:USERPROFILE '.agy-remote'
if (-not (Test-Path $agyHome)) {
    New-Item -ItemType Directory -Path $agyHome -Force | Out-Null
}
icacls $agyHome /inheritance:r /grant:r "*S-1-5-18:(OI)(CI)(F)" "*S-1-5-32-544:(OI)(CI)(F)" "$($env:USERNAME):(OI)(CI)(F)" | Out-Null

$targetCfgPath = Join-Path $agyHome 'config.json'
if ((Test-Path $targetCfgPath) -and -not $Force) {
    Write-Host "[SKIP] $targetCfgPath already exists (pass -Force to overwrite)."
} else {
    $cfgObj = Get-Content $cfgTemplatePath -Raw | ConvertFrom-Json
    $cfgObj.workspace_root = $WorkspaceRoot
    $jsonOut = ($cfgObj | ConvertTo-Json -Depth 5) + "`n"
    $utf8NoBom = [System.Text.UTF8Encoding]::new($false)
    [IO.File]::WriteAllText($targetCfgPath, $jsonOut, $utf8NoBom)
    icacls $targetCfgPath /inheritance:r /grant:r "*S-1-5-18:(F)" "*S-1-5-32-544:(F)" "$($env:USERNAME):(R,W)" | Out-Null
    Write-Host "[OK] Wrote $targetCfgPath (bind 10.8.0.2:8765, workspace_root=$WorkspaceRoot)"
}

$geminiCfgPath = Join-Path $env:USERPROFILE '.gemini\config\config.json'
if (Test-Path $geminiCfgPath) {
    $utf8NoBom = [System.Text.UTF8Encoding]::new($false)
    $rawGemini = [IO.File]::ReadAllText($geminiCfgPath, $utf8NoBom)
    $gObj = $rawGemini | ConvertFrom-Json
    if ($null -eq $gObj.userSettings) {
        $gObj | Add-Member -NotePropertyName 'userSettings' -NotePropertyValue ([pscustomobject]@{})
    }
    if ($gObj.userSettings.remoteControlEnabled -ne $false) {
        if ($null -eq $gObj.userSettings.PSObject.Properties['remoteControlEnabled']) {
            $gObj.userSettings | Add-Member -NotePropertyName 'remoteControlEnabled' -NotePropertyValue $false
        } else {
            $gObj.userSettings.remoteControlEnabled = $false
        }
        $updatedGemini = ($gObj | ConvertTo-Json -Depth 20) + "`n"
        [IO.File]::WriteAllText($geminiCfgPath, $updatedGemini, $utf8NoBom)
        Write-Host "[OK] Set userSettings.remoteControlEnabled = false in $geminiCfgPath"
    } else {
        Write-Host "[OK] Official Google remoteControlEnabled is already false."
    }
} else {
    Write-Host "[INFO] $geminiCfgPath not found yet; agy-server will disable remoteControlEnabled when created."
}

$credsPath = Join-Path $agyHome 'credentials.json'
if (-not (Test-Path $credsPath) -or $Password -ne '' -or $Force) {
    $generated = $false
    if ($Password -eq '') {
        $chars = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*-_'
        $bytes = New-Object byte[] 24
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        $rng.GetBytes($bytes)
        $rng.Dispose()
        $Password = -join ($bytes | ForEach-Object { $chars[$_ % $chars.Length] })
        $generated = $true
    }
    $env:AGY_HOME = $agyHome
    $Password | & $agyExe passwd --stdin
    if ($LASTEXITCODE -ne 0) {
        throw "agy-server passwd failed with exit code $LASTEXITCODE"
    }
    if ($generated) {
        Write-Host ""
        Write-Host "=== GENERATED ACCESS PASSWORD (save to your password manager, shown once) ===" -ForegroundColor Yellow
        Write-Host $Password -ForegroundColor Green
        Write-Host "============================================================================" -ForegroundColor Yellow
    }
} else {
    Write-Host "[SKIP] $credsPath already exists (pass -Password or -Force to rotate)."
}

Write-Host ""
Write-Host "Next steps:"
Write-Host "1. Import desktop-wg0.conf into WireGuard Windows client and activate the tunnel (10.8.0.2)."
Write-Host "2. Run install-service.ps1 in an elevated PowerShell prompt to register AgyServer service and firewall rule."
