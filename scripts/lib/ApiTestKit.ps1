# Helpers shared by the API verification scripts. This file is loaded by verify-api.ps1; it does
# nothing when run on its own.
#
# Works in Windows PowerShell 5.1 and PowerShell 7. Keep this file ASCII-only: Windows PowerShell 5.1
# misreads other characters in scripts without a byte-order mark.
#
# How a "session" works here: each logged-in user is one object holding a cookie jar (so the session
# cookie is kept automatically) plus the CSRF token to send with POST and PUT requests.

# Named ApiBaseUrl, not BaseUrl: PowerShell variable names ignore case, and this file is dot-sourced into
# verify-api.ps1, whose -BaseUrl parameter would otherwise be silently overwritten by this default.
$script:ApiBaseUrl = 'http://localhost:8080'
$script:EmailDomain = '@procureflow.example'
$script:Passed = 0
$script:Failed = 0
$script:Skipped = 0
$script:CreatedRequestIds = New-Object System.Collections.Generic.List[string]

# Makes every record created by one run easy to recognise: titles start with "API-VERIFY <RunId>".
$script:RunId = (Get-Date -Format 'yyyyMMdd-HHmmss') + '-' + [guid]::NewGuid().ToString('N').Substring(0, 4)

function Initialize-ApiTestKit {
    param([string]$BaseUrl)
    $script:ApiBaseUrl = $BaseUrl.TrimEnd('/')
}

# ---------- Reporting ----------

function Write-Section {
    param([string]$Title)
    Write-Host ''
    Write-Host "== $Title ==" -ForegroundColor Cyan
}

# Records one result. Pass a true/false condition and, for failures, a short detail such as the HTTP
# status. Never put passwords, tokens or session IDs in the name or detail.
function Check {
    param([string]$Name, $Condition, [string]$Detail = '')
    if ($Condition) {
        $script:Passed++
        Write-Host "  [PASS] $Name" -ForegroundColor Green
    }
    else {
        $script:Failed++
        $suffix = ''
        if ($Detail) { $suffix = " ($Detail)" }
        Write-Host "  [FAIL] $Name$suffix" -ForegroundColor Red
    }
}

$script:SkippedChecks = New-Object System.Collections.Generic.List[string]

# A skip is never silent: it is counted, shown, and listed again in the summary with its reason.
function Skip-Check {
    param([string]$Name, [string]$Reason)
    $script:Skipped++
    $script:SkippedChecks.Add("$Name - $Reason")
    Write-Host "  [SKIP] $Name ($Reason)" -ForegroundColor Yellow
}

function Http {
    param($Response)
    return "HTTP $($Response.Status)"
}

function Show-Summary {
    Write-Host ''
    Write-Host "Passed: $script:Passed   Failed: $script:Failed   Skipped: $script:Skipped"
    foreach ($skipped in $script:SkippedChecks) {
        Write-Host "  skipped: $skipped" -ForegroundColor Yellow
    }
    if ($script:CreatedRequestIds.Count -gt 0) {
        Write-Host ('Purchase requests created (IDs): ' + ($script:CreatedRequestIds -join ', '))
        Write-Host "Their titles start with: API-VERIFY $script:RunId"
        Write-Host 'These requests, their approval history and any committed budget stay in the test database.'
    }
}

function Register-Created {
    param($Id)
    if ($Id) { $script:CreatedRequestIds.Add([string]$Id) }
}

# ---------- HTTP ----------

function New-ApiSession {
    return [pscustomobject]@{
        Web         = New-Object Microsoft.PowerShell.Commands.WebRequestSession
        CsrfHeader  = $null
        CsrfToken   = $null
        LoginStatus = $null
        SessionIdBeforeLogin = $null
    }
}

# Sends one request and always returns a result object, also for 4xx and 5xx answers.
# Status, Text (raw body), Json (object bodies), List (array bodies), Location, SetCookie.
# Add -WithCsrf to send the session's CSRF token (needed for POST, PUT and DELETE).
function Invoke-Api {
    param(
        [Parameter(Mandatory = $true)] $Session,
        [Parameter(Mandatory = $true)] [string] $Method,
        [Parameter(Mandatory = $true)] [string] $Path,
        [string] $Body,
        [string] $ContentType = 'application/json',
        [switch] $WithCsrf
    )

    $request = @{
        Uri             = $script:ApiBaseUrl + $Path
        Method          = $Method
        WebSession      = $Session.Web
        UseBasicParsing = $true
        ErrorAction     = 'Stop'
    }
    if ($WithCsrf) {
        $headers = @{}
        $headers[$Session.CsrfHeader] = $Session.CsrfToken
        $request.Headers = $headers
    }
    if ($PSBoundParameters.ContainsKey('Body')) {
        $request.Body = $Body
        $request.ContentType = $ContentType
    }

    $status = 0
    $text = ''
    $location = ''
    $setCookie = ''
    try {
        # Windows PowerShell 5.1 keeps every header passed with -Headers in the WebRequestSession, so a
        # CSRF header sent once would be sent again on every later request of that session, including
        # the ones meant to have no token. Start every request with no leftover headers.
        $Session.Web.Headers.Clear()
        $response = Invoke-WebRequest @request
        $status = [int]$response.StatusCode
        $text = [string]$response.Content
        $location = [string]$response.Headers['Location']
        $setCookie = [string]$response.Headers['Set-Cookie']
        $Session.Web.Headers.Clear()
    }
    catch {
        $errorResponse = $_.Exception.Response
        $Session.Web.Headers.Clear()
        if ($null -eq $errorResponse) { throw }   # no answer at all, for example connection refused
        $status = [int]$errorResponse.StatusCode
        $text = [string]$_.ErrorDetails.Message
        if (-not $text -and $PSVersionTable.PSVersion.Major -lt 6) {
            $stream = $errorResponse.GetResponseStream()
            if ($stream.CanSeek) { $stream.Position = 0 }
            $text = (New-Object System.IO.StreamReader($stream)).ReadToEnd()
        }
    }

    $json = $null
    $list = @()
    $trimmed = $text.Trim()
    if ($trimmed.StartsWith('{')) {
        try { $json = ConvertFrom-Json -InputObject $trimmed } catch { $json = $null }
    }
    elseif ($trimmed.StartsWith('[')) {
        try {
            $parsed = ConvertFrom-Json -InputObject $trimmed
            foreach ($item in $parsed) { $list += $item }
        }
        catch { $list = @() }
    }

    return [pscustomobject]@{
        Status    = $status
        Text      = $text
        Json      = $json
        List      = $list
        Location  = $location
        SetCookie = $setCookie
    }
}

# Fetches a fresh CSRF token and keeps it in the session. Call it after login and after logout,
# because both discard the old token.
function Update-Csrf {
    param($Session)
    $r = Invoke-Api -Session $Session -Method GET -Path '/api/auth/csrf'
    if ($r.Status -ne 200 -or -not $r.Json -or -not $r.Json.token) {
        throw "Could not get a CSRF token (HTTP $($r.Status))"
    }
    $Session.CsrfHeader = [string]$r.Json.headerName
    $Session.CsrfToken = [string]$r.Json.token
    return $r
}

# The value of the session cookie, used only to compare two values. Never print it.
function Get-SessionCookie {
    param($Session)
    $cookie = $Session.Web.Cookies.GetCookies([uri]$script:ApiBaseUrl)['JSESSIONID']
    if ($cookie) { return $cookie.Value }
    return $null
}

function Get-DemoEmail {
    param([string]$Name)
    return $Name + $script:EmailDomain
}

function Get-LoginBody {
    param([string]$Email, [string]$Password)
    return 'email=' + [uri]::EscapeDataString($Email) + '&password=' + [uri]::EscapeDataString($Password)
}

# Logs in the way a browser would: fetch a token, post the form with the token header, then fetch the
# fresh token. Returns the session; check its LoginStatus (200 means success).
function Connect-User {
    param([string]$Email, [string]$Password)
    $session = New-ApiSession
    $null = Update-Csrf $session
    $session.SessionIdBeforeLogin = Get-SessionCookie $session
    $login = Invoke-Api -Session $session -Method POST -Path '/api/auth/login' `
        -Body (Get-LoginBody $Email $Password) -ContentType 'application/x-www-form-urlencoded' -WithCsrf
    $session.LoginStatus = $login.Status
    if ($login.Status -eq 200) { $null = Update-Csrf $session }
    return $session
}

function Disconnect-User {
    param($Session)
    $null = Update-Csrf $Session
    return Invoke-Api -Session $Session -Method POST -Path '/api/auth/logout' -WithCsrf
}

# ---------- Building request bodies ----------
# JSON is written by hand so that numbers appear exactly as typed (for example 10.005 or 1.5).

function Get-ItemJson {
    param([string]$Name, [string]$Quantity, [string]$Price)
    return '{"itemName":"' + $Name + '","quantity":' + $Quantity + ',"unitPrice":' + $Price + '}'
}

function Get-RequestJson {
    param([string]$Title, [string[]]$Items, [string]$Extra = '')
    return '{"title":"' + $Title + '","justification":"Automated API verification","items":[' +
        ($Items -join ',') + ']' + $Extra + '}'
}

function Get-Title {
    param([string]$Label)
    return "API-VERIFY $script:RunId $Label"
}

# Creates a draft and remembers its ID for the report. Returns the response.
function New-Draft {
    param($Session, [string]$Label, [string[]]$Items, [string]$Extra = '')
    $r = Invoke-Api -Session $Session -Method POST -Path '/api/requests' -WithCsrf `
        -Body (Get-RequestJson (Get-Title $Label) $Items $Extra)
    if ($r.Status -eq 201 -and $r.Json) { Register-Created $r.Json.id }
    return $r
}

# ---------- Write-mode safety ----------

# Returns $null when it is safe to write through $BaseUrl, otherwise the reason it is not.
# run-api-verification.ps1 sets PROCUREFLOW_ISOLATED_TEST_APP to "<port>:<process id>" only after it has
# checked that the database name ends in _test and that the process listening on the port is the
# application it started itself. A port number alone proves nothing, so this is checked again here.
function Get-IsolationProblem {
    param([string]$BaseUrl)
    $port = ([uri]$BaseUrl).Port
    $proof = $env:PROCUREFLOW_ISOLATED_TEST_APP
    if (-not $proof) { return 'writes are only allowed through run-api-verification.ps1' }
    $parts = $proof -split ':'
    if ($parts.Count -ne 2 -or $parts[0] -ne [string]$port) { return 'the isolation proof is for a different port' }
    if ($port -eq 8080) { return 'port 8080 is the main application and is never accepted' }
    $listener = Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $listener) { return "nothing is listening on port $port" }
    if ([string]$listener.OwningProcess -ne $parts[1]) { return 'the process listening on the port is not the verified test application' }
    return $null
}

# ---------- Shared steps for the checks ----------

# Logs in every named demo user. A user who cannot log in is a FAIL, never a skip. Returns a hashtable
# name -> session, or $null if any login failed.
function Connect-DemoUsers {
    param([string[]]$Names, [string]$Password)
    $sessions = @{}
    $allIn = $true
    foreach ($name in $Names) {
        $session = Connect-User (Get-DemoEmail $name) $Password
        Check "Demo user $name can log in" ($session.LoginStatus -eq 200) "HTTP $($session.LoginStatus)"
        if ($session.LoginStatus -eq 200) { $sessions[$name] = $session } else { $allIn = $false }
    }
    if (-not $allIn) { return $null }
    return $sessions
}

# Creates a draft with one item and submits it. Returns the request ID, or $null (recorded as a FAIL).
function New-Submitted {
    param($Session, [string]$Label, [string]$Price)
    $created = New-Draft $Session $Label @((Get-ItemJson 'Item' '1' $Price))
    if ($created.Status -ne 201) { Check "Create request '$Label'" $false (Http $created); return $null }
    $id = [long]$created.Json.id
    $submit = Invoke-Api $Session POST "/api/requests/$id/submit" -WithCsrf
    if ($submit.Status -ne 200) { Check "Submit request '$Label'" $false "$(Http $submit) $($submit.Json.message)"; return $null }
    return $id
}

# Action is 'approve' or 'reject'. Text is the optional comment, or the reason for a rejection.
function Invoke-Decision {
    param($Session, $Id, [string]$Action, [string]$Expected, [string]$Text = '')
    $body = '{"expectedStatus":"' + $Expected + '"'
    if ($Text) {
        $field = 'comments'
        if ($Action -eq 'reject') { $field = 'reason' }
        $body += ',"' + $field + '":"' + $Text + '"'
    }
    $body += '}'
    return Invoke-Api $Session POST "/api/requests/$Id/$Action" -Body $body -WithCsrf
}

function Get-RequestStatus {
    param($Session, $Id)
    $r = Invoke-Api $Session GET "/api/requests/$Id"
    if ($r.Status -ne 200) { return "HTTP $($r.Status)" }
    return [string]$r.Json.status
}

function Get-HistoryActions {
    param($Session, $Id)
    $r = Invoke-Api $Session GET "/api/requests/$Id/history"
    return @($r.List | ForEach-Object { "$($_.action):$($_.previousStatus)>$($_.resultingStatus)" })
}

function Get-BudgetFigures {
    param($Session, $DepartmentId)
    $r = Invoke-Api $Session GET "/api/budgets/$DepartmentId"
    if ($r.Status -ne 200) { throw "Cannot read the budget of department $DepartmentId (HTTP $($r.Status))" }
    return [pscustomobject]@{
        Allocated = [decimal]$r.Json.allocatedAmount
        Committed = [decimal]$r.Json.committedAmount
        Available = [decimal]$r.Json.availableAmount
    }
}

function Format-Money {
    param([decimal]$Value)
    return $Value.ToString('0.00', [System.Globalization.CultureInfo]::InvariantCulture)
}

function Set-Allocation {
    param($Session, $DepartmentId, [decimal]$Amount, [string]$Reason)
    $body = '{"allocatedAmount":' + (Format-Money $Amount) + ',"reason":"' + $Reason + '"}'
    return Invoke-Api $Session PUT "/api/budgets/$DepartmentId/allocation" -Body $body -WithCsrf
}

# True when a JSON number equals the expected amount exactly, for example Test-Money $r.Json.totalAmount '4849.49'.
function Test-Money {
    param($Actual, [string]$Expected)
    if ($null -eq $Actual) { return $false }
    return ([decimal]$Actual -eq [decimal]$Expected)
}
