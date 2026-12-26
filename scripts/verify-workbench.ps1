param(
    [string]$DatabaseConfig,
    [switch]$Offline,
    [string]$MavenSettings
)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$databaseVariables = @('SHINIAN_DB_URL', 'SHINIAN_DB_USER', 'SHINIAN_DB_PASSWORD')
$previousValues = @{}
foreach ($name in $databaseVariables) {
    $previousValues[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}

$mavenArgs = @('-B', '-ntp')
if ($Offline) { $mavenArgs += '-o' }
if ($MavenSettings) { $mavenArgs += @('-s', (Resolve-Path -LiteralPath $MavenSettings).ProviderPath) }

Push-Location -LiteralPath $project
try {
    if ($DatabaseConfig) {
        $settings = Get-Content -LiteralPath $DatabaseConfig -Raw | ConvertFrom-Json
        $env:SHINIAN_DB_URL = $settings.url
        $env:SHINIAN_DB_USER = $settings.username
        $env:SHINIAN_DB_PASSWORD = $settings.password
    }
    foreach ($name in $databaseVariables) {
        if (-not [Environment]::GetEnvironmentVariable($name, 'Process')) {
            throw "Missing $name. Set the process environment or use a private -DatabaseConfig file."
        }
    }
    if ($env:SHINIAN_DB_URL -notmatch '^jdbc:mysql://[^/]+/shinian_s02_test[A-Za-z0-9_-]*(?:\?.*)?$') {
        throw 'Workbench verification needs a dedicated MySQL test schema named shinian_s02_test*.'
    }
    Get-Command java, node -ErrorAction Stop | Out-Null

    $suites = @(
        'StudioBrowserIT', 'PublicationPageBrowserIT', 'MySqlChapterTest',
        'MySqlStorageTest', 'MySqlOperationTest', 'MySqlWorkflowTest', 'MySqlRecoveryTest'
    ) -join ','
    & (Join-Path $project 'mvnw.cmd') @mavenArgs "-Dtest=$suites" `
        '-Dstudio.browser.evidence-path=target/studio-browser' `
        '-Dpublication.browser.evidence-path=target/publication-browser' 'package'
    if ($LASTEXITCODE -ne 0) { throw 'Workbench verification or packaging failed. See target/surefire-reports.' }

    Write-Host 'Workbench verification and packaging passed. See target/surefire-reports and target/*-browser.'
    Write-Host 'Package: target/shinian-java-0.0.1-SNAPSHOT.jar'
}
finally {
    foreach ($name in $databaseVariables) {
        [Environment]::SetEnvironmentVariable($name, $previousValues[$name], 'Process')
    }
    Pop-Location
}
