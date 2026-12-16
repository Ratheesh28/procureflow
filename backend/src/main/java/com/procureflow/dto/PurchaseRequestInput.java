package com.procureflow.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Body for creating or updating a draft. It holds only what a client may choose; requester,
 * department, status, total and timestamps are always set by the server.
 */
public record PurchaseRequestInput(
        @NotBlank @Size(max = 150) String title,
        @NotBlank @Size(max = 2000) String justification,
        // May be empty for a draft, but must be present so an update cannot wipe items by accident.
        @NotNull @Size(max = MAX_ITEMS) List<@NotNull @Valid ItemInput> items) {

    public static final int MAX_ITEMS = 50;
}
