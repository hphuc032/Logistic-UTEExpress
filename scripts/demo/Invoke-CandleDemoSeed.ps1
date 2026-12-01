param([switch]$Run)
$ErrorActionPreference = 'Stop'
$seedRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$seedJar = Join-Path $seedRoot 'target\uteexpress-0.1.0-SNAPSHOT.jar'
$seedBuiltClasses = Join-Path $seedRoot 'target\test-classes'
if (-not $Run) {
    Write-Output 'CHECK ONLY: no connection or data changes. Read docs/render-candle-demo-seed.md.'
    Write-Output 'Run requires explicit DEMO_SEED_ENABLED/CONFIRMATION, separate ADMIN consent and exact DB target.'
    exit 0
}
if ($env:DEMO_SEED_ENABLED -cne 'true' -or $env:DEMO_SEED_CONFIRMATION -cne 'RENDER_CANDLE_DEMO_V1' -or
    $env:DEMO_ADMIN_ENABLED -cne 'true' -or $env:DEMO_ADMIN_CONFIRMATION -cne 'CREATE_NEW_DEMO_ADMIN_V1') {
    throw 'Missing explicit demo/ADMIN confirmation. No DB connection opened.'
}
if (-not (Test-Path -LiteralPath $seedJar) -or
    -not (Test-Path -LiteralPath (Join-Path $seedBuiltClasses 'renderseed\CandleDemoSeed.class'))) {
    throw 'Build and test this worktree first. The seed tool is intentionally absent from the production JAR.'
}
$seedJava = Join-Path $env:JAVA_HOME 'bin\java.exe'
$seedVersion = & $seedJava -version 2>&1 | Out-String
if ($seedVersion -notmatch 'version "21[.\"]') { throw 'Java 21 is required.' }
$seedNames = @('DB_PASSWORD','DEMO_BUYER_PASSWORD','DEMO_VENDOR_PASSWORD','DEMO_ADMIN_PASSWORD')
if ($env:DEMO_STAFF_ENABLED -ceq 'true') { $seedNames += @('DEMO_MANAGER_PASSWORD','DEMO_SHIPPER_PASSWORD') }
$seedPrompted = @()
# Expose only this operator tool to the launcher, never unrelated test fixtures/controllers.
$seedClasses = Join-Path $seedRoot ('.work\demo-seed\launcher-' + [Guid]::NewGuid().ToString('N'))
$seedPackage = Join-Path $seedClasses 'renderseed'
New-Item -ItemType Directory -Path $seedPackage -Force | Out-Null
Get-ChildItem -LiteralPath (Join-Path $seedBuiltClasses 'renderseed') -Filter '*.class' |
    Where-Object { $_.Name -ceq 'CandleDemoSeed.class' -or $_.Name.StartsWith('CandleDemoSeed$') } |
    Copy-Item -Destination $seedPackage
try {
    foreach ($seedName in $seedNames) {
        if (-not [Environment]::GetEnvironmentVariable($seedName, 'Process')) {
            $seedSecure = Read-Host "Enter $seedName (masked; never saved)" -AsSecureString
            $seedPtr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($seedSecure)
            try {
                [Environment]::SetEnvironmentVariable($seedName, [Runtime.InteropServices.Marshal]::PtrToStringBSTR($seedPtr), 'Process')
                $seedPrompted += $seedName
            } finally {
                [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($seedPtr)
                $seedSecure.Dispose()
            }
        }
    }
    & $seedJava '-Duser.timezone=UTC' "-Dloader.path=$seedClasses" '-Dloader.main=renderseed.CandleDemoSeed' `
        '-cp' $seedJar 'org.springframework.boot.loader.launch.PropertiesLauncher'
    $seedCode = $LASTEXITCODE
} finally {
    foreach ($seedName in $seedPrompted) { [Environment]::SetEnvironmentVariable($seedName, $null, 'Process') }
}
exit $seedCode
