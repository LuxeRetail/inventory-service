# LuxeRetail Inventory Service

Inventory tracks stock by SKU and warehouse. The team checkout runs through the gateway. Order calls Inventory to hold stock when a customer checks out and to return it if the order is cancelled.

## Test a checkout in Postman

Import the [Postman collection](../api-gateway/api-client/collection/LuxeRetail.postman_collection.json) and open **inventory-service**. The collection uses the gateway at `http://localhost:8080` by default. Set `baseUrl` and `checkoutBaseUrl` in the collection variables if your gateway uses another port.

1. **Check available stock.** The demo uses `SKU1` in warehouse `CMB-01`. Start with five units.
2. **Create an order for two units.** Expect `201 Created` and `RESERVED`. Copy the `orderId` from the response to the `checkoutOrderId` collection variable. Send **Check available stock** again. You should see three units available.
3. **Cancel the order.** Expect `CANCELLED`. Send **Check available stock** again. You should see five units available.

### Start the team stack on a fresh checkout

Use the latest Order and infrastructure repos and an Inventory checkout that includes the Order integration. From `infrastructure-service` in PowerShell, run the following with Docker Desktop open.

```powershell
$env:INVENTORY_MODE = 'http'
docker compose up -d --build
```

To add demo stock to a fresh database, set `baseUrl` in the same collection to `http://localhost:8080` and `sku` to `SKU1`. In **inventory-service**, send **2. Create the warehouse** and **3. Add five units**. Then return to **inventory-service**.

## Run Inventory by itself

From `inventory-service`, with Docker Desktop, Java 17 or newer, and Maven installed:

```powershell
docker compose -f ../infrastructure-service/compose.yaml up -d inventory-db
mvn spring-boot:run
```

Inventory's standalone local profile connects to its own DynamoDB at `http://localhost:8003`.

Inventory listens on port `8083`. In Postman, use `baseUrl = http://localhost:8083` and open **inventory-service**. Health is available at `/actuator/health`. Inventory uses DynamoDB Local; Compose stores its database in the `inventory-db-data` named volume. Stock, locations and reservations survive service and database restarts. Removing the volume deletes that local data.

When the full Compose stack is running, use the gateway at `http://localhost:8080` for Inventory. Host port `8083` is mapped to Product in Compose, while Inventory's port `8083` is internal to the Docker network.

## Order API contract

- Order uses `INVENTORY_MODE=http`. Its Inventory base URL is `http://inventory-service:8083` in Compose or `http://localhost:8083` if both services run directly on the laptop.
- `POST /api/inventory/reservations` takes `orderId`, `idempotencyKey`, and `items` with `sku` and `quantity`. It holds all requested items together and returns a `reservationId`. Retrying the same request returns the same ID. If an item is unavailable, Inventory returns `409` and no stock is held.
- `POST /api/inventory/reservations/{reservationId}/release` returns the held units. The whole cart uses `INVENTORY_DEFAULT_LOCATION`, which defaults to `CMB-01`. Automatic expiry and payment finalization are outside the current checkout demo.
- SKUs are case-sensitive. Use 1–64 characters, starting with an ASCII letter or digit. The remaining characters can also include `.`, `_`, or `-`. Use `expectedVersion: 0` to create a stock record or the current `version` to update it.

## Product validation and cancellation safety

Configure `PRODUCT_BASE_URL` for standalone runs. Stock updates require an existing, non-archived
Product SKU. Initial reservations require a sellable SKU; missing/inactive references never create holds.
A Product outage returns 503 for new writes. Existing release/confirm operations and replay remain independent
of Product so compensation still works during outages. `POST /api/inventory/reservations/cancel` accepts
`orderId` and `idempotencyKey`, releases an existing batch or records a RELEASED marker to block a late reserve.
The old standalone SKU1 demo requires creating a real Product variant first; use the centralized ordered flow.
