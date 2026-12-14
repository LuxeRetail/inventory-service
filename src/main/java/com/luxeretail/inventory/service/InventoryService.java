package com.luxeretail.inventory.service;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.luxeretail.inventory.model.Location;
import com.luxeretail.inventory.model.Reservation;
import com.luxeretail.inventory.model.Reservation.Status;
import com.luxeretail.inventory.model.Stock;
import com.luxeretail.inventory.repository.InventoryRepository;

@Service
public class InventoryService {
    static final int MAX_ATTEMPTS = 20;
    private final InventoryRepository repository;
    private final com.luxeretail.inventory.catalog.ProductCatalog catalog;

    public InventoryService(InventoryRepository repository, com.luxeretail.inventory.catalog.ProductCatalog catalog) {
        this.repository = repository;
        this.catalog = catalog;
    }

    public Location saveLocation(String id, String name, String countryCode, String timezone) {
        try {
            ZoneId.of(timezone);
        } catch (DateTimeException invalidZone) {
            throw new ResponseStatusException(BAD_REQUEST, "Use a valid time zone such as Asia/Colombo.");
        }
        return repository.saveLocation(new Location(id, name, countryCode, timezone, "ACTIVE"));
    }

    public java.util.List<Location> locations() {
        return repository.findLocations().stream()
                .sorted(java.util.Comparator.comparing(Location::locationId))
                .toList();
    }

    public java.util.List<Stock> allStock() {
        return repository.findAllStock().stream()
                .sorted(java.util.Comparator.comparing(Stock::sku).thenComparing(Stock::locationId))
                .toList();
    }

    public Stock stock(String sku, String locationId) {
        return repository.findStock(sku, locationId).orElseThrow(
                () -> new ResponseStatusException(NOT_FOUND, "Stock was not configured for this SKU and location."));
    }

    public Stock setStock(String sku, String locationId, int onHandQty, long expectedVersion) {
        if (!repository.locationExists(locationId)) {
            throw new ResponseStatusException(NOT_FOUND, "Inventory location was not found.");
        }
        var current = repository.findStock(sku, locationId);
        // Units left on an archived item must still be removable, so only adding stock asks the catalog.
        if (current.isEmpty() || onHandQty > current.get().onHandQty()) {
            catalog.requireStockable(sku);
        }
        long version = current.map(Stock::version).orElse(0L);
        int reserved = current.map(Stock::reservedQty).orElse(0);
        if (version != expectedVersion || onHandQty < reserved) {
            throw conflict("Stock changed or the requested total is below reserved stock.");
        }
        var updated = new Stock(sku, locationId, onHandQty, reserved, version + 1, Instant.now());
        if (!repository.saveStock(updated, version)) {
            throw conflict("Stock changed. Read its current version and retry.");
        }
        return updated;
    }

    public Reservation reserve(String orderId, String sku, String locationId, int quantity) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            var prior = repository.findReservation(orderId, sku, locationId);
            if (prior.isPresent()) {
                return matchQuantity(prior.get(), quantity);
            }
            if (attempt == 0) { catalog.requireSellable(sku); }
            var current = stock(sku, locationId);
            if (current.availableQty() < quantity) {
                // A duplicate request may have reserved the last units after the first read.
                return repository.findReservation(orderId, sku, locationId)
                        .map(reservation -> matchQuantity(reservation, quantity))
                        .orElseThrow(() -> conflict("Insufficient available stock."));
            }
            var now = Instant.now();
            var reservation = new Reservation(orderId, sku, locationId, quantity, Status.RESERVED, now, now);
            var updated = new Stock(sku, locationId, current.onHandQty(), current.reservedQty() + quantity,
                    current.version() + 1, now);
            if (repository.createReservation(reservation, updated, current.version())) {
                return reservation;
            }
            pause();
        }
        throw busy();
    }

    public Reservation confirm(String orderId, String sku, String locationId) {
        return finish(orderId, sku, locationId, Status.CONFIRMED);
    }

    public Reservation release(String orderId, String sku, String locationId) {
        return finish(orderId, sku, locationId, Status.RELEASED);
    }

    private Reservation finish(String orderId, String sku, String locationId, Status target) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            var reservation = repository.findReservation(orderId, sku, locationId).orElseThrow(
                    () -> new ResponseStatusException(NOT_FOUND, "Reservation was not found."));
            if (reservation.status() == target) {
                return reservation;
            }
            if (reservation.status() != Status.RESERVED) {
                throw conflict("Reservation already ended as " + reservation.status() + ".");
            }
            var current = stock(sku, locationId);
            int quantity = reservation.quantity();
            if (current.reservedQty() < quantity) {
                // A concurrent confirm/release may have completed before the stock read.
                pause();
                continue;
            }
            var now = Instant.now();
            int sold = target == Status.CONFIRMED ? quantity : 0;
            var updated = new Stock(sku, locationId, current.onHandQty() - sold, current.reservedQty() - quantity,
                    current.version() + 1, now);
            var completed = new Reservation(orderId, sku, locationId, quantity, target, reservation.createdAt(), now);
            if (repository.completeReservation(completed, updated, current.version())) {
                return completed;
            }
            pause();
        }
        throw busy();
    }

    private static Reservation matchQuantity(Reservation reservation, int quantity) {
        if (reservation.quantity() != quantity) {
            throw conflict("This order already used a different quantity for this SKU and location.");
        }
        return reservation;
    }

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(CONFLICT, message);
    }

    static ResponseStatusException busy() {
        return new ResponseStatusException(SERVICE_UNAVAILABLE, "Inventory is busy. Retry with the same request.");
    }

    static void pause() {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextInt(2, 21));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw busy();
        }
    }
}
