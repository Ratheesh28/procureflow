package com.procureflow.repository;

import java.util.List;
import java.util.Optional;

import com.procureflow.entity.PurchaseRequest;
import com.procureflow.entity.RequestStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PurchaseRequestRepository extends JpaRepository<PurchaseRequest, Long> {

    /** A user's own requests, newest first. */
    List<PurchaseRequest> findByRequesterIdOrderByCreatedAtDesc(Long requesterId);

    /** For a manager: requests of one department in a given status. */
    List<PurchaseRequest> findByDepartmentIdAndStatus(Long departmentId, RequestStatus status);

    /** For Finance: requests across all departments in a given status. */
    List<PurchaseRequest> findByStatus(RequestStatus status);

    /** A manager's queue: their department's requests waiting for a manager, not their own. Oldest first. */
    @EntityGraph(attributePaths = { "requester", "department" })
    @Query("select r from PurchaseRequest r where r.status = com.procureflow.entity.RequestStatus.PENDING_MANAGER "
            + "and r.department.id = :departmentId and r.requester.id <> :actorId "
            + "order by r.submittedAt asc, r.id asc")
    List<PurchaseRequest> findAwaitingManager(@Param("departmentId") Long departmentId,
            @Param("actorId") Long actorId);

    /** Finance's queue: every department's requests waiting for Finance, not their own. Oldest first. */
    @EntityGraph(attributePaths = { "requester", "department" })
    @Query("select r from PurchaseRequest r where r.status = com.procureflow.entity.RequestStatus.PENDING_FINANCE "
            + "and r.requester.id <> :actorId order by r.submittedAt asc, r.id asc")
    List<PurchaseRequest> findAwaitingFinance(@Param("actorId") Long actorId);

    /**
     * SELECT ... FOR UPDATE: other transactions asking for the same row wait until this one ends.
     * Only works inside a transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PurchaseRequest r where r.id = :id")
    Optional<PurchaseRequest> findByIdForUpdate(@Param("id") Long id);
}
