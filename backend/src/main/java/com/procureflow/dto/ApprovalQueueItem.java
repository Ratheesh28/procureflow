package com.procureflow.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.procureflow.entity.PurchaseRequest;
import com.procureflow.entity.RequestStatus;

/** One line of an approval queue. Items are left out; open the request for those. */
public record ApprovalQueueItem(Long id, String title, RequestStatus status, BigDecimal totalAmount,
        UserSummary requester, CurrentUserResponse.DepartmentSummary department, Instant submittedAt) {

    /** Must be called inside a transaction: it reads lazily loaded relationships. */
    public static ApprovalQueueItem from(PurchaseRequest request) {
        return new ApprovalQueueItem(request.getId(), request.getTitle(), request.getStatus(),
                request.getTotalAmount(), UserSummary.from(request.getRequester()),
                new CurrentUserResponse.DepartmentSummary(request.getDepartment().getId(),
                        request.getDepartment().getName()),
                request.getSubmittedAt());
    }
}
