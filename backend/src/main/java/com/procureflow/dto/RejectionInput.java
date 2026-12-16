package com.procureflow.dto;

import com.procureflow.entity.RequestStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Rejecting. The reason is mandatory and is stored in the approval history. */
public record RejectionInput(
        @NotNull RequestStatus expectedStatus,
        @NotBlank @Size(max = 1000) String reason) {
}
