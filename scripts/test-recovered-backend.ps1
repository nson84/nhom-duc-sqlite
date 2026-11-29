$ErrorActionPreference = 'Stop'
$fixture = Join-Path ([IO.Path]::GetTempPath()) ('aluminum-recovery-test-' + [guid]::NewGuid().ToString('N'))
$database = 'aluminum_restore_012345abcdef'
$profileDirectory = Join-Path $fixture $database
$priorSqlitePath = $env:ALUMINUM_SQLITE_PATH
try {
    New-Item -ItemType Directory -Force -Path "$profileDirectory/image" | Out-Null
    $profilePath = Join-Path $profileDirectory 'verified-recovery.json'
    $sqliteFile = Join-Path $profileDirectory "$database.sqlite"
    Set-Content $sqliteFile 'fixture-sqlite'
    $outsideSqlite = Join-Path $fixture 'aluminum_app_sqlite.sqlite'
    Set-Content $outsideSqlite 'production-fixture'
    $jar = Join-Path $fixture 'fixture.jar'
    Set-Content $jar 'fixture'
    $packagedJar = Join-Path $fixture 'aluminum-manager.jar'
    Set-Content $packagedJar 'fixture'
    $packagedLauncher = Join-Path $fixture 'start-recovered-backend.ps1'
    Copy-Item (Join-Path $PSScriptRoot 'start-recovered-backend.ps1') $packagedLauncher
    $profile = @{ verified=$true; databaseName=$database; jdbcUrl="jdbc:sqlite:$sqliteFile"; imageDirectory=(Join-Path $profileDirectory 'image') }
    $profile | ConvertTo-Json | Set-Content $profilePath
    $global:recoveryTestCalls = 0
    function global:java {
        if ($env:ALUMINUM_SQLITE_PATH -ne $global:expectedSqliteFile -or
            $env:ALUMINUM_BACKUP_SCHEDULED_ENABLED -ne 'false' -or
            $env:ALUMINUM_JWT_SECRET_FILE -notlike '*aluminum_restore_012345abcdef*' -or
            $env:APPDATA -notlike '*aluminum_restore_012345abcdef*' -or
            $args[0] -ne '-jar' -or $args[1] -ne $global:expectedRecoveryJar) { throw 'Recovery environment or bundled JAR is not isolated' }
        $global:recoveryTestCalls++
        & $env:ComSpec /c 'exit 0'
    }
    $global:expectedSqliteFile = (Resolve-Path -LiteralPath $sqliteFile).Path
    $global:expectedRecoveryJar = $jar
    & "$PSScriptRoot/start-recovered-backend.ps1" -ProfilePath $profilePath -JarPath $jar -ApiPort 18083 -Confirm:$false
    $global:expectedRecoveryJar = $packagedJar
    & $packagedLauncher -ProfilePath $profilePath -ApiPort 18083 -Confirm:$false
    if ($global:recoveryTestCalls -ne 2 -or
        [string]$env:ALUMINUM_SQLITE_PATH -ne [string]$priorSqlitePath) {
        throw 'Recovery must launch only its own SQLite profile and restore caller environment'
    }
    $profile.jdbcUrl = "jdbc:sqlite:$outsideSqlite"
    $profile | ConvertTo-Json | Set-Content $profilePath
    $rejected = $false
    try { & "$PSScriptRoot/start-recovered-backend.ps1" -ProfilePath $profilePath -JarPath $jar -WhatIf }
    catch { $rejected = $_.Exception.Message -match 'verified profile directory' }
    if (-not $rejected) { throw 'Recovery must reject a SQLite file outside the verified staging directory' }
    Write-Host 'PASS: SQLite recovery isolates data, images, credentials and scheduled jobs; external SQLite path rejected.'
} finally {
    $env:ALUMINUM_SQLITE_PATH = $priorSqlitePath
    Remove-Item Function:/java -ErrorAction SilentlyContinue
    Remove-Variable recoveryTestCalls -Scope Global -ErrorAction SilentlyContinue
    Remove-Variable expectedRecoveryJar -Scope Global -ErrorAction SilentlyContinue
    Remove-Variable expectedSqliteFile -Scope Global -ErrorAction SilentlyContinue
    if ([IO.Path]::GetFullPath($fixture).StartsWith([IO.Path]::GetFullPath([IO.Path]::GetTempPath())) -and
        (Split-Path $fixture -Leaf).StartsWith('aluminum-recovery-test-')) { Remove-Item -LiteralPath $fixture -Recurse -Force }
}
& (Join-Path $PSScriptRoot 'test-restore-script.ps1')
exit 0
