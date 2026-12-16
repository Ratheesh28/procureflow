package com.procureflow.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.procureflow.entity.PurchaseRequest;
import com.procureflow.entity.RequestStatus;

/** One row in the list of requests. */
public record PurchaseRequestSummary(Long id, String title, RequestStatus status, BigDecimal totalAmount,
        Instant createdAt, Instant updatedAt, Instant submittedAt) {

    public static PurchaseRequestSummary from(PurchaseRequest request) {
        return new PurchaseRequestSummary(request.getId(), request.getTitle(), request.getStatus(),
                request.getTotalAmount(), request.getCreatedAt(), request.getUpdatedAt(), request.getSubmittedAt());
    }
}
