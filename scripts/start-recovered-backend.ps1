[CmdletBinding(SupportsShouldProcess)]
param(
    [Parameter(Mandatory)][string]$ProfilePath,
    [string]$JarPath = $(if (Test-Path (Join-Path $PSScriptRoot 'aluminum-manager.jar')) {
        Join-Path $PSScriptRoot 'aluminum-manager.jar'
    } else {
        Join-Path $PSScriptRoot '../backend/target/aluminum-manager-0.0.1-SNAPSHOT.jar'
    }),
    [ValidateRange(1024,65535)][int]$ApiPort = 8080,
    [switch]$EnableScheduledBackup
)
$ErrorActionPreference = 'Stop'
$profileFile = (Resolve-Path -LiteralPath $ProfilePath).Path
$profileDirectory = Split-Path $profileFile -Parent
$profile = Get-Content -LiteralPath $profileFile -Raw | ConvertFrom-Json
if ($profile.verified -ne $true -or $profile.databaseName -notmatch '^aluminum_restore_[a-f0-9]{12}$' -or
    (Split-Path $profileDirectory -Leaf) -ne $profile.databaseName) { throw 'Not a verified recovery profile' }
if (-not ($profile.jdbcUrl -is [string]) -or -not $profile.jdbcUrl.StartsWith('jdbc:sqlite:')) {
    throw 'Recovery URL must select a verified local SQLite database'
}
$sqliteTarget = $profile.jdbcUrl.Substring('jdbc:sqlite:'.Length)
if (-not [IO.Path]::IsPathRooted($sqliteTarget)) {
    throw 'Recovery SQLite path must be absolute'
}
$resolvedSqlite = (Resolve-Path -LiteralPath $sqliteTarget).Path
$expectedSqlite = Join-Path $profileDirectory ($profile.databaseName + '.sqlite')
if ($resolvedSqlite -ne $expectedSqlite) {
    throw 'Recovery SQLite file must belong to the verified profile directory'
}
$imageDirectory = (Resolve-Path -LiteralPath $profile.imageDirectory).Path
if ($imageDirectory -ne (Join-Path $profileDirectory 'image')) { throw 'Recovery images must belong to the verified profile' }
$jar = (Resolve-Path -LiteralPath $JarPath).Path
if (-not $PSCmdlet.ShouldProcess($profile.databaseName, "Run SQLite backend on port $ApiPort; keep the old database intact")) { return }
$probe = [Net.Sockets.TcpClient]::new()
try {
    try { $probe.Connect('127.0.0.1', $ApiPort) } catch [Net.Sockets.SocketException] {}
    if ($probe.Connected) { throw "Port $ApiPort is occupied. Close the existing application first; no process was stopped." }
} finally { $probe.Dispose() }
$variables = @('ALUMINUM_SQLITE_PATH','APPDATA','ALUMINUM_JWT_SECRET_FILE',
    'ALUMINUM_IMAGE_DIR','ALUMINUM_API_PORT','ALUMINUM_FIRST_RUN_CREDENTIAL_DIR','ALUMINUM_BACKUP_SCHEDULED_ENABLED','ALUMINUM_RESTORE_STAGING_DIR')
$previous = @{}
foreach ($name in $variables) { $previous[$name] = [Environment]::GetEnvironmentVariable($name, 'Process') }
try {
    $env:ALUMINUM_SQLITE_PATH = $resolvedSqlite
    $env:ALUMINUM_RESTORE_STAGING_DIR = Join-Path $env:APPDATA 'AluminumManagerSqlite/AluminumManager/restore-staging'
    $env:APPDATA = Join-Path $profileDirectory 'runtime'
    $env:ALUMINUM_JWT_SECRET_FILE = Join-Path $profileDirectory 'runtime/jwt.key'
    $env:ALUMINUM_IMAGE_DIR = $imageDirectory
    $env:ALUMINUM_API_PORT = [string]$ApiPort
    $env:ALUMINUM_FIRST_RUN_CREDENTIAL_DIR = Join-Path $profileDirectory 'runtime/credentials'
    $env:ALUMINUM_BACKUP_SCHEDULED_ENABLED = $EnableScheduledBackup.IsPresent.ToString().ToLowerInvariant()
    Write-Host "Starting $($profile.databaseName) (SQLite); old database and login accounts are unchanged."
    Write-Host "New installation login credentials: $env:ALUMINUM_FIRST_RUN_CREDENTIAL_DIR"
    Write-Host "Scheduled backup enabled: $env:ALUMINUM_BACKUP_SCHEDULED_ENABLED"
    & java -jar $jar
    if ($LASTEXITCODE -ne 0) { throw "Recovered backend stopped with exit code $LASTEXITCODE" }
} finally {
    foreach ($name in $variables) { [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process') }
}
