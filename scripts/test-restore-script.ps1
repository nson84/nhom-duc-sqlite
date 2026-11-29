# Regression test for the local recovery script; no real API or database is contacted.
$ErrorActionPreference = 'Stop'
$calls = [System.Collections.Generic.List[string]]::new()
$state = @{ failLogin = $false; failPrepare = $false }
function Invoke-RestMethod {
    param($Method, $Uri, $ContentType, $Body, $Headers)
    if ($Method -ne 'POST') { throw 'Unexpected method' }
    $calls.Add($Uri)
    switch ($Uri) {
        'http://127.0.0.1:8080/api/v1/auth/login' {
            if ($state.failLogin) { return @{ success = $false; data = $null } }
            return @{ success = $true; data = @{ token = 'test-token' } }
        }
        'http://127.0.0.1:8080/api/v1/backups/42/prepare' {
            if ($Headers.Authorization -ne 'Bearer test-token' -or $null -ne $Body) { throw 'Incorrect prepare request' }
            if ($state.failPrepare) { return @{ success = $true; data = @{} } }
            return @{ success = $true; data = @{ databaseName = 'aluminum_restore_012345abcdef'; profilePath = 'fixture/verified-recovery.json'; sqlStatements = 10; imagesVerified = 0 } }
        }
        default { throw "Unexpected endpoint: $Uri" }
    }
}
$restore = Join-Path $PSScriptRoot 'restore.ps1'
$result = & $restore -Password 'fixture-only' -BackupId 42
if ($calls.Count -ne 2 -or $result.profilePath -ne 'fixture/verified-recovery.json') { throw 'Expected a verified staging profile' }
$calls.Clear()
$state.failLogin = $true
$rejected = $false
try { & $restore -Password 'fixture-only' -BackupId 42 }
catch { $rejected = $_.Exception.Message -match 'Dang nhap that bai' }
if (-not $rejected -or $calls.Count -ne 1) { throw 'Failed login must not call prepare' }
$calls.Clear()
$state.failLogin = $false
$state.failPrepare = $true
$rejected = $false
try { & $restore -Password 'fixture-only' -BackupId 42 }
catch { $rejected = $_.Exception.Message -match 'Khong nhan duoc ho so' }
if (-not $rejected -or $calls.Count -ne 2) { throw 'Missing verified profile must fail' }
Write-Host 'PASS: restore script only prepares an isolated database and rejects invalid responses.'
