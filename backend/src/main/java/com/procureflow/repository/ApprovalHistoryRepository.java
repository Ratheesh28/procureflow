package com.procureflow.repository;

import java.util.List;

import com.procureflow.entity.ApprovalHistory;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ApprovalHistoryRepository extends JpaRepository<ApprovalHistory, Long> {

    /** The history of one request, oldest first. */
    @EntityGraph(attributePaths = "actingUser")
    List<ApprovalHistory> findByPurchaseRequestIdOrderByActedAtAsc(Long purchaseRequestId);
}
