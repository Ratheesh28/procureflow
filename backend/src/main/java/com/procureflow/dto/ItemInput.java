package com.procureflow.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** One line item as sent by the client. */
public record ItemInput(
        @NotBlank @Size(max = 150) String itemName,
        @NotNull @Positive Integer quantity,
        // 17 digits + 2 decimals fills DECIMAL(19,2). More decimals are rejected, never rounded.
        @NotNull @Positive @Digits(integer = 17, fraction = 2) BigDecimal unitPrice) {
}
