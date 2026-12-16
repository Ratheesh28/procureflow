package com.procureflow.dto;

import java.math.BigDecimal;

import com.procureflow.entity.DepartmentBudget;

/** Available = allocated - committed. Pending requests reserve nothing, so they are not in these numbers. */
public record BudgetResponse(Long departmentId, String departmentName, BigDecimal allocatedAmount,
        BigDecimal committedAmount, BigDecimal availableAmount) {

    /** Must be called inside a transaction: it reads the lazily loaded department. */
    public static BudgetResponse from(DepartmentBudget budget) {
        return new BudgetResponse(budget.getDepartment().getId(), budget.getDepartment().getName(),
                budget.getAllocatedAmount(), budget.getCommittedAmount(),
                budget.getAllocatedAmount().subtract(budget.getCommittedAmount()));
    }
}
