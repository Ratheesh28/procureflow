package com.procureflow.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import com.procureflow.dto.AllocationInput;
import com.procureflow.dto.BudgetAdjustmentResponse;
import com.procureflow.dto.BudgetResponse;
import com.procureflow.entity.BudgetAdjustment;
import com.procureflow.entity.DepartmentBudget;
import com.procureflow.entity.Role;
import com.procureflow.entity.User;
import com.procureflow.exception.BusinessRuleException;
import com.procureflow.exception.InvalidInputException;
import com.procureflow.exception.ResourceNotFoundException;
import com.procureflow.repository.BudgetAdjustmentRepository;
import com.procureflow.repository.DepartmentBudgetRepository;
import com.procureflow.security.AuthenticatedUser;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reading budgets and changing allocations.
 *
 * <p>Allocation changes lock the same budget row (findByDepartmentIdForUpdate) as final approval, so the two
 * never interleave: whichever runs second sees the other's committed result. The allocation never goes below
 * the committed amount. Budgets are not created here.
 */
@Service
public class BudgetService {

    private static final String NOT_FOUND = "Budget not found";

    private final DepartmentBudgetRepository budgets;
    private final BudgetAdjustmentRepository adjustments;
    private final CurrentUserService currentUsers;

    public BudgetService(DepartmentBudgetRepository budgets, BudgetAdjustmentRepository adjustments,
            CurrentUserService currentUsers) {
        this.budgets = budgets;
        this.adjustments = adjustments;
        this.currentUsers = currentUsers;
    }

    /** Finance: every budget. Everyone else: their own department's, if it has one. */
    @Transactional(readOnly = true)
    public List<BudgetResponse> list(AuthenticatedUser sessionUser) {
        User actor = currentUsers.require(sessionUser);
        List<DepartmentBudget> found;
        if (actor.getRole() == Role.FINANCE) {
            found = budgets.findAllWithDepartment();
        }
        else {
            Optional<DepartmentBudget> own = budgets.findWithDepartmentByDepartmentId(actor.getDepartment().getId());
            found = own.map(List::of).orElse(List.of());
        }
        return found.stream().map(BudgetResponse::from).toList();
    }

    /** Someone else's department, or a department without a budget, gives the same 404. */
    @Transactional(readOnly = true)
    public BudgetResponse get(AuthenticatedUser sessionUser, Long departmentId) {
        User actor = currentUsers.require(sessionUser);
        return BudgetResponse.from(findVisible(actor, departmentId));
    }

    @PreAuthorize("hasRole('FINANCE')")
    @Transactional(readOnly = true)
    public List<BudgetAdjustmentResponse> history(AuthenticatedUser sessionUser, Long departmentId) {
        currentUsers.require(sessionUser);
        DepartmentBudget budget = budgets.findByDepartmentId(departmentId)
                .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
        return adjustments.findHistory(budget.getId()).stream().map(BudgetAdjustmentResponse::from).toList();
    }

    /** Lock the budget, check, change it and write the audit row, all or nothing. */
    @PreAuthorize("hasRole('FINANCE')")
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public BudgetResponse adjustAllocation(AuthenticatedUser sessionUser, Long departmentId, AllocationInput input) {
        User actor = currentUsers.require(sessionUser);
        String reason = input.reason() == null ? "" : input.reason().strip();
        if (reason.isEmpty()) {
            throw new InvalidInputException("A reason is required to change an allocation");
        }
        BigDecimal newAmount = input.allocatedAmount().setScale(2); // throws instead of rounding

        DepartmentBudget budget = budgets.findByDepartmentIdForUpdate(departmentId)
                .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
        // From here on the committed amount cannot change until this transaction ends.
        if (newAmount.compareTo(budget.getCommittedAmount()) < 0) {
            throw new BusinessRuleException("The allocation cannot be below the amount already committed");
        }
        BigDecimal previous = budget.getAllocatedAmount();
        if (newAmount.compareTo(previous) == 0) {
            throw new BusinessRuleException("The allocation is unchanged");
        }

        budget.setAllocatedAmount(newAmount);
        budgets.flush();
        adjustments.save(new BudgetAdjustment(budget, actor, previous, newAmount, reason));
        adjustments.flush();
        return BudgetResponse.from(budget);
    }

    private DepartmentBudget findVisible(User actor, Long departmentId) {
        if (actor.getRole() != Role.FINANCE && !actor.getDepartment().getId().equals(departmentId)) {
            throw new ResourceNotFoundException(NOT_FOUND);
        }
        return budgets.findWithDepartmentByDepartmentId(departmentId)
                .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
    }
}
