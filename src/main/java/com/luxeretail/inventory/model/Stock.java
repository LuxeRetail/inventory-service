package com.luxeretail.inventory.model;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;

public record Stock(String sku, String locationId, int onHandQty, int reservedQty, long version, Instant updatedAt) {
    @JsonProperty("availableQty")
    public int availableQty() {
        return onHandQty - reservedQty;
    }
}
