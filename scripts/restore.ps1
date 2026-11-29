# Dung ban phuc hoi SQLite rieng tu backup local (khong thay database dang dung).
param(
    [string]$Base = "http://127.0.0.1:8080/api/v1",
    [string]$User = "admin",
    [Parameter(Mandatory = $true)][string]$Password,
    [Parameter(Mandatory = $true)][long]$BackupId
)
$ErrorActionPreference = "Stop"
if ($BackupId -le 0) { throw 'BackupId phai lon hon 0.' }
$Base = $Base.TrimEnd('/')
$login = Invoke-RestMethod -Method POST -Uri "$Base/auth/login" -ContentType "application/json; charset=utf-8" -Body ([Text.Encoding]::UTF8.GetBytes((@{ username = $User; password = $Password } | ConvertTo-Json)))
if (-not $login.success -or [string]::IsNullOrWhiteSpace($login.data.token)) {
    throw 'Dang nhap that bai; chua dung ban phuc hoi.'
}
$token = $login.data.token
$res = Invoke-RestMethod -Method POST -Uri "$Base/backups/$BackupId/prepare" -Headers @{ Authorization = "Bearer $token" }
if (-not $res.success -or [string]::IsNullOrWhiteSpace($res.data.profilePath) -or [string]::IsNullOrWhiteSpace($res.data.databaseName)) {
    throw 'Khong nhan duoc ho so phuc hoi da xac minh.'
}
Write-Host "Da dung SQLite rieng: $($res.data.databaseName)"
Write-Host "Ho so: $($res.data.profilePath)"
Write-Host 'Database dang dung khong thay doi. Doi chieu du lieu truoc khi chuyen; xem docs/recovery-runbook.md.'
$res.data
