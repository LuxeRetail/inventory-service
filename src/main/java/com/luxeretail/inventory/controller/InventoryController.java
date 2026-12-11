package com.luxeretail.inventory.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.luxeretail.inventory.model.Location;
import com.luxeretail.inventory.model.Reservation;
import com.luxeretail.inventory.model.Stock;
import com.luxeretail.inventory.service.InventoryService;

@RestController
@RequestMapping("/api/inventory")
public class InventoryController {
    private static final String ID = "[A-Za-z0-9][A-Za-z0-9._-]{0,63}";
    private final InventoryService inventory;

    public InventoryController(InventoryService inventory) {
        this.inventory = inventory;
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

    @PutMapping("/locations/{locationId}")
    public Location saveLocation(@PathVariable @Pattern(regexp = ID) String locationId,
                                 @Valid @RequestBody LocationRequest body) {
        return inventory.saveLocation(locationId, body.name(), body.countryCode(), body.timezone());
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
}
