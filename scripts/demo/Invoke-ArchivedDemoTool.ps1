param(
    [ValidateSet('CandleDemoSeed','DemoShopOwnerAccounts','DemoCatalogExpansion','DemoShipperAccount')]
    [string]$Tool = 'CandleDemoSeed',
    [switch]$Run
)
$ErrorActionPreference = 'Stop'
if (-not $Run) {
    Write-Output "CHECK ONLY: $Tool will not connect. Read docs/archive/RESTORE.md."
    exit 0
}
$archiveRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$archiveJar = Join-Path $archiveRoot 'target\uteexpress-0.1.0-SNAPSHOT.jar'
$archiveBuilt = Join-Path $archiveRoot 'target\test-classes\renderseed'
if (-not (Test-Path -LiteralPath $archiveJar) -or -not (Test-Path -LiteralPath (Join-Path $archiveBuilt "$Tool.class"))) {
    throw 'Run Maven package first. Operator classes must remain outside the production JAR.'
}
$archiveJava = Join-Path $env:JAVA_HOME 'bin\java.exe'
$archiveVersion = & $archiveJava -version 2>&1 | Out-String
if ($archiveVersion -notmatch 'version "21[.\"]') { throw 'Java21 is required.' }
$archiveLauncher = Join-Path $archiveRoot ('.work\archive-launcher-' + [Guid]::NewGuid().ToString('N'))
$archivePackage = Join-Path $archiveLauncher 'renderseed'
New-Item -ItemType Directory -Path $archivePackage -Force | Out-Null
# Only the four operator classes and their nested types; never expose IT/Test fixtures as app beans.
Get-ChildItem -LiteralPath $archiveBuilt -Filter '*.class' | Where-Object {
    $_.Name -match '^(CandleDemoSeed|DemoShopOwnerAccounts|DemoCatalogExpansion|DemoShipperAccount)(\$.*)?\.class$'
} | Copy-Item -Destination $archivePackage
# Each operator validates its own explicit consent and exact DB target before connecting.
& $archiveJava '-Duser.timezone=UTC' "-Dloader.path=$archiveLauncher" "-Dloader.main=renderseed.$Tool" `
    '-cp' $archiveJar 'org.springframework.boot.loader.launch.PropertiesLauncher'
exit $LASTEXITCODE
