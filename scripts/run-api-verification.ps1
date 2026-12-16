<#
.SYNOPSIS
    Runs the full API verification (including the checks that write data) against a SEPARATE copy of
    the application that uses the procureflow_test database. Your main database is never touched.

.DESCRIPTION
    1. Asks for the test database details and the demo password, hidden. Nothing is saved or printed.
       If TEST_DB_URL, TEST_DB_USERNAME, TEST_DB_PASSWORD or SEED_PASSWORD are already set in this
       window they are used without asking.
    2. Refuses to continue unless the database name in TEST_DB_URL ends in _test, and never uses port 8080.
    3. Starts the application on port 8081 (default) with the test database and demo data enabled.
       The demo users are added to the TEST database only, and only if missing (existing accounts and
       their passwords are never changed).
    4. Proves the process listening on that port is the one it started, then runs
       verify-api.ps1 -IncludeWrites against it. verify-api.ps1 repeats that check and refuses to write
       without it.
    5. Stops only the application it started. Everything the checks created (requests, approval history,
       committed budget, allocation changes) STAYS in the test database; nothing is deleted.

    Needs: MySQL running, the schema applied to the test database (README step 3), Java 21.

.EXAMPLE
    .\scripts\run-api-verification.ps1
#>
param(
    [int] $Port = 8081
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$backend = Join-Path $projectRoot 'backend'

function Read-Plain {
    param([string]$Prompt)
    $secure = Read-Host $Prompt -AsSecureString
    return [Net.NetworkCredential]::new('', $secure).Password
}

if (-not $env:TEST_DB_URL) { $env:TEST_DB_URL = Read-Host 'TEST_DB_URL (for example jdbc:mysql://localhost:3306/procureflow_test)' }
if (-not $env:TEST_DB_USERNAME) { $env:TEST_DB_USERNAME = Read-Host 'TEST_DB_USERNAME' }
if (-not $env:TEST_DB_PASSWORD) { $env:TEST_DB_PASSWORD = Read-Plain 'TEST_DB_PASSWORD (hidden)' }
if (-not $env:SEED_PASSWORD) { $env:SEED_PASSWORD = Read-Plain 'Demo user password to create in the TEST database (12-72 characters, hidden)' }

# Safety: the database name is the last part of the URL, before any "?".
$databaseName = (($env:TEST_DB_URL -split '\?')[0] -split '/')[-1]
if ($databaseName -notlike '*_test') {
    Write-Host "Refusing to run: the database in TEST_DB_URL is '$databaseName'. It must end in _test." -ForegroundColor Red
    exit 3
}
if ($Port -eq 8080) {
    Write-Host 'Refusing to run on port 8080: that is the main application. Use another port.' -ForegroundColor Red
    exit 3
}
if (Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue) {
    Write-Host "Port $Port is already in use. Choose another with -Port." -ForegroundColor Red
    exit 3
}

# The child process (Maven and the application) inherits these. The main DB_* variables are replaced.
$saved = @{}
foreach ($name in 'DB_URL', 'DB_USERNAME', 'DB_PASSWORD', 'SERVER_PORT', 'PROCUREFLOW_SEED_ENABLED',
        'SPRING_DATASOURCE_URL', 'SPRING_DATASOURCE_USERNAME', 'SPRING_DATASOURCE_PASSWORD',
        'SPRING_APPLICATION_JSON', 'PROCUREFLOW_ISOLATED_TEST_APP') {
    $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}
$env:DB_URL = $env:TEST_DB_URL
$env:DB_USERNAME = $env:TEST_DB_USERNAME
$env:DB_PASSWORD = $env:TEST_DB_PASSWORD
# Spring Boot lets these override application.properties, so a stray value in this window could point the
# app at another database. Set them to the validated test database too, and drop any JSON override.
$env:SPRING_DATASOURCE_URL = $env:TEST_DB_URL
$env:SPRING_DATASOURCE_USERNAME = $env:TEST_DB_USERNAME
$env:SPRING_DATASOURCE_PASSWORD = $env:TEST_DB_PASSWORD
Remove-Item Env:SPRING_APPLICATION_JSON -ErrorAction SilentlyContinue
Remove-Item Env:PROCUREFLOW_ISOLATED_TEST_APP -ErrorAction SilentlyContinue
$env:SERVER_PORT = [string]$Port
$env:PROCUREFLOW_SEED_ENABLED = 'true'

# True when $ChildId is a process started (directly or not) by $AncestorId.
function Test-IsDescendant {
    param([int]$ChildId, [int]$AncestorId)
    $current = $ChildId
    for ($i = 0; $i -lt 12; $i++) {
        $process = Get-CimInstance Win32_Process -Filter "ProcessId = $current" -ErrorAction SilentlyContinue
        if (-not $process) { return $false }
        if ([int]$process.ParentProcessId -eq $AncestorId) { return $true }
        $current = [int]$process.ParentProcessId
    }
    return $false
}

$logFile = Join-Path ([IO.Path]::GetTempPath()) "procureflow-test-app-$Port.log"
$errorFile = "$logFile.err"
$app = $null
$exitCode = 1
try {
    Write-Host "Starting the application on port $Port with database '$databaseName' (log: $logFile) ..."
    $app = Start-Process -FilePath (Join-Path $backend 'mvnw.cmd') -ArgumentList '-B', 'spring-boot:run' `
        -WorkingDirectory $backend -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput $logFile -RedirectStandardError $errorFile

    $baseUrl = "http://localhost:$Port"
    $ready = $false
    for ($i = 0; $i -lt 90; $i++) {
        Start-Sleep -Seconds 2
        if ($app.HasExited) { break }
        try {
            $probe = Invoke-WebRequest -UseBasicParsing -Uri "$baseUrl/api/auth/csrf" -ErrorAction Stop
            if ($probe.StatusCode -eq 200) { $ready = $true; break }
        }
        catch { }
    }
    if (-not $ready) {
        Write-Host 'The application did not start. Last lines of its log:' -ForegroundColor Red
        Get-Content $logFile -Tail 25 -ErrorAction SilentlyContinue
        exit 4
    }

    # Isolation proof. A port number alone proves nothing: check that the process listening on the port
    # really is the application this script started (a child of it), then hand that proof to
    # verify-api.ps1, which refuses to write without it.
    $listener = Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $listener -or -not (Test-IsDescendant -ChildId ([int]$listener.OwningProcess) -AncestorId $app.Id)) {
        Write-Host "Refusing to write: the process listening on port $Port is not the application this script started." -ForegroundColor Red
        exit 6
    }
    $env:PROCUREFLOW_ISOLATED_TEST_APP = "$Port`:$($listener.OwningProcess)"

    # The web server answers before the demo-data seeder has finished, so wait until the LAST account the
    # seeder creates (finance2) can log in. A demo user that already existed keeps its old password (the
    # seeder never overwrites), so a password that never works means the test database holds users that
    # were created with a different one.
    $loginReady = $false
    $probeEmail = [uri]::EscapeDataString('finance2@procureflow.example')
    $probeBody = "email=$probeEmail&password=" + [uri]::EscapeDataString($env:SEED_PASSWORD)
    for ($i = 0; $i -lt 15 -and -not $loginReady; $i++) {
        $probeSession = New-Object Microsoft.PowerShell.Commands.WebRequestSession
        try {
            $csrf = Invoke-RestMethod -UseBasicParsing -WebSession $probeSession -Uri "$baseUrl/api/auth/csrf"
            $headers = @{}
            $headers[[string]$csrf.headerName] = [string]$csrf.token
            $null = Invoke-WebRequest -UseBasicParsing -WebSession $probeSession -Method POST `
                -Uri "$baseUrl/api/auth/login" -Headers $headers -Body $probeBody `
                -ContentType 'application/x-www-form-urlencoded'
            $loginReady = $true
        }
        catch { Start-Sleep -Seconds 2 }
    }
    if (-not $loginReady) {
        Write-Host "The application at $baseUrl is up, but the demo login does not work." -ForegroundColor Red
        Write-Host 'If the test database already had demo users, they keep the password they were created with.' -ForegroundColor Red
        Write-Host 'Run again and enter that password. No account was changed.' -ForegroundColor Red
        exit 5
    }

    $securePassword = ConvertTo-SecureString $env:SEED_PASSWORD -AsPlainText -Force
    & (Join-Path $PSScriptRoot 'verify-api.ps1') -BaseUrl $baseUrl -Password $securePassword -IncludeWrites
    $exitCode = $LASTEXITCODE
}
finally {
    # Stop only the process tree this script started.
    if ($app -and -not $app.HasExited) {
        & taskkill.exe /PID $app.Id /T /F | Out-Null
        Write-Host "Stopped the test application (port $Port)."
    }
    foreach ($name in $saved.Keys) {
        [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process')
    }
}
exit $exitCode
