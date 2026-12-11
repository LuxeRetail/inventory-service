# LuxeRetail Inventory Service

Spring Boot service for warehouse stock and order reservations. It tracks stock by SKU and location and supports reserving, confirming, and releasing units.

## Run locally

Start Docker Desktop. From `inventory-service`, run the following with Java 17 or newer and Maven installed.

```powershell
docker compose -f ../infrastructure-service/compose.yaml up -d dynamodb
mvn spring-boot:run
```

You can also run `InventoryServiceApplication` from IntelliJ. Inventory listens on port `8083` and creates its tables in DynamoDB Local on port `8000`. Set `DYNAMODB_ENDPOINT` if you use a different database port. The team's local database runs in memory and clears when it stops.

## Try it in Postman

Import the [Inventory Postman collection](postman/Inventory.postman_collection.json) and send the requests in order.

1. **Health** returns HTTP `200` with `components.dynamoDb.status` set to `UP`.
2. **Reserve** holds two of five units. Retrying the request leaves three units available. **Release** brings availability back to five.
3. **Confirm** completes a separate two-unit sale, leaving three units on hand. The final request asks for more than is available and returns `409 Conflict`.

To repeat the demo on the same database, use a new `locationId` such as `CMB-02` in the collection variables.

## API notes for the team

- The gateway forwards `/api/inventory/**` to Inventory. Use `GET /actuator/health` directly or `GET /health/inventory-service` through the gateway.
- Order sends `orderId`, `sku`, and `locationId` to `/api/inventory/reserve`, `/api/inventory/confirm`, and `/api/inventory/release`. Reserve also takes a positive `quantity`. Retrying reserve returns the existing reservation and its current status. Order explicitly confirms or releases each hold.
- The current SKU rule is 1–64 case-sensitive characters. Start with an ASCII letter or digit. The rest can also include `.`, `_`, or `-`. For example, `PHONE-001`.
- When setting stock, use `expectedVersion: 0` for a new stock record or the current `version` from the stock lookup for an update.
