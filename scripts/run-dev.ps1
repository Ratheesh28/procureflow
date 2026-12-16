<#
.SYNOPSIS
    Normal local development: the backend (port 8080) and the React app (http://localhost:5173) in one window.
    This uses your MAIN database. It never seeds demo data and never changes anything by itself.

.DESCRIPTION
    - Asks for DB_URL, DB_USERNAME and DB_PASSWORD (hidden) unless they are already set in this window.
    - Starts the backend and the React dev server, whose /api proxy points at the backend on port 8080.
    - Press Enter in this window to stop both. Only the processes this script started are stopped.
    - Demo data is NOT created here. If your main database has no users yet, create them yourself as in the
      README (seeding is a deliberate, separate step). Browser tests do NOT run here: use
      run-fullstack-verification.ps1, which uses the isolated test database.

.EXAMPLE
    .\scripts\run-dev.ps1
#>
param(
    [int] $BackendPort = 8080,
    [int] $FrontendPort = 5173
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

if (-not (Get-Command npm.cmd -ErrorAction SilentlyContinue)) { Write-Host 'Node.js and npm were not found on PATH.' -ForegroundColor Red; exit 3 }
foreach ($port in $BackendPort, $FrontendPort) {
    if (Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue) {
        Write-Host "Port $port is already in use (is the app already running?). Stop it first." -ForegroundColor Red
        exit 3
    }
}
if (-not $env:DB_URL) { $env:DB_URL = Read-Host 'DB_URL (for example jdbc:mysql://localhost:3306/procureflow)' }
if (-not $env:DB_USERNAME) { $env:DB_USERNAME = Read-Host 'DB_USERNAME' }
if (-not $env:DB_PASSWORD) { $env:DB_PASSWORD = Read-Plain 'DB_PASSWORD (hidden)' }

$saved = @{}
foreach ($name in 'SERVER_PORT', 'PROCUREFLOW_SEED_ENABLED', 'PROCUREFLOW_API_TARGET') {
    $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
}
$env:SERVER_PORT = [string]$BackendPort
$env:PROCUREFLOW_SEED_ENABLED = 'false'   # never seed the main database from this script
$env:PROCUREFLOW_API_TARGET = "http://localhost:$BackendPort"

if (-not (Test-Path (Join-Path $frontend 'node_modules'))) {
    Write-Host 'Installing the frontend packages (first run only) ...'
    Push-Location $frontend
    try { & npm.cmd install --no-audit --no-fund } finally { Pop-Location }
}

$logDir = [IO.Path]::GetTempPath()
$app = $null
$web = $null
try {
    Write-Host "Starting the backend on http://localhost:$BackendPort (MAIN database; log: $logDir\procureflow-dev-backend.log) ..."
    $app = Start-Process -FilePath (Join-Path $backend 'mvnw.cmd') -ArgumentList '-B', 'spring-boot:run' `
        -WorkingDirectory $backend -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput "$logDir\procureflow-dev-backend.log" -RedirectStandardError "$logDir\procureflow-dev-backend.log.err"
    $ready = $false
    for ($i = 0; $i -lt 90; $i++) {
        Start-Sleep -Seconds 2
        if ($app.HasExited) { break }
        try { if ((Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:$BackendPort/api/auth/csrf" -ErrorAction Stop).StatusCode -eq 200) { $ready = $true; break } } catch { }
    }
    if (-not $ready) {
        Write-Host 'The backend did not start. Last lines of its log:' -ForegroundColor Red
        Get-Content "$logDir\procureflow-dev-backend.log" -Tail 25 -ErrorAction SilentlyContinue
        exit 4
    }

    Write-Host "Starting the React app on http://localhost:$FrontendPort ..."
    $web = Start-Process -FilePath (Join-Path $env:SystemRoot 'System32\cmd.exe') `
        -ArgumentList '/c', 'npm.cmd', 'run', 'dev', '--', '--port', $FrontendPort, '--strictPort', '--host', 'localhost' `
        -WorkingDirectory $frontend -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput "$logDir\procureflow-dev-frontend.log" -RedirectStandardError "$logDir\procureflow-dev-frontend.log.err"
    $webReady = $false
    for ($i = 0; $i -lt 30; $i++) {
        Start-Sleep -Seconds 1
        if ($web.HasExited) { break }
        try { if ((Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:$FrontendPort/api/auth/csrf" -ErrorAction Stop).StatusCode -eq 200) { $webReady = $true; break } } catch { }
    }
    if (-not $webReady) { Write-Host 'The React app did not start. See its log in the temp folder.' -ForegroundColor Red; exit 4 }

    Write-Host ''
    Write-Host 'ProcureFlow is running:' -ForegroundColor Cyan
    Write-Host "  App (open this):  http://localhost:$FrontendPort"
    Write-Host "  Backend API:      http://localhost:$BackendPort"
    Read-Host 'Press Enter here to stop both' | Out-Null
}
finally {
    foreach ($started in @($web, $app)) {
        if ($started -and -not $started.HasExited) { & taskkill.exe /PID $started.Id /T /F | Out-Null }
    }
    foreach ($name in $saved.Keys) { [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process') }
}
