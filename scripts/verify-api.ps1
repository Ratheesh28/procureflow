<#
.SYNOPSIS
    Checks the running ProcureFlow API with real HTTP requests (login, CSRF, sessions, purchase requests).

.DESCRIPTION
    Handles the session cookie and CSRF tokens for you. Prompts for the demo users' password, so it is
    never typed into a chat or stored in a file.

    Without -IncludeWrites only the authentication checks run. They write nothing.
    With -IncludeWrites the purchase request, approval and budget checks run too. They create requests,
    approve and reject them, COMMIT BUDGET and change allocations in the database of the application at
    -BaseUrl. That is only allowed for the isolated test application that run-api-verification.ps1
    starts on the _test database: the script refuses otherwise, and there is no override.

    Exit code: 0 all checks passed, 1 a check failed, 2 the application could not be reached.

.PARAMETER BaseUrl
    Address of the running application. Default http://localhost:8080.

.PARAMETER Password
    The demo users' password as a SecureString. If omitted, SEED_PASSWORD from this window is used, or
    you are asked for it.

.PARAMETER IncludeWrites
    Also run the checks that create purchase requests.

.EXAMPLE
    .\scripts\verify-api.ps1
    Read-only authentication checks against http://localhost:8080.

.EXAMPLE
    .\scripts\verify-api.ps1 -BaseUrl http://localhost:8081 -IncludeWrites
    Everything, against an application started on port 8081.
#>
param(
    [string] $BaseUrl = 'http://localhost:8080',
    [securestring] $Password,
    [switch] $IncludeWrites
)

$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'lib\ApiTestKit.ps1')
. (Join-Path $PSScriptRoot 'checks\Authentication.ps1')
. (Join-Path $PSScriptRoot 'checks\PurchaseRequests.ps1')
. (Join-Path $PSScriptRoot 'checks\Approvals.ps1')
. (Join-Path $PSScriptRoot 'checks\Budgets.ps1')
# To add checks for a new feature: create scripts\checks\<Feature>.ps1 with a Test-<Feature> function,
# load it here, and call it below.

Initialize-ApiTestKit -BaseUrl $BaseUrl

# Write checks run only against the isolated test application started by run-api-verification.ps1.
# A port number alone is not proof, so the launcher's proof is checked here and there is no override.
if ($IncludeWrites) {
    $problem = Get-IsolationProblem -BaseUrl $BaseUrl
    if ($problem) {
        Write-Host "Refusing to run the write checks: $problem." -ForegroundColor Red
        Write-Host 'Use .\scripts\run-api-verification.ps1, which starts an isolated app on the _test database.' -ForegroundColor Red
        exit 3
    }
}

Write-Host "Verifying the application at $BaseUrl"
try {
    $probe = Invoke-Api -Session (New-ApiSession) -Method GET -Path '/api/auth/csrf'
}
catch {
    Write-Host "Cannot reach $BaseUrl. Is the application running?" -ForegroundColor Red
    exit 2
}
if ($probe.Status -ne 200) {
    Write-Host "The application answered HTTP $($probe.Status) at /api/auth/csrf. Expected 200." -ForegroundColor Red
    exit 2
}

if (-not $Password) {
    if ($env:SEED_PASSWORD) {
        Write-Host 'Using SEED_PASSWORD from this PowerShell window as the demo password.'
        $plainPassword = $env:SEED_PASSWORD
    }
    else {
        $secure = Read-Host 'Demo user password (typed hidden)' -AsSecureString
        $plainPassword = [Net.NetworkCredential]::new('', $secure).Password
    }
}
else {
    $plainPassword = [Net.NetworkCredential]::new('', $Password).Password
}

Test-Authentication -Password $plainPassword

if ($IncludeWrites) {
    Write-Host ''
    Write-Host "WRITE MODE: creating requests, approvals and budget changes in the test database used by $BaseUrl." -ForegroundColor Yellow
    # Each section runs on its own; an unexpected error is a FAIL, never a quiet stop.
    $sections = @(
        @{ Name = 'Test budget preparation'; Run = { Initialize-TestBudgets -Password $plainPassword } },
        @{ Name = 'Purchase requests'; Run = { Test-PurchaseRequests -Password $plainPassword } },
        @{ Name = 'Approvals'; Run = { Test-Approvals -Password $plainPassword } },
        @{ Name = 'Budget management'; Run = { Test-Budgets -Password $plainPassword } }
    )
    foreach ($section in $sections) {
        try { & $section.Run }
        catch { Check "$($section.Name) finished without an unexpected error" $false $_.Exception.Message }
    }
}
else {
    Write-Host ''
    Write-Host 'Purchase request checks not run (they write data). Add -IncludeWrites to run them.'
}

Show-Summary
if ($script:Failed -gt 0) { exit 1 }
exit 0
