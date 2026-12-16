<#
.SYNOPSIS
    Builds the production JAR: the React application packaged inside the Spring Boot application.

.DESCRIPTION
    1. npm ci and npm run build in frontend\
    2. Maven package with the "production" profile, which copies frontend\dist into the JAR
    Result: backend\target\procureflow.jar. No database is contacted and no tests are run
    (use scripts\run-tests.ps1 and "npm test" for those).

.EXAMPLE
    .\scripts\build-production.ps1
#>
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

function Invoke-Step {
    param([string]$Directory, [string]$Command, [string[]]$Arguments)
    Push-Location $Directory
    try {
        & $Command @Arguments
        if ($LASTEXITCODE -ne 0) { Write-Host "Failed: $Command $Arguments" -ForegroundColor Red; exit 4 }
    }
    finally { Pop-Location }
}

$frontend = Join-Path $root 'frontend'
$backend = Join-Path $root 'backend'
Invoke-Step $frontend 'npm.cmd' @('ci', '--no-audit', '--no-fund')
Invoke-Step $frontend 'npm.cmd' @('run', 'build')
Invoke-Step $backend (Join-Path $backend 'mvnw.cmd') @('-B', '-q', '-Pproduction', '-Dmaven.test.skip=true', 'clean', 'package')

Write-Host "Built $(Join-Path $backend 'target\procureflow.jar')" -ForegroundColor Green
