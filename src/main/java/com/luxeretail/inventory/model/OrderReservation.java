package com.luxeretail.inventory.model;

import java.util.Map;

public record OrderReservation(String id, String orderId, String locationId, Map<String, Integer> items,
                               Reservation.Status status) {}
