package com.procureflow.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.procureflow.entity.PurchaseRequest;
import com.procureflow.entity.RequestStatus;

/** A purchase request with its items. */
public record PurchaseRequestResponse(Long id, String title, String justification, RequestStatus status,
        BigDecimal totalAmount, UserSummary requester, CurrentUserResponse.DepartmentSummary department,
        Instant createdAt, Instant updatedAt, Instant submittedAt, List<ItemResponse> items) {

    /** Must be called inside a transaction: it reads lazily loaded relationships. */
    public static PurchaseRequestResponse from(PurchaseRequest request) {
        return new PurchaseRequestResponse(request.getId(), request.getTitle(), request.getJustification(),
                request.getStatus(), request.getTotalAmount(), UserSummary.from(request.getRequester()),
                new CurrentUserResponse.DepartmentSummary(request.getDepartment().getId(),
                        request.getDepartment().getName()),
                request.getCreatedAt(), request.getUpdatedAt(), request.getSubmittedAt(),
                request.getItems().stream().map(ItemResponse::from).toList());
    }
}
