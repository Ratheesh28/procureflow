package com.procureflow.dto;

import java.math.BigDecimal;

import com.procureflow.entity.PurchaseRequestItem;

public record ItemResponse(Long id, String itemName, int quantity, BigDecimal unitPrice, BigDecimal lineTotal) {

    public static ItemResponse from(PurchaseRequestItem item) {
        return new ItemResponse(item.getId(), item.getItemName(), item.getQuantity(), item.getUnitPrice(),
                item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity())));
    }
}
