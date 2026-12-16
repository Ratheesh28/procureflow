package com.procureflow.dto;

import com.procureflow.entity.RequestStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Approving. expectedStatus is the stage the approver was looking at (PENDING_MANAGER or
 * PENDING_FINANCE); if the request has moved on, the approval is refused instead of applied.
 */
public record ApprovalInput(
        @NotNull RequestStatus expectedStatus,
        @Size(max = 1000) String comments) {
}
