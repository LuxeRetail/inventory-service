package com.luxeretail.inventory.service;

import static org.springframework.http.HttpStatus.NOT_FOUND;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.luxeretail.inventory.repository.InventoryRepository;

/** Permanently removes a warehouse that holds nothing. */
@Service
public class LocationRemovalService {
    public static class LocationInUseException extends RuntimeException {
        LocationInUseException(String message) { super(message); }
    }

    private final InventoryRepository repository;
    private final String checkoutLocationId;

    public LocationRemovalService(InventoryRepository repository,
                                  @Value("${inventory.default-location}") String checkoutLocationId) {
        this.repository = repository;
        this.checkoutLocationId = checkoutLocationId;
    }

    public void remove(String locationId) {
        if (checkoutLocationId.equals(locationId)) {
            throw new LocationInUseException("This warehouse fills online orders and cannot be deleted.");
        }
        if (!repository.locationExists(locationId)) {
            throw new ResponseStatusException(NOT_FOUND, "Inventory location was not found.");
        }
        var rows = repository.findAllStock().stream().filter(row -> row.locationId().equals(locationId)).toList();
        if (rows.stream().anyMatch(row -> row.onHandQty() > 0 || row.reservedQty() > 0)) {
            throw new LocationInUseException("The warehouse still holds stock. Set its stock to zero first.");
        }
        for (var row : rows) {
            if (!repository.deleteEmptyStock(row.sku(), locationId)) {
                throw new LocationInUseException("Stock changed while deleting. Refresh and try again.");
            }
        }
        repository.deleteLocation(locationId);
    }
}
