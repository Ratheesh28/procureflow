package com.procureflow.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** Audit record of a change to a budget allocation: written once, never changed. */
@Entity
@Immutable
@Table(name = "budget_adjustments")
public class BudgetAdjustment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "department_budget_id", nullable = false, updatable = false)
    private DepartmentBudget departmentBudget;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "acting_user_id", nullable = false, updatable = false)
    private User actingUser;

    @Column(name = "previous_allocated_amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal previousAllocatedAmount;

    @Column(name = "new_allocated_amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal newAllocatedAmount;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Column(name = "adjusted_at", nullable = false, updatable = false)
    private Instant adjustedAt;

    /** Required by JPA. */
    protected BudgetAdjustment() {
    }

    public BudgetAdjustment(DepartmentBudget departmentBudget, User actingUser,
            BigDecimal previousAllocatedAmount, BigDecimal newAllocatedAmount, String reason) {
        this.departmentBudget = departmentBudget;
        this.actingUser = actingUser;
        this.previousAllocatedAmount = previousAllocatedAmount;
        this.newAllocatedAmount = newAllocatedAmount;
        this.reason = reason;
    }

    @PrePersist
    void onCreate() {
        adjustedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public Long getId() {
        return id;
    }

    public DepartmentBudget getDepartmentBudget() {
        return departmentBudget;
    }

    public User getActingUser() {
        return actingUser;
    }

    public BigDecimal getPreviousAllocatedAmount() {
        return previousAllocatedAmount;
    }

    public BigDecimal getNewAllocatedAmount() {
        return newAllocatedAmount;
    }

    public String getReason() {
        return reason;
    }

    public Instant getAdjustedAt() {
        return adjustedAt;
    }
}
