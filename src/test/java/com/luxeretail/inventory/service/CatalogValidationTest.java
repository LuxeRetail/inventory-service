package com.luxeretail.inventory.service;

import com.luxeretail.inventory.catalog.ProductCatalog;
import com.luxeretail.inventory.repository.InventoryRepository;
import com.luxeretail.inventory.model.OrderReservation;
import com.luxeretail.inventory.model.Reservation;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogValidationTest {
    @Test void catalogRejectionCannotWriteStock() {
        var repository = mock(InventoryRepository.class); var catalog = mock(ProductCatalog.class);
        when(repository.locationExists("LOC")).thenReturn(true);
        doThrow(new IllegalStateException("missing SKU")).when(catalog).requireStockable("SKU");
        assertThrows(IllegalStateException.class, () -> new InventoryService(repository, catalog).setStock("SKU", "LOC", 5, 0));
        verify(repository, never()).saveStock(any(), anyLong());
    }
    @Test void replayAndCompensationDoNotDependOnAvailableCatalog() {
        var repository = mock(InventoryRepository.class); var catalog = mock(ProductCatalog.class);
        var service = new OrderReservationService(repository, "LOC", catalog);
        when(repository.findOrderReservation(anyString())).thenAnswer(invocation -> Optional.of(
                new OrderReservation(invocation.getArgument(0), "order", "LOC", Map.of("SKU", 2), Reservation.Status.RESERVED)));
        assertFalse(service.reserve("order", "key", List.of(new OrderReservationService.Item("SKU", 2))).created());
        when(repository.findOrderReservation("released")).thenReturn(Optional.of(
                new OrderReservation("released", "order", "LOC", Map.of("SKU", 2), Reservation.Status.RELEASED)));
        service.release("released"); verifyNoInteractions(catalog);
    }
    @Test void pendingCancellationDurablyPreventsLateReservation() {
        var repository = mock(InventoryRepository.class); var catalog = mock(ProductCatalog.class);
        var state = new java.util.concurrent.atomic.AtomicReference<OrderReservation>();
        when(repository.findOrderReservation(anyString())).thenAnswer(call -> Optional.ofNullable(state.get()));
        when(repository.createOrderReservation(any(), anyList())).thenAnswer(call -> state.compareAndSet(null, call.getArgument(0)));
        var service = new OrderReservationService(repository, "LOC", catalog);
        service.cancel("order", "key");
        assertEquals(Reservation.Status.RELEASED, state.get().status());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.reserve("order", "key", List.of(new OrderReservationService.Item("SKU", 1))));
        verifyNoInteractions(catalog);
    }
    @Test void stockCanBeRemovedButNotAddedWhenTheCatalogRefusesTheSku() {
        var repository = mock(InventoryRepository.class); var catalog = mock(ProductCatalog.class);
        when(repository.locationExists("LOC")).thenReturn(true);
        when(repository.findStock("SKU", "LOC")).thenReturn(Optional.of(
                new com.luxeretail.inventory.model.Stock("SKU", "LOC", 3, 0, 1, java.time.Instant.now())));
        when(repository.saveStock(any(), anyLong())).thenReturn(true);
        doThrow(new IllegalStateException("archived")).when(catalog).requireStockable("SKU");
        var service = new InventoryService(repository, catalog);
        assertEquals(0, service.setStock("SKU", "LOC", 0, 1).onHandQty());
        assertThrows(IllegalStateException.class, () -> service.setStock("SKU", "LOC", 4, 1));
    }
}
