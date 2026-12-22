# Aionn Ordering Service

Cart, checkout, order lifecycle, and returns microservice for the Aionn platform, built with Java 21 and Spring Boot 4.1.2. It owns carts, orders, order items, multi-merchant order groups, returns, compensation tasks, and the internal commerce API used by `aionn-ucp`. It does not own products/prices, stock quantities, payment transactions, shipments, vouchers, or user profiles; those stay behind shared contract ports and integration events.

## Architecture

The service exposes buyer/merchant/admin REST APIs under `/api/v1/ordering/**` and `/api/v1/admin/ordering/**` on port `8084`, plus UCP-facing endpoints under `/internal/ucp/**`. State lives in PostgreSQL (`aionn_ordering`) and a Kafka outbox topic; an optional gRPC server exposes the UCP commerce contract.

```mermaid
flowchart LR
    Client["Clients via gateway"] --> API["aionn-ordering-service :8084"]
    UCP["aionn-ucp"] -->|"/internal/ucp/** · optional gRPC"| API
    Other["Other services"] -->|"/internal/rpc/ordering/**"| API

    API --> App["Application services / orchestrators"]

    App --> PG[("PostgreSQL · aionn_ordering")]
    App --> Kafka["Kafka · aionn.ordering.ordering-events.v1"]
    App --> Catalog["aionn-catalog-service"]
    App --> Inventory["aionn-inventory-service"]
    App --> Payment["aionn-payment-service"]
    App --> Shipping["aionn-shipping-service"]
    App --> Promotion["aionn-promotion-service"]
    App --> Identity["aionn-identity-service"]
```

Service map:

- `aionn-ordering-service` (`SERVER_PORT`, default `8084`): REST API for cart/order/return/admin plus UCP internal API and optional gRPC.
- PostgreSQL database `aionn_ordering` (Flyway `V4.0`–`V4.2`): carts, cart items, orders, order items, order returns, order return items, ordering compensation tasks, order placement operations.
- Kafka topic `aionn.ordering.ordering-events.v1`: ordering integration events published through the transactional outbox.
- UCP integration (`com.aionn.ucpcommerce`): token-protected internal HTTP API (`X-Internal-Token` header matching `INTERNAL_UCP_TOKEN`; a bearer token alone receives `401` from `UcpInternalTokenFilter`) for catalog search/detail/lookup, pricing, carts, vouchers, checkout quotes, headless orders, saved payment methods, payment initiation/sync/cancel, orders, address resolution, agent authentication, and role checks; `/internal/ucp/auth/me` additionally requires an authenticated user. Optional gRPC server (`UCP_GRPC_ENABLED`, default `false`, port `9092`) uses `ucp-commerce-contracts`; outbound order-event forwarding to `UCP_EVENT_URL`.
- Inbound contract ports exposed through internal RPC: `CartOperationsPort`, `CheckoutQuotePort`, `OrderPlacementPort`, `OrderQueryPort`, `OrderSnapshotQueryPort`, `ReturnLookupPort`.
- Outbound contract calls: catalog (`CatalogQueryPort`, `PricingQueryPort`, `MerchantQueryPort`, `MerchantOwnershipVerifierPort`), inventory (`InventoryStockReservationPort`, `InventoryRestockPort`, `WarehouseSelectorPort`), payment (`PaymentInitiatePort`, `SavedPaymentMethodQueryPort`), promotion (`VoucherApplyPort`, `UserVoucherWalletQueryPort`, `FlashSaleQueryPort`), shipping (`ShippingFulfillmentPort`, `ShipmentItemQueryPort`), identity (`AddressLookupPort`, `AgentCredentialPort`, `UserRoleQueryPort`). Pricing, reservation, payment, and shipping adapters are wrapped with Resilience4j retry/circuit breaker.
- Consumed integration events: inventory (`StockCommitted`, `StockReservationFailed` audit listener), payment (`PaymentCaptured`, `PaymentFailed`), shipping (`ShipmentDispatched`, `ShipmentDelivered`, `ShipmentDeliveryFailed`, `ShipmentReturned`, `ShipmentCancelled`), catalog (`ProductEmergencyTakedown` audit/logging listener — it logs the takedown event and does not drive order lifecycle changes).

## What it does

- **Cart:** get my cart, add item, update quantity, remove item, clear cart, apply/remove voucher. Cart activity emits `CartItemAddedIntegrationEvent`.
- **Checkout and orders:** place a single-merchant order, place a multi-merchant order group (one payment for all shops), or place a headless UCP order. Checkout resolves prices and vouchers from catalog/promotion, reserves stock from inventory, initiates payment, registers shipment with shipping, and records placement operations for idempotency/compensation. Supports payment approval, merchant preparation confirmation, shipping info/address changes, mark shipped, complete, user/admin cancel, merchant reject, and payment-failure cancellation.
- **Order lifecycle automation:** unpaid orders auto-cancel after the configured timeout (default 15 minutes); compensation tasks retry failed side effects with retry limits and a dead-letter queue (`ordering_compensation_tasks`); return refunds retry until the configured attempts; shipment registration is reconciled periodically.
- **Returns:** buyer request return within the return window (default 7 days), cancel request, merchant approve/reject/confirm item received, admin force-approve/reject/retry refund/confirm item received, return analytics, selected return items, and reverse pickup scheduling through shipping.
- **Merchant/admin queries and analytics:** merchant orders, status counts, merchant analytics, top products by revenue, platform admin order list and analytics, merchant/admin return statistics and summaries, and compensation dead-letter listing/requeue (`SYSTEM_ADMIN`).
- **UCP commerce API:** exposes the commerce operations used by the standalone UCP adapter, including agent authentication via identity `AgentCredentialPort`, address resolution, catalog search/lookup, pricing resolve, cart operations, checkout quote, headless order placement, saved payment methods, voucher wallet, payment initiate/sync/cancel, and order lookup.

## API surface

All `/api/v1/**` REST responses use the shared `ApiResponse<T>` envelope. The `/internal/ucp/**` endpoints return their own payload types directly (for example `/internal/ucp/catalog/search` returns a JSON list, not an `ApiResponse`). Protected endpoints require a valid `Authorization: Bearer <access token>`; admin endpoints enforce role authorities.

| Route group | Purpose |
| --- | --- |
| `/api/v1/ordering/cart` | Cart read, add/update/remove items, clear, apply/remove voucher (authenticated). |
| `/api/v1/ordering/orders` | Place order/group, confirm preparation, cancel/reject, shipping info/address, ship, complete, merchant/admin lists and analytics, order detail (buyer/merchant/admin scoped). |
| `/api/v1/ordering/returns` | Request/cancel/approve/reject/confirm item received, own/merchant return lists, counts, summary, detail, selected items. |
| `/api/v1/admin/ordering/returns` | Admin return queue, analytics, detail, force approve/reject, retry refund, force-confirm received (`SYSTEM_ADMIN` or `CS_ADMIN`). |
| `/api/v1/admin/ordering/compensation/dead-letters` | List and requeue compensation dead-letter tasks (`SYSTEM_ADMIN`). |
| `/internal/ucp/**`, `/internal/ucp/auth/me` | Internal commerce/auth API for the UCP adapter; all requests require `X-Internal-Token` matching `INTERNAL_UCP_TOKEN`, and `/internal/ucp/auth/me` also requires an authenticated user. |
| `/internal/rpc/ordering/**` | Internal contract RPC for other services; blocked from outside by the gateway. |

## Data and messaging

Flyway migrations: `V4.0__init_ordering_schema.sql` (`carts`, `cart_items`, `orders`, `order_items`, `order_returns`, `order_return_items`, `ordering_compensation_tasks`, `order_placement_operations`), `V4.1__compensation_refund_amount.sql` (refund amount on compensation tasks), and `V4.2__cart_voucher_slots.sql` (voucher slots on carts).

Integration events published to Kafka through the outbox: `OrderPlacedIntegrationEvent`, `OrderApprovedIntegrationEvent`, `OrderShippedIntegrationEvent`, `OrderCompletedIntegrationEvent`, `OrderCancelledIntegrationEvent` (user/admin/payment-timeout/merchant-reject reasons), and `CartItemAddedIntegrationEvent`. Consumed events coordinate inventory auditing, payment capture/failure, and shipment status changes; `ProductEmergencyTakedownIntegrationEvent` is only logged by `CatalogLifecycleListener` (audit/visibility, no order lifecycle mutation).

## Background jobs

Scheduled jobs use ShedLock so only one instance runs each task:

| Job | Schedule | Purpose |
| --- | --- | --- |
| Auto-cancel unpaid orders | Fixed delay, default `60000ms`, timeout `15min`, batch `100` | Cancel orders whose payment window expired; emit `OrderCancelled` and schedule compensation. Enabled by `ORDERING_AUTO_CANCEL_ENABLED`. |
| Compensation retry | Fixed delay, default `30000ms`, max attempts `10`, batch `100` | Retry failed checkout/order compensation tasks; exhausted tasks go to the dead-letter queue. |
| Return refund retry | Fixed delay, default `30000ms`, max attempts `5`, batch `100` | Retry failed return refunds through payment. |
| Shipment registration reconciliation | Fixed delay, default `60000ms` | Reconcile orders whose shipment registration with shipping did not complete; enabled by `ordering.shipment-reconcile.enabled`. |

## Configuration

Secrets are supplied through environment variables (local `envs/ordering.env`; Kubernetes `aionn-runtime` plus `aionn-db-ordering`). Never commit real values.

| Variable | Default | Purpose |
| --- | --- | --- |
| `SERVER_PORT` | `8084` | HTTP port. |
| `POSTGRES_HOST`, `POSTGRES_LOCAL_PORT`, `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | `localhost`, `5432`, `aionn_ordering`, `postgres`, `postgres` | Ordering database connection. |
| `DB_POOL_MAX_SIZE`, `DB_POOL_MIN_IDLE` | `10`, `2` | Hikari pool bounds. |
| `REDIS_HOST`, `REDIS_LOCAL_PORT`, `REDIS_PASSWORD` | `localhost`, `6379`, empty | Standard platform Redis connection. |
| `SPRING_KAFKA_BOOTSTRAP_SERVERS` | unset | Kafka bootstrap servers; enables outbox publishing when set. |
| `EUREKA_CLIENT_ENABLED`, `EUREKA_URL` | `true`, `http://localhost:8761/eureka/` | Eureka discovery in local Compose; Kubernetes disables it and uses Service DNS. |
| `ORDERING_DEFAULTS_CURRENCY`, `ORDERING_RESERVATION_TTL_SECONDS` | `VND`, `86400` | Default currency and stock reservation TTL for checkout. |
| `ORDERING_RETURN_WINDOW_DAYS`, `ORDERING_RETURN_REFUND_MAX_ATTEMPTS`, `ORDERING_RETURN_REFUND_BATCH_SIZE` | `7`, `5`, `100` | Return window and refund retry policy. |
| `ORDERING_AUTO_CANCEL_ENABLED`, `..._TIMEOUT_MIN`, `..._DELAY_MS`, `..._BATCH` | `true`, `15`, `60000`, `100` | Unpaid order auto-cancel policy. |
| `ORDERING_COMPENSATION_MAX_ATTEMPTS`, `ORDERING_COMPENSATION_BATCH_SIZE` | `10`, `100` | Compensation retry limits. |
| `ORDERING_ANALYTICS_ZONE`, default ranges, top limits | `Asia/Ho_Chi_Minh`, `7`/`30` days, `10`/`20` | Analytics timezone and limits. |
| `INTERNAL_UCP_TOKEN`, `UCP_EVENT_URL`, `INTERNAL_UCP_CONNECT_TIMEOUT_MS`, `INTERNAL_UCP_READ_TIMEOUT_MS` | `dev-internal-token` (override in non-local), empty, `3000`, `5000` | UCP internal API authentication and event forwarding. |
| `UCP_GRPC_ENABLED`, `UCP_GRPC_PORT`, `UCP_GRPC_HTTP_BASE_URL` | `false`, `9092`, empty | Optional UCP gRPC server. |
| `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT`, `OTEL_TRACES_SAMPLER_PROBABILITY` | `http://localhost:4318/v1/traces`, `1.0` | OpenTelemetry trace export. |

## Development

Requires Java 21 and a working Docker-compatible container runtime (`ServiceContextSmokeTest` starts PostgreSQL and Redis with Testcontainers). Tests use JUnit 5, Spring slices, and Testcontainers for the full Spring context smoke test. The build resolves `com.aionn.platform:shared-*` artifacts from GitHub Packages or `mavenLocal`; set `GITHUB_ACTOR` and `GITHUB_TOKEN` (or Gradle properties `gpr.user`/`gpr.key`) before building a clean checkout, or install the shared artifacts to `mavenLocal`.

```bash
chmod +x ./gradlew
./gradlew test
./gradlew bootRun
./gradlew bootJar
```

Build and run the container image (the Dockerfile copies the already-built boot jar). The example joins the workspace Compose network `aionn_default` (project name `aionn`) so `postgres-ordering`, `redis`, `kafka`, and other service names resolve; start the Compose dependencies first and set the placeholder values locally:

```bash
chmod +x ./gradlew
export POSTGRES_PASSWORD='change-me'
export REDIS_PASSWORD='redis'
./gradlew bootJar
docker build -t aionn-ordering-service .
docker run --rm -p 8084:8084 --network aionn_default \
  -e POSTGRES_HOST=postgres-ordering \
  -e POSTGRES_USER=aionn_ordering_app \
  -e POSTGRES_PASSWORD="$POSTGRES_PASSWORD" \
  -e REDIS_HOST=redis \
  -e REDIS_PASSWORD="$REDIS_PASSWORD" \
  -e EUREKA_URL=http://aionn-discovery:8761/eureka/ \
  -e SPRING_KAFKA_BOOTSTRAP_SERVERS=kafka:9092 \
  aionn-ordering-service
```

In the workspace Docker Compose stack, start it with `infra/scripts/start-local.ps1`; the service connects to `postgres-ordering`, Redis, Eureka, and Kafka, and reads optional overrides from `envs/ordering.env`. Local demo orders/returns can be seeded with `infra/scripts/seed-demo.ps1`. In Kubernetes, `aionn-infra` runs `aionn-ordering-service` as one Deployment with startup/readiness/liveness probes on `/actuator/health*`.
