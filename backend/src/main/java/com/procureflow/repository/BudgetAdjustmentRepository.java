package com.procureflow.repository;

import java.util.List;

import com.procureflow.entity.BudgetAdjustment;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BudgetAdjustmentRepository extends JpaRepository<BudgetAdjustment, Long> {

    /** The adjustments of one budget, newest first. */
    List<BudgetAdjustment> findByDepartmentBudgetIdOrderByAdjustedAtDesc(Long departmentBudgetId);

    /** Same, with the acting user loaded for the response. Ties are broken by id, newest first. */
    @EntityGraph(attributePaths = "actingUser")
    @Query("select a from BudgetAdjustment a where a.departmentBudget.id = :budgetId "
            + "order by a.adjustedAt desc, a.id desc")
    List<BudgetAdjustment> findHistory(@Param("budgetId") Long budgetId);
}
