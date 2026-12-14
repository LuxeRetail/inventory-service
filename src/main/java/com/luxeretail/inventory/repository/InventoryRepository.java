package com.luxeretail.inventory.repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.luxeretail.inventory.config.DynamoDbSettings;
import com.luxeretail.inventory.model.Location;
import com.luxeretail.inventory.model.OrderReservation;
import com.luxeretail.inventory.model.Reservation;
import com.luxeretail.inventory.model.Stock;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.Put;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;
import software.amazon.awssdk.services.dynamodb.model.Update;

@Repository
public class InventoryRepository {
    private static final String ORDER_RESERVATION = "ORDER_RESERVATION";
    private final DynamoDbClient client;
    private final DynamoDbSettings tables;

    public InventoryRepository(DynamoDbClient client, DynamoDbSettings tables) {
        this.client = client;
        this.tables = tables;
    }

    public Location saveLocation(Location location) {
        client.putItem(put -> put.tableName(tables.locationsTable()).item(Map.of(
                "location_id", text(location.locationId()), "name", text(location.name()),
                "country_code", text(location.countryCode()), "timezone", text(location.timezone()),
                "status", text(location.status()))));
        return location;
    }

    public List<Location> findLocations() {
        return scan(tables.locationsTable()).stream()
                .map(item -> new Location(item.get("location_id").s(), item.get("name").s(),
                        item.get("country_code").s(), item.get("timezone").s(), item.get("status").s()))
                .toList();
    }

    public List<Stock> findAllStock() {
        return scan(tables.stockTable()).stream()
                .map(item -> new Stock(item.get("sku").s(), item.get("location_id").s(),
                        Integer.parseInt(item.get("on_hand_qty").n()), Integer.parseInt(item.get("reserved_qty").n()),
                        Long.parseLong(item.get("version").n()), Instant.parse(item.get("updated_at").s())))
                .toList();
    }

    /** Removes an empty stock row; false if units were added or reserved meanwhile. */
    public boolean deleteEmptyStock(String sku, String locationId) {
        try {
            client.deleteItem(delete -> delete.tableName(tables.stockTable())
                    .key(Map.of("sku", text(sku), "location_id", text(locationId)))
                    .conditionExpression("on_hand_qty = :zero AND reserved_qty = :zero")
                    .expressionAttributeValues(Map.of(":zero", number(0))));
            return true;
        } catch (ConditionalCheckFailedException inUse) {
            return false;
        }
    }

    public void deleteLocation(String locationId) {
        client.deleteItem(delete -> delete.tableName(tables.locationsTable()).key(Map.of("location_id", text(locationId))));
    }

    private List<Map<String, AttributeValue>> scan(String table) {
        var items = new ArrayList<Map<String, AttributeValue>>();
        client.scanPaginator(request -> request.tableName(table)).items().forEach(items::add);
        return items;
    }

    public boolean locationExists(String locationId) {
        return !read(tables.locationsTable(), Map.of("location_id", text(locationId))).isEmpty();
    }

    public Optional<Stock> findStock(String sku, String locationId) {
        var item = read(tables.stockTable(), Map.of("sku", text(sku), "location_id", text(locationId)));
        if (item.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Stock(sku, locationId, Integer.parseInt(item.get("on_hand_qty").n()),
                Integer.parseInt(item.get("reserved_qty").n()), Long.parseLong(item.get("version").n()),
                Instant.parse(item.get("updated_at").s())));
    }

    public Optional<Reservation> findReservation(String orderId, String sku, String locationId) {
        var item = read(tables.reservationsTable(), reservationKey(orderId, sku, locationId));
        if (item.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Reservation(orderId, sku, locationId, Integer.parseInt(item.get("quantity").n()),
                Reservation.Status.valueOf(item.get("status").s()), Instant.parse(item.get("created_at").s()),
                Instant.parse(item.get("updated_at").s())));
    }

    public boolean saveStock(Stock stock, long expectedVersion) {
        var write = stockWrite(stock, expectedVersion);
        try {
            client.updateItem(update -> update.tableName(write.tableName()).key(write.key())
                    .conditionExpression(write.conditionExpression()).updateExpression(write.updateExpression())
                    .expressionAttributeValues(write.expressionAttributeValues()));
            return true;
        } catch (ConditionalCheckFailedException conflict) {
            return false;
        }
    }

    public boolean createReservation(Reservation reservation, Stock stock, long expectedVersion) {
        var record = Put.builder().tableName(tables.reservationsTable()).conditionExpression("attribute_not_exists(order_id)")
                .item(Map.of("order_id", text(reservation.orderId()),
                        "location_sku_key", text(reservation.locationId() + "#" + reservation.sku()),
                        "sku", text(reservation.sku()), "location_id", text(reservation.locationId()),
                        "quantity", number(reservation.quantity()), "status", text(reservation.status().name()),
                        "created_at", text(reservation.createdAt().toString()),
                        "updated_at", text(reservation.updatedAt().toString()))).build();
        return transact(TransactWriteItem.builder().put(record).build(), stock, expectedVersion);
    }

    public boolean completeReservation(Reservation reservation, Stock stock, long expectedVersion) {
        var update = Update.builder().tableName(tables.reservationsTable())
                .key(reservationKey(reservation.orderId(), reservation.sku(), reservation.locationId()))
                .conditionExpression("#status = :reserved").updateExpression("SET #status = :status, updated_at = :time")
                .expressionAttributeNames(Map.of("#status", "status"))
                .expressionAttributeValues(Map.of(":reserved", text(Reservation.Status.RESERVED.name()),
                        ":status", text(reservation.status().name()), ":time", text(reservation.updatedAt().toString())))
                .build();
        return transact(TransactWriteItem.builder().update(update).build(), stock, expectedVersion);
    }

    public Optional<OrderReservation> findOrderReservation(String id) {
        var item = read(tables.reservationsTable(), orderReservationKey(id));
        if (item.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Integer> items = new HashMap<>();
        item.get("items").m().forEach((sku, quantity) -> items.put(sku, Integer.parseInt(quantity.n())));
        return Optional.of(new OrderReservation(id, item.get("source_order_id").s(), item.get("location_id").s(),
                Map.copyOf(items), Reservation.Status.valueOf(item.get("status").s())));
    }

    public boolean createOrderReservation(OrderReservation reservation, List<Stock> updatedStock) {
        Map<String, AttributeValue> items = new HashMap<>();
        reservation.items().forEach((sku, quantity) -> items.put(sku, number(quantity)));
        var record = new HashMap<>(orderReservationKey(reservation.id()));
        record.putAll(Map.of("source_order_id", text(reservation.orderId()), "location_id", text(reservation.locationId()),
                "items", AttributeValue.fromM(items), "status", text(reservation.status().name())));
        var put = Put.builder().tableName(tables.reservationsTable()).item(record)
                .conditionExpression("attribute_not_exists(order_id)").build();
        return transact(TransactWriteItem.builder().put(put).build(), updatedStock);
    }

    public boolean releaseOrderReservation(String id, List<Stock> updatedStock) {
        var update = Update.builder().tableName(tables.reservationsTable()).key(orderReservationKey(id))
                .conditionExpression("#status = :reserved").updateExpression("SET #status = :released")
                .expressionAttributeNames(Map.of("#status", "status"))
                .expressionAttributeValues(Map.of(":reserved", text(Reservation.Status.RESERVED.name()),
                        ":released", text(Reservation.Status.RELEASED.name()))).build();
        return transact(TransactWriteItem.builder().update(update).build(), updatedStock);
    }

    private boolean transact(TransactWriteItem reservation, Stock stock, long expectedVersion) {
        var update = TransactWriteItem.builder().update(stockWrite(stock, expectedVersion)).build();
        return transact(List.of(reservation, update));
    }

    private boolean transact(TransactWriteItem reservation, List<Stock> stock) {
        var writes = new ArrayList<TransactWriteItem>(stock.size() + 1);
        writes.add(reservation);
        for (Stock updated : stock) {
            writes.add(TransactWriteItem.builder().update(stockWrite(updated, updated.version() - 1)).build());
        }
        return transact(writes);
    }

    private boolean transact(List<TransactWriteItem> writes) {
        try {
            client.transactWriteItems(transaction -> transaction.transactItems(writes));
            return true;
        } catch (TransactionCanceledException failure) {
            var reasons = failure.cancellationReasons();
            if (!reasons.isEmpty() && reasons.stream().allMatch(reason -> "None".equals(reason.code())
                    || "ConditionalCheckFailed".equals(reason.code()) || "TransactionConflict".equals(reason.code()))) {
                return false;
            }
            throw failure;
        }
    }

    private Update stockWrite(Stock stock, long expectedVersion) {
        var write = Update.builder().tableName(tables.stockTable())
                .key(Map.of("sku", text(stock.sku()), "location_id", text(stock.locationId())))
                .updateExpression("SET on_hand_qty = :onHand, reserved_qty = :reserved, version = :next, updated_at = :time");
        var values = new HashMap<>(Map.of(":onHand", number(stock.onHandQty()),
                ":reserved", number(stock.reservedQty()), ":next", number(stock.version()),
                ":time", text(stock.updatedAt().toString())));
        if (expectedVersion == 0) {
            write.conditionExpression("attribute_not_exists(sku)");
        } else {
            write.conditionExpression("version = :expected");
            values.put(":expected", number(expectedVersion));
        }
        return write.expressionAttributeValues(values).build();
    }

    private Map<String, AttributeValue> read(String table, Map<String, AttributeValue> key) {
        return client.getItem(get -> get.tableName(table).key(key).consistentRead(true)).item();
    }

    private static Map<String, AttributeValue> reservationKey(String orderId, String sku, String locationId) {
        return Map.of("order_id", text(orderId), "location_sku_key", text(locationId + "#" + sku));
    }

    private static Map<String, AttributeValue> orderReservationKey(String id) {
        return Map.of("order_id", text("BATCH#" + id), "location_sku_key", text(ORDER_RESERVATION));
    }

    private static AttributeValue text(String value) {
        return AttributeValue.fromS(value);
    }

    private static AttributeValue number(long value) {
        return AttributeValue.fromN(Long.toString(value));
    }
}
