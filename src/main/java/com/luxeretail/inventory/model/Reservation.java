package com.luxeretail.inventory.model;

import java.time.Instant;

public record Reservation(String orderId, String sku, String locationId, int quantity, Status status,
                          Instant createdAt, Instant updatedAt) {
    public enum Status { RESERVED, CONFIRMED, RELEASED }
}
