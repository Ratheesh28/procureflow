# Authentication checks (Milestone 3). Loaded by verify-api.ps1.
# These only log in, call /me and log out; they write nothing to the database.

function Test-Authentication {
    param([string]$Password)

    Write-Section 'Authentication'
    $email = Get-DemoEmail 'employee.it'
    $formType = 'application/x-www-form-urlencoded'
    $junkPassword = 'wrong-' + [guid]::NewGuid().ToString('N')
    $anonymous = New-ApiSession

    $csrf = Update-Csrf $anonymous
    Check 'Public CSRF endpoint returns 200 with a token' ($csrf.Status -eq 200) (Http $csrf)
    Check 'Session cookie is HttpOnly and SameSite=Lax' `
        (($csrf.SetCookie -match 'HttpOnly') -and ($csrf.SetCookie -match 'SameSite=Lax')) 'check Set-Cookie flags'

    $r = Invoke-Api $anonymous GET '/api/auth/me'
    Check 'Unauthenticated GET /me returns 401' ($r.Status -eq 401) (Http $r)

    $r = Invoke-Api $anonymous POST '/api/auth/login' -Body (Get-LoginBody $email $junkPassword) -ContentType $formType
    Check 'Login without CSRF token returns 403' ($r.Status -eq 403) (Http $r)

    $r = Invoke-Api $anonymous POST '/api/auth/login' -Body (Get-LoginBody $email $junkPassword) -ContentType $formType -WithCsrf
    Check 'Wrong password returns 401 "Invalid email or password"' `
        ($r.Status -eq 401 -and $r.Json.message -eq 'Invalid email or password') (Http $r)

    $unknown = 'nobody-' + [guid]::NewGuid().ToString('N') + $script:EmailDomain
    $r = Invoke-Api $anonymous POST '/api/auth/login' -Body (Get-LoginBody $unknown $junkPassword) -ContentType $formType -WithCsrf
    Check 'Unknown email gives the same 401 message (does not reveal which accounts exist)' `
        ($r.Status -eq 401 -and $r.Json.message -eq 'Invalid email or password') (Http $r)

    $employee = Connect-User $email $Password
    Check 'Valid employee login returns 200' ($employee.LoginStatus -eq 200) "HTTP $($employee.LoginStatus)"
    if ($employee.LoginStatus -ne 200) {
        Write-Host '         Likely causes: the demo password is not the one the demo users were created with,' -ForegroundColor Yellow
        Write-Host '         or the demo users do not exist in the database this app uses (README step 6).' -ForegroundColor Yellow
        Skip-Check 'Remaining authentication checks' 'valid login failed'
        return
    }
    Check 'Login issues a new session ID (session fixation protection)' `
        ((Get-SessionCookie $employee) -ne $employee.SessionIdBeforeLogin) 'session ID unchanged'

    $me = Invoke-Api $employee GET '/api/auth/me'
    Check 'GET /me returns the logged-in employee, role and department' `
        ($me.Status -eq 200 -and $me.Json.email -eq $email -and $me.Json.role -eq 'EMPLOYEE' -and $me.Json.department.name -eq 'IT') (Http $me)
    Check 'GET /me never contains password data' ($me.Text -notmatch '(?i)password|hash') 'password data in response'

    $again = Invoke-Api $employee GET '/api/auth/me'
    $own = Invoke-Api $employee GET '/api/requests'
    Check 'Session persists across requests' ($again.Status -eq 200 -and $own.Status -eq 200) "me HTTP $($again.Status), list HTTP $($own.Status)"

    $r = Invoke-Api $employee POST '/api/auth/logout'
    $stillIn = Invoke-Api $employee GET '/api/auth/me'
    Check 'Logout without CSRF token returns 403 and keeps the session' ($r.Status -eq 403 -and $stillIn.Status -eq 200) "logout HTTP $($r.Status), me HTTP $($stillIn.Status)"

    $null = Update-Csrf $employee
    $r = Invoke-Api $employee POST '/api/auth/logout' -WithCsrf
    Check 'Logout with the fresh token returns 204' ($r.Status -eq 204) (Http $r)
    $gone = Invoke-Api $employee GET '/api/auth/me'
    Check 'After logout the old session no longer works (401)' ($gone.Status -eq 401) (Http $gone)
}
