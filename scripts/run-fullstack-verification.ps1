<#
.SYNOPSIS
    Starts a SEPARATE, isolated copy of ProcureFlow (Spring Boot on port 8081 + the React app on port 5173,
    both using the procureflow_test database) and runs the browser tests against it.
    Your main database and your normal application on port 8080 are never touched.

.DESCRIPTION
    One command, one window. You do not handle cookies, CSRF tokens, Postman or extra terminals.

    1. Asks for the TEST database details and the demo password, hidden. Nothing is saved or printed.
       TEST_DB_URL, TEST_DB_USERNAME, TEST_DB_PASSWORD and SEED_PASSWORD are used without asking when they
       are already set in this window.
    2. Refuses to continue unless the database name ends in _test, the backend port is not 8080, and both
       ports are free. It never falls back to another database or to the main application.
    3. Starts the backend (demo users are added to the TEST database only, and only if missing) and proves the
       process listening on the port is the one this script started.
    4. Starts the React dev server with its /api proxy pointing at that backend, and proves the proxy answers.
    5. Runs the Playwright tests (frontend/e2e). Each user gets a separate browser context; the demo password
       reaches the tests only through this process's environment, never a file.
    6. Stops only the processes it started. Everything the tests created (requests, history, committed budget,
       allocation changes) STAYS in the test database; nothing is deleted.

    Needs: MySQL running, the schema applied to the _test database (README step 3), Java 21, Node.js,
    and `npm install` done once in frontend/ (this script runs it if node_modules is missing).
    Browser: the Microsoft Edge (default) or Google Chrome already installed; nothing is downloaded.

.PARAMETER Screenshots
    After the tests, also capture the README screenshots into docs/screenshots (synthetic data, test database).

.PARAMETER ScreenshotsOnly
    Capture the screenshots without running the tests first. Against a freshly created _test database the
    images then contain only the screenshot data, not records left by earlier test runs.

.PARAMETER SkipTests
    Start the isolated stack but do not run the tests (use with -KeepRunning to explore the app by hand).

.PARAMETER KeepRunning
    After the tests, leave both servers running so you can open http://localhost:5173 yourself.
    Press Enter in this window to stop them.

.PARAMETER Browser
    msedge (default) or chrome.

.PARAMETER Production
    Test the packaged application instead of the development servers: builds backend\target\procureflow.jar,
    runs it with the "prod" profile over HTTPS on localhost (a self-signed certificate that exists only for this
    run) against the TEST database, runs the same browser tests plus e2e\production.spec.js, and reports the
    Java process memory. The prod profile never creates demo users, so run once without -Production first.

.EXAMPLE
    .\scripts\run-fullstack-verification.ps1
.EXAMPLE
    .\scripts\run-fullstack-verification.ps1 -Screenshots
.EXAMPLE
    .\scripts\run-fullstack-verification.ps1 -SkipTests -KeepRunning
.EXAMPLE
    .\scripts\run-fullstack-verification.ps1 -Production
#>
param(
    [int] $BackendPort = 8081,
    [int] $FrontendPort = 5173,
    [ValidateSet('msedge', 'chrome')] [string] $Browser = 'msedge',
    [switch] $Screenshots,
    [switch] $ScreenshotsOnly,
    [switch] $SkipTests,
    [switch] $KeepRunning,
    [switch] $Production
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$backend = Join-Path $projectRoot 'backend'
$frontend = Join-Path $projectRoot 'frontend'

function Read-Plain {
    param([string]$Prompt)
    $secure = Read-Host $Prompt -AsSecureString
    return [Net.NetworkCredential]::new('', $secure).Password
}

function Stop-WithMessage {
    param([string]$Message, [int]$Code)
    Write-Host $Message -ForegroundColor Red
    exit $Code
}

# --- prerequisites that need no secrets -------------------------------------------------------------
if (-not (Get-Command node -ErrorAction SilentlyContinue) -or -not (Get-Command npm.cmd -ErrorAction SilentlyContinue)) {
    Stop-WithMessage 'Node.js and npm were not found on PATH. Install Node.js (LTS) first.' 3
}
$browserPath = if ($Browser -eq 'msedge') {
    @("$env:ProgramFiles (x86)\Microsoft\Edge\Application\msedge.exe", "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe")
} else {
    @("$env:ProgramFiles\Google\Chrome\Application\chrome.exe", "$env:ProgramFiles (x86)\Google\Chrome\Application\chrome.exe")
}
if (-not ($browserPath | Where-Object { Test-Path $_ })) {
    Stop-WithMessage "The browser '$Browser' is not installed in its usual place. Install it, or use -Browser with the other one." 3
}
if ($BackendPort -eq 8080) { Stop-WithMessage 'Refusing to run on port 8080: that is the main application. Use another -BackendPort.' 3 }
if ($BackendPort -eq $FrontendPort) { Stop-WithMessage 'The backend and the frontend need different ports.' 3 }
$requiredPorts = if ($Production) { @($BackendPort) } else { @($BackendPort, $FrontendPort) }
$keytool = $null
if ($Production) {
    $keytool = (Get-Command keytool.exe -ErrorAction SilentlyContinue).Source
    if (-not $keytool -and $env:JAVA_HOME) { $keytool = Join-Path $env:JAVA_HOME 'bin\keytool.exe' }
    if (-not $keytool -or -not (Test-Path $keytool)) { Stop-WithMessage 'keytool (part of the JDK) was not found. Set JAVA_HOME to your JDK 21 folder.' 3 }
}
foreach ($port in $requiredPorts) {
    if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) {
        Stop-WithMessage "Port $port is already in use. Stop whatever uses it, or choose another port (-BackendPort / -FrontendPort)." 3
    }
}

# --- secrets, asked hidden --------------------------------------------------------------------------
if (-not $env:TEST_DB_URL) { $env:TEST_DB_URL = Read-Host 'TEST_DB_URL (for example jdbc:mysql://localhost:3306/procureflow_test)' }
if (-not $env:TEST_DB_USERNAME) { $env:TEST_DB_USERNAME = Read-Host 'TEST_DB_USERNAME' }
if (-not $env:TEST_DB_PASSWORD) { $env:TEST_DB_PASSWORD = Read-Plain 'TEST_DB_PASSWORD (hidden)' }
if (-not $env:SEED_PASSWORD) { $env:SEED_PASSWORD = Read-Plain 'Demo user password for the TEST database (12-72 characters, hidden)' }

# Safety: the database name is the last part of the URL, before any "?".
$databaseName = (($env:TEST_DB_URL -split '\?')[0] -split '/')[-1]
if ($databaseName -notlike '*_test') {
    Stop-WithMessage "Refusing to run: the database in TEST_DB_URL is '$databaseName'. It must end in _test." 3
}

if (-not (Test-Path (Join-Path $frontend 'node_modules'))) {
    Write-Host 'Installing the frontend packages (first run only) ...'
    Push-Location $frontend
    try { & npm.cmd install --no-audit --no-fund; if ($LASTEXITCODE -ne 0) { Stop-WithMessage 'npm install failed.' 4 } }
    finally { Pop-Location }
}

# --- environment for the child processes (restored at the end) ---------------------------------------
$saved = @{}
foreach ($name in 'DB_URL', 'DB_USERNAME', 'DB_PASSWORD', 'SERVER_PORT', 'PROCUREFLOW_SEED_ENABLED',
        'SPRING_DATASOURCE_URL', 'SPRING_DATASOURCE_USERNAME', 'SPRING_DATASOURCE_PASSWORD',
        'SPRING_APPLICATION_JSON', 'PROCUREFLOW_ISOLATED_TEST_APP', 'PROCUREFLOW_API_TARGET',
        'E2E_DEMO_PASSWORD', 'E2E_BASE_URL', 'E2E_BROWSER_CHANNEL', 'E2E_REPORT_DIR', 'E2E_RESULTS_DIR', 'E2E_PRODUCTION',
        'SPRING_PROFILES_ACTIVE', 'SERVER_SSL_KEY_STORE', 'SERVER_SSL_KEY_STORE_TYPE', 'SERVER_SSL_KEY_STORE_PASSWORD',
        'PROCUREFLOW_LOCAL_TLS') {
    $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}
$env:DB_URL = $env:TEST_DB_URL
$env:DB_USERNAME = $env:TEST_DB_USERNAME
$env:DB_PASSWORD = $env:TEST_DB_PASSWORD
# Spring Boot lets these override application.properties, so set them to the validated test database too.
$env:SPRING_DATASOURCE_URL = $env:TEST_DB_URL
$env:SPRING_DATASOURCE_USERNAME = $env:TEST_DB_USERNAME
$env:SPRING_DATASOURCE_PASSWORD = $env:TEST_DB_PASSWORD
Remove-Item Env:SPRING_APPLICATION_JSON -ErrorAction SilentlyContinue
Remove-Item Env:PROCUREFLOW_ISOLATED_TEST_APP -ErrorAction SilentlyContinue
$env:SERVER_PORT = [string]$BackendPort
$env:PROCUREFLOW_SEED_ENABLED = 'true'
Remove-Item Env:E2E_PRODUCTION -ErrorAction SilentlyContinue
if ($Production) {
    # The prod profile refuses to start with seeding on.
    Remove-Item Env:PROCUREFLOW_SEED_ENABLED -ErrorAction SilentlyContinue
    $env:SPRING_PROFILES_ACTIVE = 'prod'
}
# Process variables beat frontend/.env.local, so the proxy can only ever point at the isolated backend.
$env:PROCUREFLOW_API_TARGET = "http://localhost:$BackendPort"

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

function Wait-ForOwnedListener {
    param([int]$Port, [int]$OwnerId, [string]$What)
    $listener = Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $listener -or ([int]$listener.OwningProcess -ne $OwnerId -and
            -not (Test-IsDescendant -ChildId ([int]$listener.OwningProcess) -AncestorId $OwnerId))) {
        Stop-WithMessage "Refusing to continue: the process listening on port $Port is not the $What this script started." 6
    }
    return $listener
}

$backendBase = "http://localhost:$BackendPort"
$frontendBase = "http://localhost:$FrontendPort"
if ($Production) {
    # One application serves the pages and the API.
    $backendBase = "https://localhost:$BackendPort"
    $frontendBase = $backendBase
}
$tlsFolder = $null
$backendLog = Join-Path ([IO.Path]::GetTempPath()) "procureflow-fullstack-backend-$BackendPort.log"
$frontendLog = Join-Path ([IO.Path]::GetTempPath()) "procureflow-fullstack-frontend-$FrontendPort.log"
$app = $null
$web = $null
$exitCode = 1
try {
    # --- backend ------------------------------------------------------------------------------------
    if ($Production) {
        Write-Host 'Building the production JAR ...'
        & (Join-Path $PSScriptRoot 'build-production.ps1')
        if ($LASTEXITCODE -ne 0) { Stop-WithMessage 'The production build failed.' 4 }

        # A throwaway certificate for localhost, with a random password; both are deleted afterwards.
        $tlsFolder = Join-Path ([IO.Path]::GetTempPath()) ("procureflow-tls-" + [guid]::NewGuid().ToString('N'))
        $null = New-Item -ItemType Directory -Path $tlsFolder
        $keystore = Join-Path $tlsFolder 'localhost.p12'
        $env:PROCUREFLOW_LOCAL_TLS = [guid]::NewGuid().ToString('N')
        & $keytool -genkeypair -alias procureflow -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=localhost' `
            -ext 'SAN=dns:localhost,ip:127.0.0.1' -storetype PKCS12 -keystore $keystore '-storepass:env' PROCUREFLOW_LOCAL_TLS
        if ($LASTEXITCODE -ne 0) { Stop-WithMessage 'Could not create the local certificate.' 4 }
        $env:SERVER_SSL_KEY_STORE = "file:$keystore"
        $env:SERVER_SSL_KEY_STORE_TYPE = 'PKCS12'
        $env:SERVER_SSL_KEY_STORE_PASSWORD = $env:PROCUREFLOW_LOCAL_TLS
    }

    Write-Host "Starting the backend on $backendBase with database '$databaseName' (log: $backendLog) ..."
    $startTimer = [Diagnostics.Stopwatch]::StartNew()
    if ($Production) {
        # -Xmx256m is about what the container image would give Java on a 512 MB instance.
        $jar = Join-Path $backend 'target\procureflow.jar'
        $app = Start-Process -FilePath (Get-Command java.exe).Source `
            -ArgumentList '-Xmx256m', '-XX:+UseSerialGC', '-XX:+ExitOnOutOfMemoryError', '-jar', "`"$jar`"" `
            -WorkingDirectory $backend -WindowStyle Hidden -PassThru `
            -RedirectStandardOutput $backendLog -RedirectStandardError "$backendLog.err"
    }
    else { $app = Start-Process -FilePath (Join-Path $backend 'mvnw.cmd') -ArgumentList '-B', 'spring-boot:run' `
        -WorkingDirectory $backend -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput $backendLog -RedirectStandardError "$backendLog.err" }

    $ready = $false
    for ($i = 0; $i -lt 90; $i++) {
        Start-Sleep -Seconds 2
        if ($app.HasExited) { break }
        if ($Production) {
            # curl.exe (part of Windows) accepts the self-signed certificate with -k.
            if ((& curl.exe -sk -o NUL -w '%{http_code}' "$backendBase/actuator/health/readiness") -eq '200') { $ready = $true; break }
            continue
        }
        try {
            $probe = Invoke-WebRequest -UseBasicParsing -Uri "$backendBase/api/auth/csrf" -ErrorAction Stop
            if ($probe.StatusCode -eq 200) { $ready = $true; break }
        }
        catch { }
    }
    if (-not $ready) {
        Write-Host 'The backend did not start. Last lines of its log:' -ForegroundColor Red
        Get-Content $backendLog -Tail 25 -ErrorAction SilentlyContinue
        exit 4
    }
    $listener = Wait-ForOwnedListener -Port $BackendPort -OwnerId $app.Id -What 'backend'
    $env:PROCUREFLOW_ISOLATED_TEST_APP = "$BackendPort`:$($listener.OwningProcess)"
    Write-Host "Backend ready after $([int]$startTimer.Elapsed.TotalSeconds) s; port $BackendPort is owned by the process this script started."

    if (-not $Production) {

    # The web server answers before the demo-data seeder has finished: wait until the LAST seeded account
    # (finance2) can log in. Existing demo users keep the password they were created with.
    $loginReady = $false
    $probeBody = 'email=' + [uri]::EscapeDataString('finance2@procureflow.example') + '&password=' + [uri]::EscapeDataString($env:SEED_PASSWORD)
    for ($i = 0; $i -lt 15 -and -not $loginReady; $i++) {
        $probeSession = New-Object Microsoft.PowerShell.Commands.WebRequestSession
        try {
            $csrf = Invoke-RestMethod -UseBasicParsing -WebSession $probeSession -Uri "$backendBase/api/auth/csrf"
            $headers = @{}
            $headers[[string]$csrf.headerName] = [string]$csrf.token
            $null = Invoke-WebRequest -UseBasicParsing -WebSession $probeSession -Method POST -Uri "$backendBase/api/auth/login" `
                -Headers $headers -Body $probeBody -ContentType 'application/x-www-form-urlencoded'
            $loginReady = $true
        }
        catch { Start-Sleep -Seconds 2 }
    }
    if (-not $loginReady) {
        Write-Host "The backend is up, but the demo login does not work." -ForegroundColor Red
        Write-Host 'If the test database already had demo users, they keep the password they were created with.' -ForegroundColor Red
        Write-Host 'Run again and enter that password. No account was changed.' -ForegroundColor Red
        exit 5
    }
    Write-Host 'Demo accounts are ready in the test database.'

    # --- frontend -----------------------------------------------------------------------------------
    Write-Host "Starting the React app on $frontendBase (proxy -> $backendBase, log: $frontendLog) ..."
    $web = Start-Process -FilePath (Join-Path $env:SystemRoot 'System32\cmd.exe') `
        -ArgumentList '/c', 'npm.cmd', 'run', 'dev', '--', '--port', $FrontendPort, '--strictPort', '--host', 'localhost' `
        -WorkingDirectory $frontend -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput $frontendLog -RedirectStandardError "$frontendLog.err"
    $webReady = $false
    for ($i = 0; $i -lt 30; $i++) {
        Start-Sleep -Seconds 1
        if ($web.HasExited) { break }
        try {
            $probe = Invoke-WebRequest -UseBasicParsing -Uri "$frontendBase/api/auth/csrf" -ErrorAction Stop
            if ($probe.StatusCode -eq 200) { $webReady = $true; break }
        }
        catch { }
    }
    if (-not $webReady) {
        Write-Host 'The React app did not start (or its /api proxy does not reach the backend). Last lines of its log:' -ForegroundColor Red
        Get-Content $frontendLog -Tail 20 -ErrorAction SilentlyContinue
        Get-Content "$frontendLog.err" -Tail 20 -ErrorAction SilentlyContinue
        exit 4
    }
    $null = Wait-ForOwnedListener -Port $FrontendPort -OwnerId $web.Id -What 'React dev server'
    Write-Host "React app ready; its /api proxy reaches the isolated backend."
    }

    # --- tests --------------------------------------------------------------------------------------
    $exitCode = 0
    if (-not $SkipTests) {
        $env:E2E_DEMO_PASSWORD = $env:SEED_PASSWORD
        $env:E2E_BASE_URL = $frontendBase
        $env:E2E_BROWSER_CHANNEL = $Browser
        if ($Production) { $env:E2E_PRODUCTION = 'true' }
        Push-Location $frontend
        try {
            Write-Host ''
            # Separate report and result folders per run: the screenshot run must not overwrite failure evidence.
            if (-not $ScreenshotsOnly) {
                Write-Host 'Running the browser tests (Playwright, one browser context per user) ...'
                $env:E2E_REPORT_DIR = 'playwright-report/e2e'
                $env:E2E_RESULTS_DIR = 'test-results/e2e'
                & npx.cmd playwright test --project=e2e
                $exitCode = $LASTEXITCODE
            }
            if ($Screenshots -or $ScreenshotsOnly) {
                Write-Host ''
                Write-Host 'Capturing screenshots into docs/screenshots (synthetic data, test database) ...'
                $env:E2E_REPORT_DIR = 'playwright-report/screenshots'
                $env:E2E_RESULTS_DIR = 'test-results/screenshots'
                & npx.cmd playwright test --project=screenshots
                if ($LASTEXITCODE -ne 0) { $exitCode = $LASTEXITCODE }
            }
        }
        finally { Pop-Location }
        $label = if ($ScreenshotsOnly) { 'Screenshot capture (tests not run)' } else { 'Browser tests' }
        $report = if ($ScreenshotsOnly) { 'screenshots' } else { 'e2e' }
        if ($exitCode -eq 0) { Write-Host "$($label): ALL PASSED." -ForegroundColor Green }
        else { Write-Host "$($label): FAILURES (exit code $exitCode). Details above; HTML report: frontend\playwright-report\$report\index.html" -ForegroundColor Red }
    }

    if ($Production) {
        $java = Get-Process -Id $listener.OwningProcess -ErrorAction SilentlyContinue
        if ($java) {
            Write-Host ("Java process memory on Windows (not a Linux container): {0:N0} MB now, {1:N0} MB peak." -f `
                    ($java.WorkingSet64 / 1MB), ($java.PeakWorkingSet64 / 1MB))
        }
    }

    if ($KeepRunning) {
        Write-Host ''
        Write-Host "The isolated app is running (TEST database '$databaseName'):" -ForegroundColor Cyan
        Write-Host "  App:     $frontendBase   (sign in with e.g. finance@procureflow.example and the demo password you entered)"
        Write-Host "  Backend: $backendBase"
        Read-Host 'Press Enter here to stop both servers' | Out-Null
    }
}
finally {
    # Stop only the process trees this script started.
    foreach ($started in @($web, $app)) {
        if ($started -and -not $started.HasExited) { & taskkill.exe /PID $started.Id /T /F | Out-Null }
    }
    if ($web -or $app) { Write-Host 'Stopped the servers this script started.' }
    if ($tlsFolder) { Remove-Item -Recurse -Force $tlsFolder -ErrorAction SilentlyContinue }
    foreach ($name in $saved.Keys) {
        [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process')
    }
}
exit $exitCode
