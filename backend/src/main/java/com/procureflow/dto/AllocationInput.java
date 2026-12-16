package com.procureflow.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** A new allocation for a department. At most 2 decimals, and it must fit DECIMAL(19,2). */
public record AllocationInput(
        @NotNull @PositiveOrZero @Digits(integer = 17, fraction = 2) BigDecimal allocatedAmount,
        @NotBlank @Size(max = 500) String reason) {
}
