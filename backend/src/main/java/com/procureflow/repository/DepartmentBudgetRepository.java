package com.procureflow.repository;

import java.util.Optional;

import com.procureflow.entity.DepartmentBudget;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DepartmentBudgetRepository extends JpaRepository<DepartmentBudget, Long> {

    Optional<DepartmentBudget> findByDepartmentId(Long departmentId);
}
