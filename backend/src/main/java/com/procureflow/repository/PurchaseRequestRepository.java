package com.procureflow.repository;

import java.util.List;

import com.procureflow.entity.PurchaseRequest;
import com.procureflow.entity.RequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PurchaseRequestRepository extends JpaRepository<PurchaseRequest, Long> {

    /** A user's own requests, newest first. */
    List<PurchaseRequest> findByRequesterIdOrderByCreatedAtDesc(Long requesterId);

    /** For a manager: requests of one department in a given status. */
    List<PurchaseRequest> findByDepartmentIdAndStatus(Long departmentId, RequestStatus status);

    /** For Finance: requests across all departments in a given status. */
    List<PurchaseRequest> findByStatus(RequestStatus status);
}
