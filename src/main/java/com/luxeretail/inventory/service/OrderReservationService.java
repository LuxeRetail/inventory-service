package com.luxeretail.inventory.service;

import static com.luxeretail.inventory.service.InventoryService.MAX_ATTEMPTS;
import static com.luxeretail.inventory.service.InventoryService.busy;
import static com.luxeretail.inventory.service.InventoryService.conflict;
import static com.luxeretail.inventory.service.InventoryService.pause;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.luxeretail.inventory.model.OrderReservation;
import com.luxeretail.inventory.model.Reservation.Status;
import com.luxeretail.inventory.model.Stock;
import com.luxeretail.inventory.repository.InventoryRepository;

@Service
public class OrderReservationService {
    private final InventoryRepository repository;
    private final String locationId;
    private final com.luxeretail.inventory.catalog.ProductCatalog catalog;

    public OrderReservationService(InventoryRepository repository,
                                   @Value("${inventory.default-location}") String locationId,
                                   com.luxeretail.inventory.catalog.ProductCatalog catalog) {
        this.repository = repository;
        this.locationId = locationId;
        this.catalog = catalog;
    }

    public record Item(String sku, int quantity) {}

    public record Result(String reservationId, Status status, boolean created) {}

    public Result reserve(String orderId, String idempotencyKey, List<Item> lines) {
        Map<String, Integer> items = quantities(lines);
        String id = reservationId(idempotencyKey);
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            var existing = repository.findOrderReservation(id);
            if (existing.isPresent()) {
                return replay(existing.get(), orderId, items);
            }
            if (attempt == 0) { items.keySet().forEach(catalog::requireSellable); }
            var updated = new ArrayList<Stock>(items.size());
            var now = Instant.now();
            for (var item : items.entrySet()) {
                var stock = repository.findStock(item.getKey(), locationId).orElse(null);
                if (stock == null || stock.availableQty() < item.getValue()) {
                    return repository.findOrderReservation(id).map(reservation -> replay(reservation, orderId, items))
                            .orElseThrow(() -> conflict("Insufficient stock for SKU " + item.getKey() + "."));
                }
                updated.add(adjustReserved(stock, item.getValue(), now));
            }
            var reservation = new OrderReservation(id, orderId, locationId, items, Status.RESERVED);
            if (repository.createOrderReservation(reservation, updated)) {
                return new Result(id, Status.RESERVED, true);
            }
            pause();
        }
        throw busy();
    }

    public void release(String reservationId) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            var reservation = repository.findOrderReservation(reservationId).orElseThrow(
                    () -> new ResponseStatusException(NOT_FOUND, "Order reservation was not found."));
            if (reservation.status() == Status.RELEASED) {
                return;
            }
            var updated = new ArrayList<Stock>(reservation.items().size());
            var now = Instant.now();
            for (var item : reservation.items().entrySet()) {
                var stock = repository.findStock(item.getKey(), reservation.locationId()).orElse(null);
                if (stock == null || stock.reservedQty() < item.getValue()) {
                    // Another release might have finished after the reservation was read.
                    break;
                }
                updated.add(adjustReserved(stock, -item.getValue(), now));
            }
            if (updated.size() == reservation.items().size()
                    && repository.releaseOrderReservation(reservationId, updated)) {
                return;
            }
            pause();
        }
        throw busy();
    }

    /** A durable tombstone closes the reserve/cancel race even when reserve's response was lost. */
    public void cancel(String orderId, String key) {
        String id = reservationId(key);
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            var existing = repository.findOrderReservation(id);
            if (existing.isPresent()) {
                if (!orderId.equals(existing.get().orderId())) { throw conflict("Reservation belongs to another order"); }
                release(id);
                return;
            }
            var tombstone = new OrderReservation(id, orderId, locationId, Map.of(), Status.RELEASED);
            if (repository.createOrderReservation(tombstone, List.of())) { return; }
            pause();
        }
        throw busy();
    }

    private static Result replay(OrderReservation reservation, String orderId, Map<String, Integer> items) {
        if (!reservation.orderId().equals(orderId) || !reservation.items().equals(items)) {
            throw conflict("This idempotency key already belongs to a different order or item list.");
        }
        if (reservation.status() != Status.RESERVED) {
            throw conflict("This order reservation has already been released.");
        }
        return new Result(reservation.id(), reservation.status(), false);
    }

    private static Map<String, Integer> quantities(List<Item> lines) {
        Map<String, Integer> items = new HashMap<>();
        try {
            lines.forEach(line -> items.merge(line.sku(), line.quantity(), Math::addExact));
        } catch (ArithmeticException overflow) {
            throw new ResponseStatusException(BAD_REQUEST, "Combined quantity exceeds the supported limit.");
        }
        return Map.copyOf(items);
    }

    private static Stock adjustReserved(Stock stock, int delta, Instant now) {
        return new Stock(stock.sku(), stock.locationId(), stock.onHandQty(), stock.reservedQty() + delta,
                stock.version() + 1, now);
    }

    private static String reservationId(String idempotencyKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(idempotencyKey.getBytes(StandardCharsets.UTF_8));
            return "rsv-" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable.", unavailable);
        }
    }
}
