param(
    [string]$DatabasePath,
    [string]$ProfilePath = (Join-Path $PSScriptRoot '../backend/target/windows-web-r2-profile')
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot

function Assert-PortAvailable([int]$Port) {
    $socket = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, $Port)
    try {
        $socket.Start()
    } catch [System.Net.Sockets.SocketException] {
        throw "Không thể mở cổng $Port. Kiểm tra dịch vụ đang chạy."
    } finally {
        $socket.Stop()
    }
}

function Start-WebFrontend([int]$Port) {
    Remove-Item Env:VITE_API_BASE_URL -ErrorAction SilentlyContinue
    Set-Location (Join-Path $root 'frontend')
    & npm.cmd run dev -- --port $Port
    exit $LASTEXITCODE
}

function Start-SharedDesktop {
    $dataDir = Join-Path $env:APPDATA 'AluminumManagerSqlite\AluminumManager'
    $selection = Join-Path $dataDir 'active-recovery.json'
    $expected = 'aluminum_app_sqlite'
    if (Test-Path -LiteralPath $selection) {
        $profile = Get-Content -LiteralPath $selection -Encoding UTF8 -Raw | ConvertFrom-Json
        if ($null -ne $profile) {
            $profileFile = $profile.profilePath -replace '^\\\\\?\\([A-Za-z]:\\)', '$1'
            $recovery = Get-Content -LiteralPath $profileFile -Encoding UTF8 -Raw | ConvertFrom-Json
            if (!$recovery.verified -or !$recovery.databaseName) { throw 'Hồ sơ phục hồi chưa được xác minh.' }
            $expected = $recovery.databaseName
        }
    }

    $api = 'http://127.0.0.1:18080'
    if (!(Get-Process -Name 'aluminum-manager' -ErrorAction SilentlyContinue) -and
        !(Get-NetTCPConnection -State Listen -LocalPort 18080 -ErrorAction SilentlyContinue)) {
        $keys = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*',
                'HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*'
        $app = Get-ItemProperty -Path $keys -ErrorAction SilentlyContinue |
            Where-Object { $_.DisplayName -eq 'Aluminum Manager' -and $_.InstallLocation } |
            Select-Object -First 1
        if (!$app) { throw 'Hãy mở ứng dụng Aluminum Manager trước khi chạy web.' }
        $exe = Join-Path $app.InstallLocation.Trim('"') 'aluminum-manager.exe'
        Start-Process -FilePath $exe -WorkingDirectory (Split-Path -Parent $exe)
    }
    $deadline = (Get-Date).AddSeconds(90)
    do {
        try {
            $result = Invoke-RestMethod "$api/api/v1/system/ready" -TimeoutSec 3
        } catch {
            Start-Sleep -Milliseconds 500
            continue
        }
        $ready = $result.data
        if ($result.success -and $ready.application -eq 'aluminum-manager' -and
            $ready.status -eq 'UP' -and $ready.database -eq 'UP' -and
            $ready.databaseEngine -eq 'sqlite' -and $ready.databaseName -eq $expected) {
            Write-Host "Database chung với desktop: $expected"
            return
        }
        throw "Backend cổng 18080 không khớp hồ sơ desktop $expected. Đã dừng mở web."
    } while ((Get-Date) -lt $deadline)
    throw 'Chưa kết nối được ứng dụng desktop. Kiểm tra cửa sổ Aluminum Manager.'
}

if (!$DatabasePath) {
    if ($PSBoundParameters.ContainsKey('ProfilePath')) { throw 'Chỉ dùng ProfilePath với DatabasePath khi kiểm thử.' }
    Start-SharedDesktop
    Assert-PortAvailable 15001
    $env:ALUMINUM_WEB_API_TARGET = 'http://127.0.0.1:18080'
    Start-WebFrontend 15001
}

Write-Host 'Chế độ kiểm thử với database riêng trên cổng 15000.'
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
Assert-PortAvailable 18081
Assert-PortAvailable 15000
$env:ALUMINUM_API_PORT = '18081'
$frontendPort = 15000
$env:ALUMINUM_WEB_ORIGIN = "http://127.0.0.1:$frontendPort"
$env:ALUMINUM_WEB_API_TARGET = "http://127.0.0.1:$env:ALUMINUM_API_PORT"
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
Start-WebFrontend $frontendPort
