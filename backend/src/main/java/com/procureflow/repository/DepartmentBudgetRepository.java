package com.procureflow.repository;

import java.util.List;
import java.util.Optional;

import com.procureflow.entity.DepartmentBudget;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DepartmentBudgetRepository extends JpaRepository<DepartmentBudget, Long> {

    Optional<DepartmentBudget> findByDepartmentId(Long departmentId);

    /** For reading only (no lock), with the department loaded. */
    @EntityGraph(attributePaths = "department")
    Optional<DepartmentBudget> findWithDepartmentByDepartmentId(Long departmentId);

    /** For Finance: every budget, by department name. */
    @EntityGraph(attributePaths = "department")
    @Query("select b from DepartmentBudget b order by b.department.name, b.id")
    List<DepartmentBudget> findAllWithDepartment();

    /**
     * SELECT ... FOR UPDATE on the budget row. Final approval and allocation changes both use this
     * query, so they run one after the other. The row is read fresh from the database: call this before
     * anything else loads the same budget in the transaction, because Hibernate keeps an already loaded
     * copy as it was. Only works inside a transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from DepartmentBudget b where b.department.id = :departmentId")
    Optional<DepartmentBudget> findByDepartmentIdForUpdate(@Param("departmentId") Long departmentId);
}
