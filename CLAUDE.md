# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

POS for a Thai grocery store: Angular 22 frontend (`frontend/`), Spring Boot 3.3 / Java 21 backend (`backend/`). User-facing strings, including backend exception messages (the UI shows them as-is), are written in Thai.

## Commands

The shell is Windows PowerShell 5.1. Quote every Maven `-D...` argument: unquoted, PowerShell splits it at the first dot (`-Dspring .profiles.active=test`), so the backend test command in `README.md` does not work as written there.

### Backend (run from `backend/`)

Maven needs JDK 21. If `JAVA_HOME` points to an older JDK, tests die with "class file version 65.0". Set it for the session first, e.g. `$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-21.0.12.101-hotspot'`.

```powershell
.\mvnw.cmd test                                      # all tests (in-memory H2, no database needed)
.\mvnw.cmd test "-Dtest=SaleControllerTest"          # one class
.\mvnw.cmd test "-Dtest=SaleControllerTest#method"   # one method
.\mvnw.cmd spring-boot:run                           # default profile: htdocs (needs MariaDB on 3306)
$env:SPRING_PROFILES_ACTIVE='dev'; .\mvnw.cmd spring-boot:run   # PostgreSQL; run `docker compose up -d` at the root first
```

API base is `http://localhost:8080/api/v1`, Swagger UI at `/api/v1/swagger-ui.html`.

### Frontend (run from `frontend/`)

```powershell
npm start                                            # port 4200, proxies /api to localhost:8080
npm run build                                        # production build
npm test -- --watch=false                            # all tests (Vitest)
npm test -- --watch=false --include=src/app/features/pos/services/cart.service.spec.ts
```

There is no lint script; formatting is Prettier (`frontend/.prettierrc`). `scripts/test-local.ps1` runs both suites (`-SkipBackend` / `-SkipFrontend`).

## Backend: two implementations behind one API

The Spring profile selects one of two parallel implementations of the same REST endpoints and DTOs:

| | `htdocs` (default in `application.yml`) | `dev`, `prod`, `test` |
| --- | --- | --- |
| Database | MariaDB `shop`, the legacy QuickPOS v2 (Laravel) schema | PostgreSQL (H2 in tests, or in `prod` when no database URL is set) |
| Code | `htdocs/Htdocs*Controller` + `Htdocs*Service`, raw `JdbcTemplate` SQL | `controller/` + `service/` + `repository/`, JPA |
| Selected by | `@Profile("htdocs")` | `@Profile("!htdocs")` on the controllers only |
| Schema | Owned by QuickPOS: Flyway off, `ddl-auto: none` | Flyway migrations in `db/migration` |

- **A change to an endpoint, DTO or business rule usually has to be made in both.** Both sides share the records in `dto/`, so the frontend cannot tell them apart.
- Product lists never carry uploaded pictures: `ProductImage` turns a stored data URL into a `/products/{id}/image?v=` link (open endpoint, the key comes from the picture), and an update that sends that link back keeps the picture.
- The cloud database is a slow round trip away, so work on many rows goes out in batches; `ApiLoadTest` and `CheckoutRoundTripTest` fail when the number of statements grows with the data.
- The tests only cover the JPA side. Nothing tests the `htdocs` package, so check changes there against a real `shop` database.
- `HealthController` and `PrinterController` have no profile and serve both.

QuickPOS conventions that the `Htdocs*` code must keep: `product_id` 1 and 2 are reserved non-stock rows (hence `product_id > 2` everywhere); there is no SKU column, so SKUs are derived from the id (`P0042`); minimum stock lives in `out_of_stock` and extra barcodes in `product_uom`; `orders.type = '0'` means refunded; shifts are `pos_session` rows; `users.permission` maps owner/admin → ADMIN, manager → MANAGER, anything else → CASHIER. The original system's flow is described in `docs/HTDOCS_FLOW.md`.

### Rules enforced in the services

- Stock changes only through `StockService.apply`, or `lockAll` + `applyAll` for a whole bill (JPA) or `HtdocsStockService.apply` / `applyWithRef`. They lock the product row, reject negative stock and write the movement ledger in the same transaction.
- Checkout and refund require the caller's own open shift (`requireOpen(username, shiftId)`). Each cashier can have one open shift.
- Checkout rejects a duplicate `receiptNo`, and any item whose submitted price differs from the current product price. The server computes totals and change itself.
- `BusinessException` → 409, `NotFoundException` → 404, both as `{ message }` through `ApiExceptionHandler`.
- Role checks are `@PreAuthorize` on controller methods; everything except login, health and Swagger needs a JWT.

### Schema changes (PostgreSQL side)

Add a new `V<n>__*.sql` and update the JPA entity to match. `dev` validates entities against the migrated schema, but tests build the schema from the entities with Flyway disabled, so passing tests do not prove a migration works. `DatabaseConfig` replaces Spring's own DataSource setup: it accepts `postgres://` cloud URLs, falls back to H2 without a URL, and skips Flyway on H2 and MariaDB.

### Printer

`HardwarePrinterService` writes ESC/POS directly to a USB Xprinter XP-58 (`0483:070B`) and its cash drawer. It is Windows-only, so it works only when the backend runs on the shop PC, which is why `scripts/db-sync/4-start-tarpos-cloud.bat` runs a local backend against the cloud database. The frontend's `PrinterService` renders the receipt to a 384-dot-wide bitmap, so Thai text needs no printer font.

A page served from the cloud cannot reach the printer through its backend, so `resolvePrinterUrl` sends printer calls to `http://localhost:9110` instead: `scripts/printer-agent/printer-agent.ps1`, started on the shop PC with `start-printer-agent.bat`. It repeats the ESC/POS layout of `HardwarePrinterService` (change both together) and accepts only the origins in `$AllowedOrigins`, so a new site address must be added there. The login token is never sent to it. Keep the script's UTF-8 BOM, or PowerShell 5.1 garbles the Thai text.

## Frontend

Standalone components with lazy routes per folder in `features/`. State lives in root-level signal stores in `core/services/*-store.service.ts` (product, category, sale, shift), which components read directly; the cart is `features/pos/services/cart.service.ts`.

- **Product and category writes are optimistic**: the store updates its signal, then sends the request. A failed request is only logged, not rolled back.
- **Checkout is the exception**: `SaleStoreService.checkout$` waits for `POST /sales` before the cart is cleared and the receipt shown, then moves local stock by the saved bill and reloads shifts. Keep that order. The full product list is downloaded again only when it is over a minute old or the server answers 409.
- **Mock fallbacks hide backend failures.** The product and category stores start from `core/data/*-mock.data.ts` and keep that data if loading fails. In development builds, login falls back to `MOCK_USERS` on a network error or 5xx (token `mock-token-*`, which the interceptor never sends), and checkout falls back to a local sale if the backend is unreachable. When the UI looks fine but data is wrong, check that the backend is really answering.
- Stores inject `HttpClient` as optional: without it (as in many specs) they run purely in memory.
- `/pos` has its own layout outside `MainLayoutComponent`; `/reports` requires ADMIN or MANAGER.
- `GlobalErrorHandler` reloads the page when a lazy chunk is missing after a deployment.
- Barcode lookup goes to the backend `/lookup/barcode/{code}`, then falls back to the bundled `thai-product-barcode.data.ts`. Optional Gemini lookup is off by default (`environment.gemini.enabled`).

## Deployment and data migration

`render.yaml` deploys the backend (Docker, `prod` profile), a static frontend and PostgreSQL to Render. The `prod` profile also seeds the demo users and catalog when those tables are empty (`DataInitializer`).

`scripts/db-sync/` converts a QuickPOS MariaDB dump to the PostgreSQL schema and loads it into the cloud database through `util/CloudSqlRunner`; the steps are in its `README.md`. Changes to the PostgreSQL schema may also need changes in `convert-htdocs-to-postgres.mjs`.
