# Purchase request checks (Milestone 4). Loaded by verify-api.ps1.
# WRITES to the database the application uses: it creates drafts and submits one request.
# Nothing is approved, and no budget is committed. Nothing is deleted.

function Test-PurchaseRequests {
    param([string]$Password)

    Write-Section 'Purchase requests (writes data)'

    $users = Connect-DemoUsers @('employee.it', 'employee.hr', 'manager1.it', 'manager.hr', 'finance') $Password
    if (-not $users) {
        Skip-Check 'All purchase request checks' 'a demo user could not log in (reported as FAIL above)'
        return
    }
    $owner = $users['employee.it']
    $otherEmployee = $users['employee.hr']
    $itManager = $users['manager1.it']
    $hrManager = $users['manager.hr']
    $finance = $users['finance']

    # ----- Create, read, update -----
    $items = @(
        (Get-ItemJson 'Laptop stand' '3' '1250.50'),
        (Get-ItemJson 'USB-C cable' '2' '499.00'),
        (Get-ItemJson 'Hub' '1' '99.99')
    )
    $created = New-Draft $owner 'A' $items
    Check 'Create a draft with 3 items returns 201 and a Location' `
        ($created.Status -eq 201 -and $created.Location -match '/api/requests/\d+$') (Http $created)
    if ($created.Status -ne 201) {
        Skip-Check 'Remaining purchase request checks' 'draft could not be created'
        return
    }
    $id = $created.Json.id
    Check 'New request is a DRAFT owned by the employee, in IT' `
        ($created.Json.status -eq 'DRAFT' -and $created.Json.requester.fullName -eq 'IT Employee' -and $created.Json.department.name -eq 'IT')
    Check 'Backend total is 4849.49 (3 x 1250.50 + 2 x 499.00 + 99.99)' (Test-Money $created.Json.totalAmount '4849.49') "total $($created.Json.totalAmount)"
    Check 'Line totals are calculated by the backend' ((Test-Money $created.Json.items[0].lineTotal '3751.50') -and $created.Json.items.Count -eq 3)

    $r = Invoke-Api $owner GET "/api/requests/$id"
    Check 'Retrieve the created request' ($r.Status -eq 200 -and $r.Json.id -eq $id -and $r.Json.items.Count -eq 3) (Http $r)

    $forged = New-Draft $owner 'client-fields' @((Get-ItemJson 'Pen' '1' '10.00')) `
        ',"status":"APPROVED","totalAmount":1,"requesterId":999999,"departmentId":999999'
    Check 'Client-supplied status, total, requester and department are ignored' `
        ($forged.Status -eq 201 -and $forged.Json.status -eq 'DRAFT' -and (Test-Money $forged.Json.totalAmount '10.00') -and $forged.Json.department.name -eq 'IT') (Http $forged)

    $newItems = @((Get-ItemJson 'Chair' '2' '3000.00'), (Get-ItemJson 'Lamp' '1' '250.25'))
    $r = Invoke-Api $owner PUT "/api/requests/$id" -WithCsrf -Body (Get-RequestJson (Get-Title 'A edited') $newItems)
    Check 'Update the draft returns 200 with a recalculated total of 6250.25' `
        ($r.Status -eq 200 -and (Test-Money $r.Json.totalAmount '6250.25') -and $r.Json.items.Count -eq 2) (Http $r)
    $r = Invoke-Api $owner GET "/api/requests/$id"
    Check 'The update is stored (2 items, total 6250.25)' ((Test-Money $r.Json.totalAmount '6250.25') -and $r.Json.items.Count -eq 2)

    $list = Invoke-Api $owner GET '/api/requests'
    $ids = @($list.List | ForEach-Object { [long]$_.id })
    $newestFirst = $true
    for ($i = 1; $i -lt $ids.Count; $i++) { if ($ids[$i] -ge $ids[$i - 1]) { $newestFirst = $false } }
    Check 'List shows own requests, newest first' ($list.Status -eq 200 -and $ids -contains [long]$id -and $newestFirst) (Http $list)

    # ----- Validation -----
    $invalidCases = @(
        @{ Name = 'quantity 0';                Items = @((Get-ItemJson 'Pen' '0' '10.00')) },
        @{ Name = 'negative quantity';         Items = @((Get-ItemJson 'Pen' '-1' '10.00')) },
        @{ Name = 'fractional quantity (1.5)'; Items = @((Get-ItemJson 'Pen' '1.5' '10.00')) },
        @{ Name = 'price 0';                   Items = @((Get-ItemJson 'Pen' '1' '0')) },
        @{ Name = 'negative price';            Items = @((Get-ItemJson 'Pen' '1' '-5.00')) },
        @{ Name = 'price with 3 decimals';     Items = @((Get-ItemJson 'Pen' '1' '10.005')) },
        @{ Name = 'price with 18 digits';      Items = @((Get-ItemJson 'Pen' '1' '100000000000000000')) },
        @{ Name = 'blank item name';           Items = @((Get-ItemJson ' ' '1' '10.00')) },
        @{ Name = 'a total above the maximum'; Items = @((Get-ItemJson 'Pen' '2' '99999999999999999.99')) },
        @{ Name = '51 items';                  Items = @(1..51 | ForEach-Object { Get-ItemJson "Item $_" '1' '1.00' }) }
    )
    foreach ($case in $invalidCases) {
        $r = New-Draft $owner 'invalid' $case.Items
        Check "Rejects $($case.Name) with 400" ($r.Status -eq 400) (Http $r)
    }
    $r = Invoke-Api $owner POST '/api/requests' -WithCsrf -Body '{"title":"   ","justification":"x","items":[]}'
    Check 'Rejects a blank title with 400' ($r.Status -eq 400) (Http $r)
    $r = Invoke-Api $owner POST '/api/requests' -WithCsrf -Body '{"title":'
    Check 'Rejects malformed JSON with 400' ($r.Status -eq 400) (Http $r)

    # ----- Empty draft, insufficient budget -----
    $empty = New-Draft $owner 'empty' @()
    Check 'An empty draft can be created (total 0)' ($empty.Status -eq 201 -and (Test-Money $empty.Json.totalAmount '0')) (Http $empty)
    if ($empty.Status -eq 201) {
        $r = Invoke-Api $owner POST "/api/requests/$($empty.Json.id)/submit" -WithCsrf
        Check 'Submitting an empty request is rejected (409)' ($r.Status -eq 409) (Http $r)
    }

    $big = New-Draft $owner 'too-expensive' @((Get-ItemJson 'Data centre' '1' '100000000000.00'))
    if ($big.Status -eq 201) {
        $bigId = $big.Json.id
        $r = Invoke-Api $owner POST "/api/requests/$bigId/submit" -WithCsrf
        Check 'Submitting above the available budget is rejected (409 Insufficient)' `
            ($r.Status -eq 409 -and $r.Json.message -match 'Insufficient') (Http $r)
        $after = Invoke-Api $owner GET "/api/requests/$bigId"
        $bigHistory = Invoke-Api $owner GET "/api/requests/$bigId/history"
        Check 'After a failed submission the request is still a DRAFT with no history' `
            ($after.Json.status -eq 'DRAFT' -and $null -eq $after.Json.submittedAt -and $bigHistory.List.Count -eq 0)
        $r = Invoke-Api $itManager GET "/api/requests/$bigId"
        Check 'A draft stays private even after a failed submission (manager gets 404)' ($r.Status -eq 404) (Http $r)
    }
    else {
        Skip-Check 'Insufficient budget checks' "expensive draft not created ($(Http $big))"
    }
    Skip-Check 'Missing departmental budget (409)' 'every demo department has a budget; covered by unit tests'

    # ----- Draft privacy and anonymous access -----
    $anonymous = New-ApiSession
    $r = Invoke-Api $anonymous GET "/api/requests/$id"
    Check 'Anonymous request for a purchase request returns 401' ($r.Status -eq 401) (Http $r)

    $missing = Invoke-Api $owner GET '/api/requests/999999999'
    Check 'A request that does not exist returns 404' ($missing.Status -eq 404) (Http $missing)
    $viewers = @(
        @{ Name = 'another employee (HR)'; Session = $otherEmployee },
        @{ Name = 'the IT manager';        Session = $itManager },
        @{ Name = 'the HR manager';        Session = $hrManager },
        @{ Name = 'Finance';               Session = $finance }
    )
    foreach ($viewer in $viewers) {
        $r = Invoke-Api $viewer.Session GET "/api/requests/$id"
        Check "Private draft is hidden from $($viewer.Name): 404, same answer as a missing one" `
            ($r.Status -eq 404 -and $r.Json.message -eq $missing.Json.message) (Http $r)
    }
    $r = Invoke-Api $itManager GET "/api/requests/$id/history"
    Check 'History of a private draft is hidden too (404)' ($r.Status -eq 404) (Http $r)
    $r = Invoke-Api $otherEmployee PUT "/api/requests/$id" -WithCsrf -Body (Get-RequestJson (Get-Title 'hijack') @())
    Check "Another user cannot edit someone's draft (404)" ($r.Status -eq 404) (Http $r)
    $r = Invoke-Api $otherEmployee POST "/api/requests/$id/submit" -WithCsrf
    Check "Another user cannot submit someone's draft (404)" ($r.Status -eq 404) (Http $r)

    # ----- Submission -----
    # First the refused attempt: logged in (the session cookie is sent) but with no CSRF token in any
    # place. Invoke-Api sends no header, query or form token unless -WithCsrf is given, and clears
    # headers that PowerShell 5.1 would otherwise keep in the session from earlier requests. The refusal
    # must change nothing, which is checked before the valid submission is tried.
    $r = Invoke-Api $owner POST "/api/requests/$id/submit"
    Check 'Authenticated submit without a CSRF token returns 403' ($r.Status -eq 403) (Http $r)
    $untouched = Invoke-Api $owner GET "/api/requests/$id"
    $noHistory = Invoke-Api $owner GET "/api/requests/$id/history"
    $stillDraft = ($untouched.Status -eq 200 -and $untouched.Json.status -eq 'DRAFT' -and $null -eq $untouched.Json.submittedAt)
    Check 'The refused submission left the request a DRAFT, not submitted' $stillDraft "status $($untouched.Json.status)"
    Check 'The refused submission created no history entry' ($noHistory.Status -eq 200 -and $noHistory.List.Count -eq 0) "$($noHistory.List.Count) entries"
    if (-not $stillDraft) {
        Skip-Check 'Valid submission, repeated submission and visibility checks' 'the refused submission changed the request (reported as FAIL above)'
        return
    }

    $r = Invoke-Api $owner POST "/api/requests/$id/submit" -WithCsrf
    Check 'Submit a valid request returns 200 with status PENDING_MANAGER' `
        ($r.Status -eq 200 -and $r.Json.status -eq 'PENDING_MANAGER' -and $null -ne $r.Json.submittedAt) (Http $r)
    Check 'Total is still 6250.25 after submission' (Test-Money $r.Json.totalAmount '6250.25')

    $history = Invoke-Api $owner GET "/api/requests/$id/history"
    $entry = $history.List | Select-Object -First 1
    Check 'History has one SUBMIT entry (DRAFT to PENDING_MANAGER) by the employee' `
        ($history.Status -eq 200 -and $history.List.Count -eq 1 -and $entry.action -eq 'SUBMIT' -and
            $entry.previousStatus -eq 'DRAFT' -and $entry.resultingStatus -eq 'PENDING_MANAGER' -and $entry.actedBy.fullName -eq 'IT Employee') (Http $history)

    $r = Invoke-Api $owner POST "/api/requests/$id/submit" -WithCsrf
    Check 'Repeated submission is rejected (409)' ($r.Status -eq 409) (Http $r)
    $r = Invoke-Api $owner PUT "/api/requests/$id" -WithCsrf -Body (Get-RequestJson (Get-Title 'too late') $newItems)
    Check 'Editing after submission is rejected (409)' ($r.Status -eq 409) (Http $r)
    $history = Invoke-Api $owner GET "/api/requests/$id/history"
    $current = Invoke-Api $owner GET "/api/requests/$id"
    Check 'Still exactly one history entry and still PENDING_MANAGER' ($history.List.Count -eq 1 -and $current.Json.status -eq 'PENDING_MANAGER')

    # ----- Who can see a submitted request -----
    $r = Invoke-Api $itManager GET "/api/requests/$id"
    Check 'IT manager can read the submitted IT request' ($r.Status -eq 200 -and $r.Json.status -eq 'PENDING_MANAGER') (Http $r)
    $r = Invoke-Api $itManager GET "/api/requests/$id/history"
    Check 'IT manager can read its history' ($r.Status -eq 200 -and $r.List.Count -eq 1) (Http $r)
    $r = Invoke-Api $hrManager GET "/api/requests/$id"
    Check 'HR manager cannot read the IT request (404)' ($r.Status -eq 404) (Http $r)
    $r = Invoke-Api $hrManager GET "/api/requests/$id/history"
    Check 'HR manager cannot read its history (404)' ($r.Status -eq 404) (Http $r)
    $r = Invoke-Api $otherEmployee GET "/api/requests/$id"
    Check 'An employee from another department cannot read it (404)' ($r.Status -eq 404) (Http $r)
    $r = Invoke-Api $finance GET "/api/requests/$id"
    Check 'Finance can read the submitted request' ($r.Status -eq 200) (Http $r)
    $r = Invoke-Api $finance GET "/api/requests/$id/history"
    Check 'Finance can read its history' ($r.Status -eq 200 -and $r.List.Count -eq 1) (Http $r)
    $r = Invoke-Api $itManager PUT "/api/requests/$id" -WithCsrf -Body (Get-RequestJson (Get-Title 'manager edit') $newItems)
    Check 'A manager who can read it still cannot edit it (403)' ($r.Status -eq 403) (Http $r)
    $r = Invoke-Api $itManager POST "/api/requests/$id/submit" -WithCsrf
    Check 'A manager who can read it still cannot submit it (403)' ($r.Status -eq 403) (Http $r)

    foreach ($session in @($owner, $otherEmployee, $itManager, $hrManager, $finance)) {
        $null = Disconnect-User $session
    }
}
