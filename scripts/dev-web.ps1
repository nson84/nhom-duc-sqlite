param(
    [Parameter(Mandatory = $true)]
    [string]$DatabasePath,
    [string]$ProfilePath = (Join-Path $PSScriptRoot '../backend/target/windows-web-r2-profile')
)

$ErrorActionPreference = 'Stop'

function Find-DevPort([int[]]$Ports, [string]$Service) {
    foreach ($port in $Ports) {
        $socket = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, $port)
        try {
            $socket.Start()
            return $port
        } catch [System.Net.Sockets.SocketException] {
            if ($_.Exception.SocketErrorCode -ne [System.Net.Sockets.SocketError]::AddressAlreadyInUse) { throw }
        } finally {
            $socket.Stop()
        }
    }
    throw "Cả hai cổng của $Service đang bận ($($Ports -join ', '))."
}

$root = Split-Path -Parent $PSScriptRoot
$env:ALUMINUM_SQLITE_PATH = (Resolve-Path -LiteralPath $DatabasePath).Path
$webProfile = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($ProfilePath)
$profileData = Join-Path $webProfile 'AluminumManager'
New-Item -ItemType Directory -Path $profileData -Force | Out-Null
$protectedFiles = Get-ChildItem -LiteralPath $profileData -Force -File |
    Where-Object Name -In ('r2-config.properties', 'backup-recovery-key.bin')
foreach ($protectedFile in $protectedFiles) {
    try {
        $file = [System.IO.File]::OpenRead($protectedFile.FullName)
        $file.Dispose()
    } catch {
        throw ('Không đọc được {0} trong hồ sơ web. Hãy chạy bằng tài khoản Windows đã cấu hình sao lưu.' -f $protectedFile.Name)
    }
}
$env:ALUMINUM_API_PORT = Find-DevPort @(18080, 18081) 'backend'
$frontendPort = Find-DevPort @(15000, 15001) 'frontend'
$env:ALUMINUM_WEB_ORIGIN = "http://127.0.0.1:$frontendPort"
$env:ALUMINUM_WEB_API_TARGET = "http://127.0.0.1:$env:ALUMINUM_API_PORT"
Remove-Item Env:VITE_API_BASE_URL -ErrorAction SilentlyContinue

$backendLog = Join-Path $root 'backend/target/dev-web.log'
New-Item -ItemType Directory -Path (Split-Path -Parent $backendLog) -Force | Out-Null
$originalAppData = $env:APPDATA
$originalLocalAppData = $env:LOCALAPPDATA
try {
    $env:APPDATA = $webProfile
    $env:LOCALAPPDATA = $webProfile
    $backend = Start-Process powershell.exe -PassThru -WindowStyle Hidden -WorkingDirectory $root -ArgumentList '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', 'scripts/dev-backend.ps1' -RedirectStandardOutput $backendLog -RedirectStandardError "$backendLog.err"
} finally {
    $env:APPDATA = $originalAppData
    $env:LOCALAPPDATA = $originalLocalAppData
}
$deadline = (Get-Date).AddSeconds(90)
do {
    if ($backend.HasExited) { throw "Backend đã thoát. Xem $backendLog." }
    try {
        $ready = (Invoke-RestMethod "$env:ALUMINUM_WEB_API_TARGET/api/v1/system/ready" -TimeoutSec 2).data
        if ($ready.application -eq 'aluminum-manager' -and $ready.database -eq 'UP') { break }
    } catch {}
    Start-Sleep -Milliseconds 500
} while ((Get-Date) -lt $deadline)

if ($ready.application -ne 'aluminum-manager' -or $ready.database -ne 'UP') {
    throw "Backend chưa sẵn sàng. Xem $backendLog."
}

Write-Host "Web: http://127.0.0.1:$frontendPort | Backend: $env:ALUMINUM_WEB_API_TARGET"
Set-Location (Join-Path $root 'frontend')
& npm.cmd run dev -- --port $frontendPort
exit $LASTEXITCODE
