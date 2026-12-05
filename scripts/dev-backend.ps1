$ErrorActionPreference = "Stop"
$selectedWebPort = $env:ALUMINUM_API_PORT
$selectedWebDatabase = $env:ALUMINUM_SQLITE_PATH
$localEnv = Join-Path $PSScriptRoot "dev-env.local.ps1"
if (Test-Path $localEnv) {
    . $localEnv
}
if ($env:ALUMINUM_WEB_API_TARGET) {
    $env:ALUMINUM_CORS_ALLOWED_ORIGINS = $env:ALUMINUM_WEB_ORIGIN
    $env:ALUMINUM_API_PORT = $selectedWebPort
    $env:ALUMINUM_SQLITE_PATH = $selectedWebDatabase
}
if (-not $env:ALUMINUM_IMAGE_DIR) {
    $env:ALUMINUM_IMAGE_DIR = Join-Path (Split-Path -Parent $PSScriptRoot) "image"
}
if (-not $env:ALUMINUM_DEV_BOOTSTRAP_PASSWORD) {
    $env:ALUMINUM_DEV_BOOTSTRAP_PASSWORD = "123456"
}
# Handoff uses the desktop's default SQLite configuration for rollback.
$env:ALUMINUM_DEV_HANDOFF = if (
    -not $env:ALUMINUM_SQLITE_PATH -and
    -not $env:SPRING_APPLICATION_JSON -and
    -not $env:ALUMINUM_JWT_SECRET -and -not $env:ALUMINUM_JWT_SECRET_FILE -and
    (-not $env:ALUMINUM_BIND_ADDRESS -or $env:ALUMINUM_BIND_ADDRESS -eq '127.0.0.1')
) { 'true' } else { 'false' }
Set-Location (Join-Path $PSScriptRoot "..\backend")
& .\mvnw.cmd spring-boot:run
