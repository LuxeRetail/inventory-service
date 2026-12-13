package com.luxeretail.inventory.service;

import com.luxeretail.inventory.catalog.ProductCatalog;
import com.luxeretail.inventory.model.Location;
import com.luxeretail.inventory.model.Stock;
import com.luxeretail.inventory.repository.InventoryRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The warehouse and stock lists shown to staff come out in a steady order. */
class StockOverviewTest {
    private final InventoryRepository repository = mock(InventoryRepository.class);
    private final InventoryService inventory = new InventoryService(repository, mock(ProductCatalog.class));

    @Test
    void listsWarehousesByCode() {
        var gampaha = new Location("GMP-01", "Gampaha", "LK", "Asia/Colombo", "ACTIVE");
        var colombo = new Location("CMB-01", "Colombo", "LK", "Asia/Colombo", "ACTIVE");
        when(repository.findLocations()).thenReturn(List.of(gampaha, colombo));

        assertEquals(List.of(colombo, gampaha), inventory.locations());
    }

    @Test
    void listsStockByItemThenWarehouse() {
        var bagInGampaha = new Stock("BAG", "GMP-01", 4, 0, 1, Instant.EPOCH);
        var bagInColombo = new Stock("BAG", "CMB-01", 9, 2, 1, Instant.EPOCH);
        var coat = new Stock("COAT", "CMB-01", 1, 0, 1, Instant.EPOCH);
        when(repository.findAllStock()).thenReturn(List.of(coat, bagInGampaha, bagInColombo));

        assertEquals(List.of(bagInColombo, bagInGampaha, coat), inventory.allStock());
    }
}
