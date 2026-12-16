param(
    [Parameter(Mandatory)][string]$InstallerPath,
    [Parameter(Mandatory)][string]$ExpectedRevision,
    [Parameter(Mandatory)][string]$ResultDirectory
)
$ErrorActionPreference = 'Stop'
if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_OS -ne 'Windows') { throw 'Installer lifecycle testing is restricted to a disposable Windows runner' }
if (Get-NetTCPConnection -State Listen -LocalPort 18080 -ErrorAction SilentlyContinue) { throw 'Required test port 18080 is already occupied' }
$root = Join-Path $env:RUNNER_TEMP ('aluminum-desktop-smoke-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $root -Force | Out-Null
New-Item -ItemType Directory -Path $ResultDirectory -Force | Out-Null
$installDirectory = Join-Path $root 'installed'
$app = $null; $backendProcessId = $null
Add-Type @'
using System;
using System.Text;
using System.Runtime.InteropServices;
public static class DesktopSmokeWindow {
  public delegate bool Callback(IntPtr h, IntPtr l);
  [DllImport("user32.dll")] static extern bool EnumWindows(Callback cb, IntPtr data);
  [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll", CharSet=CharSet.Unicode)] static extern int GetWindowText(IntPtr h, StringBuilder text, int max);
  [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr h, uint message, IntPtr w, IntPtr l);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int command);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  public static IntPtr Find(uint id) {
    IntPtr found=IntPtr.Zero;
    EnumWindows((h,l)=> { uint pid; GetWindowThreadProcessId(h,out pid); var text=new StringBuilder(512); GetWindowText(h,text,512);
      if(pid==id && text.ToString().Contains("Quản lý hàng hóa nhôm")) { found=h; return false; } return true; },IntPtr.Zero);
    return found;
  }
}
'@
try {
    Write-Host 'Installing NSIS candidate in the disposable directory...'
    $installation = Start-Process -FilePath $InstallerPath -ArgumentList @('/S',('/D='+$installDirectory)) -WindowStyle Hidden -PassThru
    if (-not $installation.WaitForExit(180000)) { throw 'NSIS installer exceeded its time limit' }
    if ($installation.ExitCode -ne 0) { throw "NSIS install failed: $($installation.ExitCode)" }
    $executables = @(Get-ChildItem -LiteralPath $installDirectory -Filter '*.exe' | Where-Object { $_.Name -notmatch '(?i)uninstall|webview' })
    if ($executables.Count -ne 1) { throw 'Expected exactly one installed desktop executable' }
    $executable = $executables[0].FullName
    $installedJar = Get-ChildItem -LiteralPath $installDirectory -Filter 'aluminum-manager.jar' -Recurse | Select-Object -First 1
    if (!$installedJar) { throw 'Installed backend JAR is missing' }
    $jarArchive = [IO.Compression.ZipFile]::OpenRead($installedJar.FullName)
    try {
        $expectedSchema = ($jarArchive.Entries |
            ForEach-Object { if ($_.FullName -match '^BOOT-INF/classes/db/sqlite/V(\d+)__.+\.sql$') { [int]$Matches[1] } } |
            Measure-Object -Maximum).Maximum
    } finally { $jarArchive.Dispose() }
    if (!$expectedSchema) { throw 'Expected SQLite schema version could not be determined from installed JAR' }
    Write-Host 'Installed executable and backend JAR found; launching SQLite desktop app...'
    $env:APPDATA = Join-Path $root 'profile/Roaming'
    $env:LOCALAPPDATA = Join-Path $root 'profile/Local'
    $env:WEBVIEW2_USER_DATA_FOLDER = Join-Path $root 'webview'
    $env:ALUMINUM_BACKUP_SCHEDULED_ENABLED = 'false'
    Remove-Item Env:ALUMINUM_API_PORT -ErrorAction SilentlyContinue
    Remove-Item Env:ALUMINUM_DEV_BOOTSTRAP_PASSWORD -ErrorAction SilentlyContinue
    $app = Start-Process -FilePath $executable -WindowStyle Hidden -PassThru
    Write-Host 'Launched installed app; waiting for its owned SQLite backend...'
    $ready = $null
    for ($i=0; $i -lt 120; $i++) {
        if ($app.HasExited) { throw 'Packaged desktop exited before becoming ready' }
        try { $ready = Invoke-RestMethod 'http://127.0.0.1:18080/api/v1/system/ready' -TimeoutSec 2; if ($ready.data.database -eq 'UP') { break } } catch {}
        Start-Sleep -Seconds 1
    }
    if ($ready.data.application -ne 'aluminum-manager' -or $ready.data.databaseEngine -ne 'sqlite' -or
        $ready.data.databaseName -ne 'aluminum_app_sqlite' -or $ready.data.schemaVersion -ne [string]$expectedSchema -or
        -not $ready.data.revision.StartsWith($ExpectedRevision.Substring(0,12))) { throw 'Installed SQLite backend identity/schema/revision did not match the artifact' }
    $backendProcessId = (Get-NetTCPConnection -State Listen -LocalPort 18080).OwningProcess | Select-Object -First 1
    $window = [DesktopSmokeWindow]::Find($app.Id)
    if ($window -eq [IntPtr]::Zero) { throw 'Packaged native window was not created' }
    Write-Host 'Backend identity/schema verified; inspecting the packaged window...'
    [DesktopSmokeWindow]::ShowWindow($window,5) | Out-Null
    [DesktopSmokeWindow]::SetForegroundWindow($window) | Out-Null
    Start-Sleep -Seconds 2
    & powershell.exe -NoProfile -File (Join-Path $PSScriptRoot 'check-desktop-ui.ps1') -WindowHandle $window.ToInt64() -ScreenshotPath (Join-Path $ResultDirectory 'packaged-first-run.png')
    if ($LASTEXITCODE -ne 0) { throw 'Packaged WebView did not render the first-run password screen' }
    $authUrl = 'http://127.0.0.1:18080/api/v1/auth'
    $initial = Invoke-RestMethod "$authUrl/first-run"
    if (Compare-Object -ReferenceObject @('admin','phanphoi','xuong') -DifferenceObject @($initial.data.pendingAccounts)) {
        throw 'Fresh SQLite profile did not require setup for all three accounts'
    }
    $password = [guid]::NewGuid().ToString('N')
    $setup = Invoke-RestMethod "$authUrl/first-run-password" -Method Post -ContentType 'application/json' -Body (@{
        username='admin'; newPassword=$password; applyToAllPending=$true
    } | ConvertTo-Json)
    if ($setup.data.role -ne 'ADMIN' -or $setup.data.mustChangePassword -ne $false -or -not $setup.data.token) {
        throw 'Packaged first-run setup did not authenticate the admin with the new password'
    }
    $configured = Invoke-RestMethod "$authUrl/first-run"
    if (@($configured.data.pendingAccounts).Count -ne 0) { throw 'Packaged first-run setup left accounts pending' }
    $login = Invoke-RestMethod "$authUrl/login" -Method Post -ContentType 'application/json' -Body (@{
        username='admin'; password=$password
    } | ConvertTo-Json)
    if ($login.data.role -ne 'ADMIN' -or $login.data.mustChangePassword -ne $false -or -not $login.data.token) {
        throw 'Packaged login with the configured password failed'
    }
    Write-Host 'First-run authentication verified; closing the desktop window...'
    [DesktopSmokeWindow]::PostMessage($window,0x0010,[IntPtr]::Zero,[IntPtr]::Zero) | Out-Null
    if (-not $app.WaitForExit(30000)) { throw 'Packaged app did not close' }
    for ($i=0; $i -lt 30; $i++) {
        if (-not (Get-NetTCPConnection -State Listen -LocalPort 18080 -ErrorAction SilentlyContinue)) { break }
        Start-Sleep -Seconds 1
    }
    if (Get-NetTCPConnection -State Listen -LocalPort 18080 -ErrorAction SilentlyContinue) { throw 'Owned backend remained alive after closing the desktop' }
    $uninstaller = Get-ChildItem -LiteralPath $installDirectory -Filter '*uninstall*.exe' | Select-Object -First 1
    if (-not $uninstaller) { throw 'Installed uninstaller is missing' }
    Write-Host 'Owned backend stopped; uninstalling candidate...'
    $uninstall = Start-Process -FilePath $uninstaller.FullName -ArgumentList '/S' -WindowStyle Hidden -PassThru
    if (-not $uninstall.WaitForExit(120000)) { throw 'NSIS uninstaller exceeded its time limit' }
    if ($uninstall.ExitCode -ne 0) { throw 'NSIS uninstall failed' }
    for ($i=0; $i -lt 30 -and (Test-Path -LiteralPath $executable); $i++) { Start-Sleep -Seconds 1 }
    if (Test-Path -LiteralPath $executable) { throw 'Uninstall left the application executable behind' }
    @{ installed=$true; backendReady=$true; databaseEngine=$ready.data.databaseEngine; schema=$ready.data.schemaVersion; revision=$ready.data.revision;
       nativeWindow=$true; firstRunScreenRendered=$true; firstRunSetup=$true; login=$true; backendStoppedWithApp=$true; uninstalled=$true } |
        ConvertTo-Json | Set-Content (Join-Path $ResultDirectory 'summary.json')
    Write-Host 'PASS: SQLite installer, packaged backend, WebView password setup, login, shutdown and uninstall.'
} finally {
    if ($app -and -not $app.HasExited) { Stop-Process -Id $app.Id -Force -ErrorAction SilentlyContinue }
    if ($backendProcessId) { Stop-Process -Id $backendProcessId -Force -ErrorAction SilentlyContinue }
    $backendLog = Join-Path $root 'profile/Roaming/AluminumManagerSqlite/AluminumManager/backend.log'
    if (Test-Path -LiteralPath $backendLog) { Copy-Item -LiteralPath $backendLog -Destination (Join-Path $ResultDirectory 'backend.log') }
}
exit 0
