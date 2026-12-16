<#
.SYNOPSIS
    Runs the whole Maven test suite, including the tests that need MySQL.

.DESCRIPTION
    Uses DB_URL, DB_USERNAME, DB_PASSWORD (the main database; the startup test only reads its schema)
    and TEST_DB_URL, TEST_DB_USERNAME, TEST_DB_PASSWORD (the _test database; tests that write use only
    this one). Any that are not set in this window are asked for, hidden where secret, and kept only
    for this run. Skipped tests are shown in the summary: a skipped MySQL test did not run.

.EXAMPLE
    .\scripts\run-tests.ps1
#>
$ErrorActionPreference = 'Stop'
$backend = Join-Path (Split-Path -Parent $PSScriptRoot) 'backend'

function Read-Plain {
    param([string]$Prompt)
    $secure = Read-Host $Prompt -AsSecureString
    return [Net.NetworkCredential]::new('', $secure).Password
}

$names = 'DB_URL', 'DB_USERNAME', 'DB_PASSWORD', 'TEST_DB_URL', 'TEST_DB_USERNAME', 'TEST_DB_PASSWORD'
$saved = @{}
foreach ($name in $names) { $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process') }

try {
    if (-not $env:DB_URL) { $env:DB_URL = Read-Host 'DB_URL (main database, for example jdbc:mysql://localhost:3306/procureflow)' }
    if (-not $env:DB_USERNAME) { $env:DB_USERNAME = Read-Host 'DB_USERNAME' }
    if (-not $env:DB_PASSWORD) { $env:DB_PASSWORD = Read-Plain 'DB_PASSWORD (hidden)' }
    if (-not $env:TEST_DB_URL) { $env:TEST_DB_URL = Read-Host 'TEST_DB_URL (must end in _test)' }
    if (-not $env:TEST_DB_USERNAME) { $env:TEST_DB_USERNAME = Read-Host 'TEST_DB_USERNAME' }
    if (-not $env:TEST_DB_PASSWORD) { $env:TEST_DB_PASSWORD = Read-Plain 'TEST_DB_PASSWORD (hidden)' }

    $testDatabase = (($env:TEST_DB_URL -split '\?')[0] -split '/')[-1]
    if ($testDatabase -notlike '*_test') {
        Write-Host "Refusing to run: TEST_DB_URL points at '$testDatabase'. It must end in _test." -ForegroundColor Red
        exit 3
    }

    Set-Location $backend
    & .\mvnw.cmd -B clean test
    $exitCode = $LASTEXITCODE
}
finally {
    foreach ($name in $names) { [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process') }
}
exit $exitCode
