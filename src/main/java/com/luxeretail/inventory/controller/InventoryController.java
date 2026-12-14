package com.luxeretail.inventory.controller;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.luxeretail.inventory.model.Location;
import com.luxeretail.inventory.model.Reservation;
import com.luxeretail.inventory.model.Stock;
import com.luxeretail.inventory.service.InventoryService;
import com.luxeretail.inventory.service.LocationRemovalService;
import com.luxeretail.inventory.service.OrderReservationService;

@RestController
@RequestMapping("/api/inventory")
public class InventoryController {
    private static final String ID = "[A-Za-z0-9][A-Za-z0-9._-]{0,63}";
    private final InventoryService inventory;
    private final OrderReservationService orderReservations;

    private final LocationRemovalService removal;

    public InventoryController(InventoryService inventory, OrderReservationService orderReservations,
                               LocationRemovalService removal) {
        this.removal = removal;
        this.inventory = inventory;
        this.orderReservations = orderReservations;
    }

    record LocationRequest(@NotBlank @Size(max = 120) String name,
                           @NotNull @Pattern(regexp = "[A-Z]{2}") String countryCode,
                           @NotBlank @Size(max = 64) String timezone) {}

    record StockRequest(@NotNull @PositiveOrZero Integer onHandQty,
                        @NotNull @PositiveOrZero Long expectedVersion) {}

    record ReserveRequest(@NotNull @Pattern(regexp = ID) String orderId,
                          @NotNull @Pattern(regexp = ID) String sku,
                          @NotNull @Pattern(regexp = ID) String locationId,
                          @NotNull @Positive Integer quantity) {}

    record OrderLine(@NotNull @Pattern(regexp = ID) String orderId,
                     @NotNull @Pattern(regexp = ID) String sku,
                     @NotNull @Pattern(regexp = ID) String locationId) {}

    record ReserveOrderRequest(@NotNull @Pattern(regexp = ID) String orderId,
                               @NotBlank @Size(max = 255) String idempotencyKey,
                               @NotNull @Size(min = 1, max = 99) List<@NotNull @Valid ReserveItem> items) {}

    record ReserveItem(@NotNull @Pattern(regexp = ID) String sku, @NotNull @Positive Integer quantity) {}

    record OrderReservationResponse(String reservationId, Reservation.Status status) {}

    record CancelOrderRequest(@NotNull @Pattern(regexp = ID) String orderId,
                              @NotBlank @Size(max = 255) String idempotencyKey) {}

    @PostMapping("/reservations/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelOrder(@Valid @RequestBody CancelOrderRequest body) {
        orderReservations.cancel(body.orderId(), body.idempotencyKey());
    }

    @GetMapping("/locations")
    public List<Location> locations() {
        return inventory.locations();
    }

    @GetMapping("/stock")
    public List<Stock> allStock() {
        return inventory.allStock();
    }

    @PutMapping("/locations/{locationId}")
    public Location saveLocation(@PathVariable @Pattern(regexp = ID) String locationId,
                                 @Valid @RequestBody LocationRequest body) {
        return inventory.saveLocation(locationId, body.name(), body.countryCode(), body.timezone());
    }

    @DeleteMapping("/locations/{locationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteLocation(@PathVariable @Pattern(regexp = ID) String locationId) {
        removal.remove(locationId);
    }

    @GetMapping("/stock/{sku}/{locationId}")
    public Stock stock(@PathVariable @Pattern(regexp = ID) String sku,
                       @PathVariable @Pattern(regexp = ID) String locationId) {
        return inventory.stock(sku, locationId);
    }

    @PutMapping("/stock/{sku}/{locationId}")
    public Stock setStock(@PathVariable @Pattern(regexp = ID) String sku,
                          @PathVariable @Pattern(regexp = ID) String locationId,
                          @Valid @RequestBody StockRequest body) {
        return inventory.setStock(sku, locationId, body.onHandQty(), body.expectedVersion());
    }

    @PostMapping("/reserve")
    public Reservation reserve(@Valid @RequestBody ReserveRequest body) {
        return inventory.reserve(body.orderId(), body.sku(), body.locationId(), body.quantity());
    }

    @PostMapping("/confirm")
    public Reservation confirm(@Valid @RequestBody OrderLine body) {
        return inventory.confirm(body.orderId(), body.sku(), body.locationId());
    }

    @PostMapping("/release")
    public Reservation release(@Valid @RequestBody OrderLine body) {
        return inventory.release(body.orderId(), body.sku(), body.locationId());
    }

    @PostMapping("/reservations")
    public ResponseEntity<OrderReservationResponse> reserveOrder(@Valid @RequestBody ReserveOrderRequest body) {
        var items = body.items().stream()
                .map(item -> new OrderReservationService.Item(item.sku(), item.quantity()))
                .toList();
        var result = orderReservations.reserve(body.orderId(), body.idempotencyKey(), items);
        var status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(new OrderReservationResponse(result.reservationId(), result.status()));
    }

    @PostMapping("/reservations/{reservationId}/release")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void releaseOrder(@PathVariable @Pattern(regexp = "rsv-[0-9a-f]{64}") String reservationId) {
        orderReservations.release(reservationId);
    }
}
