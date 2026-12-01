# Dot-source this script in a new, private PowerShell session. It opens no network connection.
$ErrorActionPreference = 'Stop'
$archiveProject = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
function Read-ArchiveSecret([string]$Label) {
    $archiveSecure = Read-Host $Label -AsSecureString
    $archivePtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($archiveSecure)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($archivePtr) }
    finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($archivePtr)
        $archiveSecure.Dispose()
    }
}
function New-ArchiveKey {
    $archiveBytes = New-Object byte[] 48
    $archiveRng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $archiveRng.GetBytes($archiveBytes); return [Convert]::ToBase64String($archiveBytes) }
    finally { $archiveRng.Dispose() }
}
$archiveUrl = Read-Host 'New local DB JDBC URL (jdbc:postgresql://localhost:5432/uteexpress_archive)'
$archiveUri = [Uri]($archiveUrl -replace '^jdbc:', '')
if (-not $archiveUrl.StartsWith('jdbc:postgresql://') -or
    $archiveUri.Host -notin @('localhost','127.0.0.1') -or $archiveUri.UserInfo -or $archiveUri.Query) {
    throw 'Archive convenience setup accepts local PostgreSQL only, with credentials separate from URL.'
}
$env:DB_URL = $archiveUrl
$env:DB_USERNAME = Read-Host 'Local database username'
$env:DB_PASSWORD = Read-ArchiveSecret 'Local database password'
$env:DEMO_SEED_TARGET_HOST = $archiveUri.Host
$env:DEMO_SEED_TARGET_DATABASE = $archiveUri.AbsolutePath.TrimStart('/')
$archiveSeen = @{}
foreach ($archiveRole in @('BUYER','VENDOR','ADMIN','MANAGER','SHIPPER','LAPTOP','FASHION')) {
    $archivePassword = Read-ArchiveSecret "Choose $archiveRole password (distinct,16-64characters,max72UTF8bytes)"
    if ($archivePassword.Length -lt 16 -or $archivePassword.Length -gt 64 -or
        [Text.Encoding]::UTF8.GetByteCount($archivePassword) -gt 72 -or $archiveSeen.ContainsKey($archivePassword)) {
        throw 'Invalid or duplicate password. Start a new shell and initialize again.'
    }
    $archiveSeen[$archivePassword] = $true
    [Environment]::SetEnvironmentVariable("DEMO_${archiveRole}_PASSWORD",$archivePassword,'Process')
    [Environment]::SetEnvironmentVariable("DEMO_${archiveRole}_EMAIL",('annhien.'+$archiveRole.ToLowerInvariant()+'@example.invalid'),'Process')
}
$archivePassword = $null
$archiveSeen.Clear()
$env:DEMO_SEED_ENABLED = 'true'
$env:DEMO_SEED_CONFIRMATION = 'RENDER_CANDLE_DEMO_V1'
$env:DEMO_ADMIN_ENABLED = 'true'
$env:DEMO_ADMIN_CONFIRMATION = 'CREATE_NEW_DEMO_ADMIN_V1'
$env:DEMO_STAFF_ENABLED = 'true'
$env:DEMO_OWNERS_ENABLED = 'true'
$env:DEMO_OWNERS_CONFIRMATION = 'RENDER_SHOP_OWNER_ACCOUNTS_V1'
$env:DEMO_EXPANSION_ENABLED = 'true'
$env:DEMO_EXPANSION_CONFIRMATION = 'RENDER_CATALOG_EXPANSION_V1'
$env:DEMO_ASSET_DIR = Join-Path $archiveProject 'docs\archive\demo-assets'
$env:UPLOAD_DIR = Join-Path $archiveProject '.work\archive-demo-uploads'
$env:DEMO_MEDIA_OUTPUT = $env:UPLOAD_DIR
$env:DEMO_MEDIA_RECEIPT = Join-Path $archiveProject '.work\archive-demo-media-receipt.json'
$env:JWT_SECRET_BASE64 = New-ArchiveKey
$env:OTP_PEPPER_BASE64 = New-ArchiveKey
$env:MAIL_HOST = '127.0.0.1'
$env:MAIL_PORT = '1025'
$env:MAIL_FROM = 'archive@example.invalid'
$env:MAIL_SMTP_AUTH = 'false'
$env:MAIL_STARTTLS = 'false'
$env:VNPAY_ENABLED = 'false'
Write-Output 'Local process environment prepared. No connection opened or data written. Save chosen passwords privately; close this shell after use.'
