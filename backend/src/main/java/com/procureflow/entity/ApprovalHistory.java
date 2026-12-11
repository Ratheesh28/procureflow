package com.procureflow.entity;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Audit record: written once, never changed. */
@Entity
@Immutable
@Table(name = "approval_history")
public class ApprovalHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_request_id", nullable = false, updatable = false)
    private PurchaseRequest purchaseRequest;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "acting_user_id", nullable = false, updatable = false)
    private User actingUser;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "action", nullable = false, updatable = false, length = 20)
    private WorkflowAction action;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "previous_status", nullable = false, updatable = false, length = 20)
    private RequestStatus previousStatus;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "resulting_status", nullable = false, updatable = false, length = 20)
    private RequestStatus resultingStatus;

    /** Required for a rejection, optional otherwise. */
    @Column(name = "comments", updatable = false, length = 1000)
    private String comments;

    @Column(name = "acted_at", nullable = false, updatable = false)
    private Instant actedAt;

    /** Required by JPA. */
    protected ApprovalHistory() {
    }

    public ApprovalHistory(PurchaseRequest purchaseRequest, User actingUser, WorkflowAction action,
            RequestStatus previousStatus, RequestStatus resultingStatus, String comments) {
        this.purchaseRequest = purchaseRequest;
        this.actingUser = actingUser;
        this.action = action;
        this.previousStatus = previousStatus;
        this.resultingStatus = resultingStatus;
        this.comments = comments;
    }

    @PrePersist
    void onCreate() {
        actedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public Long getId() {
        return id;
    }

    public PurchaseRequest getPurchaseRequest() {
        return purchaseRequest;
    }

    public User getActingUser() {
        return actingUser;
    }

    public WorkflowAction getAction() {
        return action;
    }

    public RequestStatus getPreviousStatus() {
        return previousStatus;
    }

    public RequestStatus getResultingStatus() {
        return resultingStatus;
    }

    public String getComments() {
        return comments;
    }

    public Instant getActedAt() {
        return actedAt;
    }
}
