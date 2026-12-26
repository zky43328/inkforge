param(
    [string]$DatabaseConfig,
    [ValidateRange(1024, 65535)][int]$Port = 8081,
    [string]$DataDirectory
)

$ErrorActionPreference = 'Stop'
$projectDirectory = Split-Path -Parent $PSScriptRoot
if (-not $DataDirectory) { $DataDirectory = Join-Path $projectDirectory 'data/mysql-studio' }
$DataDirectory = [System.IO.Path]::GetFullPath($DataDirectory)
if (Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue) {
    throw "Port $Port is already in use. Choose another port; this script never stops an existing backend."
}

$variableNames = @('SHINIAN_DB_URL', 'SHINIAN_DB_USER', 'SHINIAN_DB_PASSWORD')
$previousValues = @{}
foreach ($variableName in $variableNames) {
    $previousValues[$variableName] = [Environment]::GetEnvironmentVariable($variableName, 'Process')
}
Push-Location -LiteralPath $projectDirectory
try {
    if ($DatabaseConfig) {
        $settings = Get-Content -LiteralPath $DatabaseConfig -Raw | ConvertFrom-Json
        if (-not $settings.url -or -not $settings.username -or -not $settings.password) {
            throw 'Database config must contain url, username and password. Do not paste secrets into chat.'
        }
        $env:SHINIAN_DB_URL = $settings.url
        $env:SHINIAN_DB_USER = $settings.username
        $env:SHINIAN_DB_PASSWORD = $settings.password
    }
    foreach ($variableName in $variableNames) {
        if (-not [Environment]::GetEnvironmentVariable($variableName, 'Process')) {
            throw "Missing $variableName. Set the process environment or use a private -DatabaseConfig file."
        }
    }
    $javaExecutable = (Get-Command java -ErrorAction Stop).Source
    New-Item -ItemType Directory -Path $DataDirectory -Force | Out-Null
    & (Join-Path $projectDirectory 'mvnw.cmd') '-q' '-DskipTests' 'package'
    if ($LASTEXITCODE -ne 0) { throw 'Build failed; backend was not started.' }
    $applicationJar = Join-Path $projectDirectory 'target/shinian-java-0.0.1-SNAPSHOT.jar'
    Write-Host "Starting MySQL studio: http://127.0.0.1:$Port/studio.html (wait for Started ShinianJavaApplication)."
    Write-Host 'Ctrl+C stops this backend. Restart with the same config to reopen saved works.'
    Write-Host 'Saved model profiles are restored. Re-enter any API key that was set only for the previous process.'
    & $javaExecutable '-jar' $applicationJar '--spring.profiles.active=mysql' '--server.address=127.0.0.1' "--server.port=$Port" `
        "--storage.snapshot-file=$DataDirectory/writing-snapshot.json" `
        "--storage.stories-file=$DataDirectory/stories.json" `
        "--storage.candidates-file=$DataDirectory/candidates.json"
    if ($LASTEXITCODE -ne 0) { throw 'Backend exited with an error; check the startup log.' }
}
finally {
    foreach ($variableName in $variableNames) {
        [Environment]::SetEnvironmentVariable($variableName, $previousValues[$variableName], 'Process')
    }
    Pop-Location
}
