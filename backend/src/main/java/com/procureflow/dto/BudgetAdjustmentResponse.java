package com.procureflow.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.procureflow.entity.BudgetAdjustment;

public record BudgetAdjustmentResponse(Long id, BigDecimal previousAllocatedAmount,
        BigDecimal newAllocatedAmount, String reason, UserSummary actedBy, Instant adjustedAt) {

    public static BudgetAdjustmentResponse from(BudgetAdjustment adjustment) {
        return new BudgetAdjustmentResponse(adjustment.getId(), adjustment.getPreviousAllocatedAmount(),
                adjustment.getNewAllocatedAmount(), adjustment.getReason(),
                UserSummary.from(adjustment.getActingUser()), adjustment.getAdjustedAt());
    }
}
