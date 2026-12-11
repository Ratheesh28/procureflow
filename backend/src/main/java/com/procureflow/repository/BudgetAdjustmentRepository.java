package com.procureflow.repository;

import java.util.List;

import com.procureflow.entity.BudgetAdjustment;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BudgetAdjustmentRepository extends JpaRepository<BudgetAdjustment, Long> {

    /** The adjustments of one budget, newest first. */
    List<BudgetAdjustment> findByDepartmentBudgetIdOrderByAdjustedAtDesc(Long departmentBudgetId);
}
