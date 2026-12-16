# Budget checks (Milestone 5). Loaded by verify-api.ps1.
# Initialize-TestBudgets runs FIRST in write mode so that the checks that need funds have enough.
# Test-Budgets WRITES allocation changes (each one adds an audit row) and restores the allocation.

# Makes sure each demo department has enough available budget for one run, by raising the allocation
# when needed (an audited Finance action, never a database edit). Sets $script:TestDepartments.
function Initialize-TestBudgets {
    param([string]$Password)

    Write-Section 'Test budget preparation (writes data)'
    $script:TestDepartments = $null
    $u = Connect-DemoUsers @('finance', 'employee.it', 'employee.hr') $Password
    if (-not $u) { return }

    $itMe = Invoke-Api $u['employee.it'] GET '/api/auth/me'
    $hrMe = Invoke-Api $u['employee.hr'] GET '/api/auth/me'
    if ($itMe.Status -ne 200 -or $hrMe.Status -ne 200) {
        Check 'Read the IT and HR department IDs' $false "me HTTP $($itMe.Status)/$($hrMe.Status)"
        return
    }
    $needs = @(
        @{ Name = 'IT'; Id = [long]$itMe.Json.department.id; Required = [decimal]150000.00 },
        @{ Name = 'HR'; Id = [long]$hrMe.Json.department.id; Required = [decimal]60000.00 }
    )
    foreach ($need in $needs) {
        $r = Invoke-Api $u['finance'] GET "/api/budgets/$($need.Id)"
        if ($r.Status -ne 200) {
            Check "Finance can read the $($need.Name) budget" $false (Http $r)
            return
        }
        $figures = Get-BudgetFigures $u['finance'] $need.Id
        if ($figures.Available -lt $need.Required) {
            $target = $figures.Committed + $need.Required
            $set = Set-Allocation $u['finance'] $need.Id $target 'API-VERIFY top-up so the checks have funds'
            Check "$($need.Name) budget topped up to have $($need.Required) available" ($set.Status -eq 200) (Http $set)
            if ($set.Status -ne 200) { return }
        }
        else {
            Check "$($need.Name) budget already has at least $($need.Required) available" $true
        }
    }
    $script:TestDepartments = [pscustomobject]@{ It = $needs[0].Id; Hr = $needs[1].Id }
}

function Test-Budgets {
    param([string]$Password)

    Write-Section 'Budget management (writes data)'
    $u = Connect-DemoUsers @('employee.it', 'manager1.it', 'finance', 'finance2') $Password
    if (-not $u) {
        Skip-Check 'All budget checks' 'a demo user could not log in (reported as FAIL above)'
        return
    }
    if (-not $script:TestDepartments) {
        Skip-Check 'All budget checks' 'the test budgets were not prepared (reported as FAIL above)'
        return
    }
    $itId = $script:TestDepartments.It
    $hrId = $script:TestDepartments.Hr
    $finance = $u['finance']

    # ----- Reading -----
    $r = Invoke-Api $u['employee.it'] GET '/api/budgets'
    Check 'An employee sees only their own department budget' ($r.Status -eq 200 -and $r.List.Count -eq 1 -and [long]$r.List[0].departmentId -eq $itId) (Http $r)
    $r = Invoke-Api $u['manager1.it'] GET "/api/budgets/$itId"
    Check 'A manager reads their department budget with allocated, committed and available' `
        ($r.Status -eq 200 -and $null -ne $r.Json.allocatedAmount -and $null -ne $r.Json.committedAmount -and
            (Test-Money $r.Json.availableAmount ([string]([decimal]$r.Json.allocatedAmount - [decimal]$r.Json.committedAmount)))) (Http $r)
    $other = Invoke-Api $u['manager1.it'] GET "/api/budgets/$hrId"
    $missing = Invoke-Api $u['manager1.it'] GET '/api/budgets/999999999'
    Check "Another department's budget gives the same 404 as a missing one" ($other.Status -eq 404 -and $missing.Status -eq 404 -and $other.Text -eq $missing.Text) "$(Http $other) / $(Http $missing)"
    $r = Invoke-Api $finance GET '/api/budgets'
    $deptIds = @($r.List | ForEach-Object { [long]$_.departmentId })
    Check 'Finance sees every department budget' ($r.Status -eq 200 -and $deptIds -contains $itId -and $deptIds -contains $hrId) (Http $r)
    $r = Invoke-Api $finance GET '/api/budgets/999999999'
    Check 'Finance gets 404 for a department without a budget' ($r.Status -eq 404) (Http $r)

    # ----- Who may change allocations -----
    $r = Set-Allocation $u['employee.it'] $itId 1000000 'Employee attempt'
    Check 'An employee cannot change an allocation (403)' ($r.Status -eq 403) (Http $r)
    $r = Set-Allocation $u['manager1.it'] $itId 1000000 'Manager attempt'
    Check 'A manager cannot change an allocation (403)' ($r.Status -eq 403) (Http $r)
    $r = Invoke-Api $u['manager1.it'] GET "/api/budgets/$itId/history"
    Check 'A manager cannot read the adjustment history (403)' ($r.Status -eq 403) (Http $r)
    $r = Invoke-Api $finance PUT "/api/budgets/$itId/allocation" -Body '{"allocatedAmount":1000000.00,"reason":"No CSRF"}'
    Check 'Changing an allocation without a CSRF token returns 403' ($r.Status -eq 403) (Http $r)

    # ----- Validation -----
    $start = Get-BudgetFigures $finance $itId
    $bad = @(
        @{ Name = 'a negative allocation';           Body = '{"allocatedAmount":-1.00,"reason":"x"}' },
        @{ Name = 'an allocation with 3 decimals';   Body = '{"allocatedAmount":1000.005,"reason":"x"}' },
        @{ Name = 'an allocation above the maximum'; Body = '{"allocatedAmount":100000000000000000.00,"reason":"x"}' },
        @{ Name = 'a blank reason';                  Body = '{"allocatedAmount":2000000.00,"reason":"  "}' },
        @{ Name = 'a missing reason';                Body = '{"allocatedAmount":2000000.00}' },
        @{ Name = 'a missing amount';                Body = '{"reason":"x"}' }
    )
    foreach ($case in $bad) {
        $r = Invoke-Api $finance PUT "/api/budgets/$itId/allocation" -Body $case.Body -WithCsrf
        Check "Rejects $($case.Name) (400)" ($r.Status -eq 400) (Http $r)
    }
    $r = Set-Allocation $finance $itId ($start.Committed - [decimal]0.01) 'Below committed'
    Check 'An allocation below the committed amount is refused (409)' ($r.Status -eq 409) (Http $r)
    $r = Set-Allocation $finance $itId $start.Allocated 'No change'
    Check 'An unchanged allocation is refused (409)' ($r.Status -eq 409) (Http $r)
    $r = Set-Allocation $finance 999999999 100 'No such department'
    Check 'An allocation for a department without a budget is 404' ($r.Status -eq 404) (Http $r)
    $now = Get-BudgetFigures $finance $itId
    Check 'None of the refused changes altered the budget' ($now.Allocated -eq $start.Allocated)

    # ----- Changing and restoring, with audit history -----
    $raised = $start.Allocated + [decimal]1.00
    try {
        $r = Set-Allocation $finance $itId $raised 'API-VERIFY raise by 1.00'
        Check 'Finance raises the allocation by 1.00 (200)' ($r.Status -eq 200 -and ([decimal]$r.Json.allocatedAmount -eq $raised) -and
            ([decimal]$r.Json.availableAmount -eq ($raised - $start.Committed))) (Http $r)
        $r = Set-Allocation $u['finance2'] $itId $start.Allocated 'API-VERIFY lower by 1.00'
        Check 'A second Finance user lowers it back, which is above committed (200)' ($r.Status -eq 200) (Http $r)
    }
    finally {
        $check = Get-BudgetFigures $finance $itId
        if ($check.Allocated -ne $start.Allocated) {
            $restore = Set-Allocation $finance $itId $start.Allocated 'API-VERIFY restore allocation'
            Check 'The original allocation is restored (200)' ($restore.Status -eq 200) (Http $restore)
        }
    }
    $history = Invoke-Api $finance GET "/api/budgets/$itId/history"
    $newest = $history.List | Select-Object -First 1
    $second = $history.List | Select-Object -Skip 1 -First 1
    Check 'History lists the newest change first with previous and new amounts and the user' `
        ($history.Status -eq 200 -and $newest.reason -eq 'API-VERIFY lower by 1.00' -and ([decimal]$newest.previousAllocatedAmount -eq $raised) -and
            ([decimal]$newest.newAllocatedAmount -eq $start.Allocated) -and $newest.actedBy.fullName -eq 'Finance Officer Two' -and
            $second.reason -eq 'API-VERIFY raise by 1.00' -and $second.actedBy.fullName -eq 'Finance Officer') (Http $history)
    Check 'The adjustment history contains no passwords or emails' ($history.Text -notmatch '(?i)password|hash|@')
    $r = Invoke-Api $finance GET '/api/budgets/999999999/history'
    Check 'History of a missing budget is 404' ($r.Status -eq 404) (Http $r)
}
