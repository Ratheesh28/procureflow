<#
.SYNOPSIS
    Asks for a password (hidden, twice) and prints its BCrypt hash for users.password_hash.

.DESCRIPTION
    Used to create accounts in a production database (docs/DEPLOYMENT.md). It connects to nothing and saves
    nothing. It uses the application JAR; build it first with scripts\build-production.ps1.

.EXAMPLE
    .\scripts\new-password-hash.ps1
#>
$ErrorActionPreference = 'Stop'
$jar = Join-Path (Split-Path -Parent $PSScriptRoot) 'backend\target\procureflow.jar'
if (-not (Test-Path $jar)) {
    Write-Host 'backend\target\procureflow.jar was not found. Run .\scripts\build-production.ps1 first.' -ForegroundColor Red
    exit 3
}
& java -cp $jar '-Dloader.main=com.procureflow.tools.PasswordHashTool' org.springframework.boot.loader.launch.PropertiesLauncher
exit $LASTEXITCODE
