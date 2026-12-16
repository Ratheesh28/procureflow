# Approval workflow checks (Milestone 5). Loaded by verify-api.ps1.
# WRITES to the database the application uses: creates, submits, approves and rejects requests, and
# COMMITS budget (approved totals stay committed). Only runs against the isolated test application.
# Assertions compare committed amounts before and after, so they hold on every repeated run.

function Test-Approvals {
    param([string]$Password)

    Write-Section 'Approvals (writes data, commits budget in the test database)'

    $names = @('employee.it', 'manager1.it', 'manager2.it', 'employee.hr', 'manager.hr', 'manager2.hr', 'finance', 'finance2')
    $u = Connect-DemoUsers $names $Password
    if (-not $u) {
        Skip-Check 'All approval checks' 'a demo user could not log in (reported as FAIL above)'
        return
    }
    if (-not $script:TestDepartments) {
        Skip-Check 'All approval checks' 'the test budgets were not prepared (reported as FAIL above)'
        return
    }
    $itId = $script:TestDepartments.It
    $hrId = $script:TestDepartments.Hr
    $finance = $u['finance']
    $pm = 'PENDING_MANAGER'
    $pf = 'PENDING_FINANCE'

    # ----- A. Manager-only approval: below the limit and exactly at it -----
    $itBefore = Get-BudgetFigures $finance $itId
    $a1 = New-Submitted $u['employee.it'] 'A1 below limit' '5000.00'
    $a2 = New-Submitted $u['employee.it'] 'A2 exactly 10000.00' '10000.00'
    if (-not $a1 -or -not $a2) { Skip-Check 'Scenario A' 'a request could not be created (reported as FAIL above)'; return }

    $queue = Invoke-Api $u['manager1.it'] GET '/api/approvals/pending'
    $queueIds = @($queue.List | ForEach-Object { [long]$_.id })
    Check 'IT manager queue lists both new requests' ($queue.Status -eq 200 -and $queueIds -contains $a1 -and $queueIds -contains $a2) (Http $queue)
    $item = $queue.List | Where-Object { [long]$_.id -eq $a1 } | Select-Object -First 1
    Check 'Queue item shows PENDING_MANAGER, total, requester and department without items' `
        ($item.status -eq $pm -and (Test-Money $item.totalAmount '5000.00') -and $item.requester.fullName -eq 'IT Employee' -and
            $item.department.name -eq 'IT' -and $null -eq $item.items)
    $times = @($queue.List | ForEach-Object { [datetimeoffset]::Parse([string]$_.submittedAt) })
    $oldestFirst = $true
    for ($i = 1; $i -lt $times.Count; $i++) { if ($times[$i] -lt $times[$i - 1]) { $oldestFirst = $false } }
    Check 'Queue is sorted oldest first' $oldestFirst
    $hrQueue = Invoke-Api $u['manager.hr'] GET '/api/approvals/pending'
    Check "HR manager's queue does not contain IT requests" ($hrQueue.Status -eq 200 -and (@($hrQueue.List | ForEach-Object { [long]$_.id }) -notcontains $a1))
    $financeQueue = Invoke-Api $finance GET '/api/approvals/pending'
    Check "Finance's queue does not contain manager-stage requests" ($financeQueue.Status -eq 200 -and (@($financeQueue.List | ForEach-Object { [long]$_.id }) -notcontains $a1))
    $r = Invoke-Api $u['employee.it'] GET '/api/approvals/pending'
    Check 'An employee cannot open the approval queue (403)' ($r.Status -eq 403) (Http $r)

    $r = Invoke-Api $u['manager1.it'] POST "/api/requests/$a1/approve" -Body '{"expectedStatus":"PENDING_MANAGER"}'
    Check 'Approve without CSRF token returns 403' ($r.Status -eq 403) (Http $r)
    $r = Invoke-Decision $u['employee.it'] $a1 'approve' $pm
    Check 'An employee cannot approve (403)' ($r.Status -eq 403) (Http $r)
    $r = Invoke-Decision $u['manager1.it'] $a1 'approve' $pm 'Looks fine'
    Check 'Manager approves a 5000.00 request: APPROVED (200)' ($r.Status -eq 200 -and $r.Json.status -eq 'APPROVED') (Http $r)
    $r = Invoke-Decision $u['manager2.it'] $a2 'approve' $pm
    Check 'Another manager approves exactly 10000.00: APPROVED, no Finance step (200)' ($r.Status -eq 200 -and $r.Json.status -eq 'APPROVED') (Http $r)
    $itAfter = Get-BudgetFigures $finance $itId
    Check 'Committed budget grew by exactly 15000.00 (5000.00 + 10000.00)' `
        (($itAfter.Committed - $itBefore.Committed) -eq [decimal]15000.00) "grew by $($itAfter.Committed - $itBefore.Committed)"
    Check 'Allocation unchanged by approvals' ($itAfter.Allocated -eq $itBefore.Allocated)
    $r = Invoke-Decision $u['manager1.it'] $a1 'approve' $pm
    Check 'Repeated approval of an APPROVED request is rejected (409)' ($r.Status -eq 409) (Http $r)
    $r = Invoke-Decision $u['manager1.it'] $a1 'reject' $pm 'Too late'
    Check 'Rejecting an APPROVED request is rejected (409)' ($r.Status -eq 409) (Http $r)
    $itRepeat = Get-BudgetFigures $finance $itId
    Check 'Repeated approval committed nothing more' ($itRepeat.Committed -eq $itAfter.Committed)
    $actions = Get-HistoryActions $u['employee.it'] $a1
    Check 'History of A1: SUBMIT then APPROVE with the approver' `
        ($actions.Count -eq 2 -and $actions[0] -eq 'SUBMIT:DRAFT>PENDING_MANAGER' -and $actions[1] -eq 'APPROVE:PENDING_MANAGER>APPROVED')
    $h = Invoke-Api $u['employee.it'] GET "/api/requests/$a1/history"
    Check 'History records who approved and the comment' ($h.List[1].actedBy.fullName -eq 'IT Manager One' -and $h.List[1].comments -eq 'Looks fine')

    # ----- B. Above the limit: Manager, then Finance -----
    $itBefore = Get-BudgetFigures $finance $itId
    $b1 = New-Submitted $u['employee.it'] 'B1 above limit 10000.01' '10000.01'
    if (-not $b1) { Skip-Check 'Scenario B' 'request could not be created (reported as FAIL above)'; return }

    $r = Invoke-Decision $finance $b1 'approve' $pm
    Check 'Finance cannot approve before the Manager (403)' ($r.Status -eq 403) (Http $r)
    $r = Invoke-Decision $u['manager.hr'] $b1 'approve' $pm
    Check "Another department's manager gets 404" ($r.Status -eq 404) (Http $r)
    $missing = Invoke-Decision $u['manager.hr'] 999999999 'approve' $pm
    Check 'That 404 is identical to the answer for a request that does not exist' ($r.Text -eq $missing.Text)
    $r = Invoke-Decision $u['manager1.it'] $b1 'approve' $pf
    Check 'A wrong expectedStatus is refused (409) and changes nothing' ($r.Status -eq 409 -and (Get-RequestStatus $u['employee.it'] $b1) -eq $pm) (Http $r)
    $r = Invoke-Api $u['manager1.it'] POST "/api/requests/$b1/approve" -Body '{"expectedStatus":"DRAFT"}' -WithCsrf
    Check 'expectedStatus DRAFT is invalid input (400)' ($r.Status -eq 400) (Http $r)

    $r = Invoke-Decision $u['manager1.it'] $b1 'approve' $pm
    Check 'Manager approval of 10000.01 moves it to PENDING_FINANCE (200)' ($r.Status -eq 200 -and $r.Json.status -eq $pf) (Http $r)
    $mid = Get-BudgetFigures $finance $itId
    Check 'Nothing is committed after the Manager step' ($mid.Committed -eq $itBefore.Committed)
    $r = Invoke-Decision $u['manager2.it'] $b1 'approve' $pm
    Check 'A second manager approval is refused: Finance is next (403)' ($r.Status -eq 403) (Http $r)
    $r = Invoke-Decision $u['manager1.it'] $b1 'approve' $pf
    Check 'A manager cannot approve at the Finance stage (403)' ($r.Status -eq 403) (Http $r)
    $queue = Invoke-Api $finance GET '/api/approvals/pending'
    Check "Finance's queue now lists it" ($queue.Status -eq 200 -and (@($queue.List | ForEach-Object { [long]$_.id }) -contains $b1))
    $queue = Invoke-Api $u['manager1.it'] GET '/api/approvals/pending'
    Check "The manager's queue no longer lists it" (@($queue.List | ForEach-Object { [long]$_.id }) -notcontains $b1)
    $r = Invoke-Decision $finance $b1 'approve' $pm
    Check 'Finance with the stale stage PENDING_MANAGER is refused (409)' ($r.Status -eq 409) (Http $r)
    $r = Invoke-Decision $finance $b1 'approve' $pf 'Budget confirmed'
    Check 'Finance approves: APPROVED (200)' ($r.Status -eq 200 -and $r.Json.status -eq 'APPROVED') (Http $r)
    $end = Get-BudgetFigures $finance $itId
    Check 'Budget committed exactly 10000.01 at the final approval' (($end.Committed - $itBefore.Committed) -eq [decimal]10000.01) "grew by $($end.Committed - $itBefore.Committed)"
    $r = Invoke-Decision $finance $b1 'approve' $pf
    Check 'Repeated Finance approval is rejected (409)' ($r.Status -eq 409) (Http $r)
    $r = Invoke-Decision $u['finance2'] $b1 'approve' $pf
    Check 'A different Finance user cannot approve it again (409)' ($r.Status -eq 409) (Http $r)
    $again = Get-BudgetFigures $finance $itId
    Check 'Budget committed once only' ($again.Committed -eq $end.Committed)
    $actions = Get-HistoryActions $u['employee.it'] $b1
    Check 'History of B1: SUBMIT, APPROVE (to Finance), APPROVE (final)' `
        ($actions.Count -eq 3 -and $actions[1] -eq 'APPROVE:PENDING_MANAGER>PENDING_FINANCE' -and $actions[2] -eq 'APPROVE:PENDING_FINANCE>APPROVED')

    # ----- C. Self-approval: nobody decides on their own request -----
    $c1 = New-Submitted $u['manager1.it'] 'C1 manager own request' '700.00'
    if ($c1) {
        $r = Invoke-Decision $u['manager1.it'] $c1 'approve' $pm
        Check 'A manager cannot approve their own request (403)' ($r.Status -eq 403) (Http $r)
        $r = Invoke-Decision $u['manager1.it'] $c1 'reject' $pm 'My own'
        Check 'A manager cannot reject their own request (403)' ($r.Status -eq 403) (Http $r)
        $r = Invoke-Decision $u['manager2.it'] $c1 'approve' $pm
        Check "The other IT manager can approve the manager's request (200)" ($r.Status -eq 200 -and $r.Json.status -eq 'APPROVED') (Http $r)
    }
    $c2 = New-Submitted $finance 'C2 finance own request' '10000.01'
    if ($c2) {
        $r = Invoke-Decision $finance $c2 'approve' $pm
        Check "Finance cannot approve the manager stage of its own request (403)" ($r.Status -eq 403) (Http $r)
        $r = Invoke-Decision $u['manager.hr'] $c2 'approve' $pm
        Check "The HR manager approves the Finance user's request to PENDING_FINANCE (200)" ($r.Status -eq 200 -and $r.Json.status -eq $pf) (Http $r)
        $r = Invoke-Decision $finance $c2 'approve' $pf
        Check 'A Finance user cannot approve their own request (403)' ($r.Status -eq 403) (Http $r)
        $r = Invoke-Decision $finance $c2 'reject' $pf 'My own'
        Check 'A Finance user cannot reject their own request (403)' ($r.Status -eq 403) (Http $r)
        $queue = Invoke-Api $finance GET '/api/approvals/pending'
        Check "A Finance user's own request is not in their queue" (@($queue.List | ForEach-Object { [long]$_.id }) -notcontains $c2)
        $queue = Invoke-Api $u['finance2'] GET '/api/approvals/pending'
        Check "It is in the other Finance user's queue" (@($queue.List | ForEach-Object { [long]$_.id }) -contains $c2)
        $r = Invoke-Decision $u['finance2'] $c2 'approve' $pf
        Check 'The second Finance user gives the final approval (200)' ($r.Status -eq 200 -and $r.Json.status -eq 'APPROVED') (Http $r)
    }
    $c3 = New-Submitted $u['manager.hr'] 'C3 hr manager own request' '300.00'
    if ($c3) {
        $r = Invoke-Decision $u['manager.hr'] $c3 'approve' $pm
        Check 'The HR manager cannot approve their own request (403)' ($r.Status -eq 403) (Http $r)
        $r = Invoke-Decision $u['manager2.hr'] $c3 'approve' $pm
        Check 'The second HR manager approves it (200)' ($r.Status -eq 200 -and $r.Json.status -eq 'APPROVED') (Http $r)
    }

    # ----- D. Rejection -----
    $itBefore = Get-BudgetFigures $finance $itId
    $d1 = New-Submitted $u['employee.it'] 'D1 manager rejects' '300.00'
    if ($d1) {
        $r = Invoke-Api $u['manager1.it'] POST "/api/requests/$d1/reject" -Body '{"expectedStatus":"PENDING_MANAGER","reason":"   "}' -WithCsrf
        Check 'A blank rejection reason is invalid (400)' ($r.Status -eq 400) (Http $r)
        $r = Invoke-Api $u['manager1.it'] POST "/api/requests/$d1/reject" -Body '{"expectedStatus":"PENDING_MANAGER"}' -WithCsrf
        Check 'A missing rejection reason is invalid (400)' ($r.Status -eq 400) (Http $r)
        $r = Invoke-Decision $u['manager.hr'] $d1 'reject' $pm 'Not mine'
        Check "Another department's manager cannot reject (404)" ($r.Status -eq 404) (Http $r)
        $r = Invoke-Decision $finance $d1 'reject' $pm 'Skipping the manager'
        Check 'Finance cannot reject at the manager stage (403)' ($r.Status -eq 403) (Http $r)
        $r = Invoke-Decision $u['manager1.it'] $d1 'reject' $pm 'Not needed this quarter'
        Check 'Manager rejects with a reason: REJECTED (200)' ($r.Status -eq 200 -and $r.Json.status -eq 'REJECTED') (Http $r)
        $h = Invoke-Api $u['employee.it'] GET "/api/requests/$d1/history"
        Check 'History keeps the rejection reason and the rejecting manager' `
            ($h.List.Count -eq 2 -and $h.List[1].action -eq 'REJECT' -and $h.List[1].comments -eq 'Not needed this quarter' -and $h.List[1].actedBy.fullName -eq 'IT Manager One')
        $r = Invoke-Decision $u['manager2.it'] $d1 'reject' $pm 'Again'
        Check 'Rejecting twice is refused (409)' ($r.Status -eq 409) (Http $r)
        $r = Invoke-Decision $u['manager2.it'] $d1 'approve' $pm
        Check 'A rejected request cannot be approved (409)' ($r.Status -eq 409) (Http $r)
    }
    $d2 = New-Submitted $u['employee.it'] 'D2 finance rejects' '12000.00'
    if ($d2) {
        $null = Invoke-Decision $u['manager1.it'] $d2 'approve' $pm
        $r = Invoke-Decision $u['finance2'] $d2 'reject' $pf 'Over plan'
        Check 'Finance rejects at its stage: REJECTED (200)' ($r.Status -eq 200 -and $r.Json.status -eq 'REJECTED') (Http $r)
    }
    $itEnd = Get-BudgetFigures $finance $itId
    Check 'Rejections committed nothing' ($itEnd.Committed -eq $itBefore.Committed)

    # ----- E. Insufficient budget at final approval (temporary, restored allocation) -----
    $original = Get-BudgetFigures $finance $itId
    $temporary = $original.Committed + [decimal]1000.00
    $set = Set-Allocation $finance $itId $temporary 'API-VERIFY temporary allocation'
    Check 'Finance sets a temporary allocation of committed + 1000.00 (200)' ($set.Status -eq 200 -and (Test-Money $set.Json.availableAmount '1000.00')) (Http $set)
    try {
        if ($set.Status -eq 200) {
            $e1 = New-Submitted $u['employee.it'] 'E1 affordable 600.00' '600.00'
            $e2 = New-Submitted $u['employee.it'] 'E2 unaffordable once E1 is approved' '600.00'
            if ($e1 -and $e2) {
                $before = Get-BudgetFigures $finance $itId
                $r = Invoke-Decision $u['manager1.it'] $e1 'approve' $pm
                Check 'First 600.00 request is approved (200)' ($r.Status -eq 200 -and $r.Json.status -eq 'APPROVED') (Http $r)
                $r = Invoke-Decision $u['manager1.it'] $e2 'approve' $pm
                Check 'Second 600.00 request fails at final approval: 409 Insufficient departmental budget' `
                    ($r.Status -eq 409 -and $r.Json.message -eq 'Insufficient departmental budget') (Http $r)
                Check 'The failed approval leaves it PENDING_MANAGER with only its SUBMIT history' `
                    ((Get-RequestStatus $u['employee.it'] $e2) -eq $pm -and (Get-HistoryActions $u['employee.it'] $e2).Count -eq 1)
                $after = Get-BudgetFigures $finance $itId
                Check 'Only the first request was committed (600.00)' (($after.Committed - $before.Committed) -eq [decimal]600.00) "grew by $($after.Committed - $before.Committed)"
                $null = Invoke-Decision $u['manager1.it'] $e2 'reject' $pm 'Budget exhausted'
            }
            else {
                Skip-Check 'Insufficient budget checks' 'the requests could not be created (reported as FAIL above)'
            }
        }
        else {
            Skip-Check 'Insufficient budget checks' 'the temporary allocation could not be set (reported as FAIL above)'
        }
    }
    finally {
        # Always put the allocation back, also when a check above threw an error. It can never go below
        # the committed amount, so if the original is lower than that, use the committed amount.
        $now = Get-BudgetFigures $finance $itId
        $target = $original.Allocated
        if ($target -lt $now.Committed) { $target = $now.Committed }
        if ($now.Allocated -ne $target) {
            $restore = Set-Allocation $finance $itId $target 'API-VERIFY restore allocation'
            Check 'The original allocation is restored (200)' ($restore.Status -eq 200) (Http $restore)
        }
    }

    # ----- F. Missing budget cannot be tested here: every demo department has one -----
    Skip-Check 'Final approval with a missing departmental budget (409)' 'every demo department has a budget; covered by ApprovalServiceTests'
}
