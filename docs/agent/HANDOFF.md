# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S077 · 2026-12-22 · Agent: Claude · Branch: `feat/p12-admin-service` (from `main` `93fb54b`, committed, not merged)

## 1. Phase state

- **Current phase:** P12 — Support, notifications, analytics, share and admin, under exception `ISS-023` (P6 and P8–P11 gates still open). support (`18ca11c`), notification (`a6a1ba8`), analytics (`a301dc0`) and share (`395fbef`, contract fix `93fb54b`) are on `main`; main CI is green on `93fb54b`.
- **Last completed work:** admin-service P12-T12 without settings: `GET /api/admin/overview` and `GET /api/admin/sellers` (+ `/api/v1`) in the legacy shapes, composed from new internal read routes of auth, store, payment, promotion and catalog (Q-123); BUG-044 fixed (store-service consumes `subscription.paid.v1`). See `SESSION_LOG.md` S077.
- **Next exact action:** owner review and squash-merge `feat/p12-admin-service` to `main` (commit message: `P12/admin-service: overview and sellers list composed from five services; store follows paid plans (P12-T12, BUG-044)`). Then a new branch for P12-T12 settings (`GET|PUT /api/admin/settings`: payout settings + `planPrices`) and P12-T13 (`admin_audit_log`, command delegation). The design question there: §21.5 wants the audit row in the same transaction as the command, but the command runs in another service (A-6); record it as a new open question before building.

## 2. Verification status

- `.\mvnw.cmd -B -o -pl services/auth-service,services/catalog-service,services/store-service,services/payment-service,services/promotion-service,services/admin-service verify`: auth BUILD SUCCESS (first run); catalog failed `CatalogArchitectureTest` (api used a repo projection), fixed; then catalog, store, payment, promotion, admin BUILD SUCCESS (admin 7 unit + 9 IT; coverage met, Checkstyle 0).
- `bash scripts/ci/verify-contracts.sh main HEAD`: all OpenAPI contracts valid, 0 major diffs; `npx @asyncapi/cli@6.2.2 validate`: 0 errors.
- Full reactor not run locally.

## 3. Files touched

- `services/admin-service/**` (new): `AdminController`, `AdminExceptionHandler`, `Upstreams` (five clients), `AdminOverviewService` (parallel calls, 60 s cache, `degraded`), `AdminSellersService` (legacy query rules), domain `AdminViews` (money generic: number or `MoneyResponse`), `MarketMonths`, `Plans`; tests `AdminFlowIT` (8), `OpenApiContractIT`, `MarketMonthsTest`, `PlansTest`, `AdminArchitectureTest`.
- auth: `InternalUserController` (+ batch, ids, user-stats), `UserDirectory`, `UserRepository`, `InternalUserIT`.
- store: `AdminStoreQueries`, `InternalAdminStoreController`, `SubscriptionPaidConsumer`, `Store.applyPaidPlan`, `StoreConfiguration` (queue), `InternalAdminStoreIT`, `SubscriptionPaidConsumerIT`.
- payment: `AdminPaymentQueries`, `InternalAdminPaymentController`, `InternalAdminPaymentIT`.
- promotion: `AdminSlideStats`, `InternalAdminPromotionController`, `InternalAdminPromotionIT`.
- catalog: `InternalCatalogController`, `InternalCatalogService`, `ProductRepository`, `InternalCatalogIT`.
- `contracts/openapi/admin-service.yaml` (new), `contracts/asyncapi/khmercraft-events.yaml`, root `pom.xml`; docs listed in S077.

## 4. Open decisions (defaults applied)

- **Q-123:** admin overview and sellers list follow the legacy shapes and parameters; the spec's sellers `status`/`plan` filters are not read; degraded sections are null and named; a complete overview is cached 60 s.
- Q-117…Q-122 still open (analytics, share).

## 5. Known broken / partial

- P12-T12 settings, P12-T13 (audit, delegation), P12-T14 backfill not built; Mailpit evidence for G5 not taken; the support ETL not run on the production copy.
- The gateway routes only auth, catalog, store and cart; support, notification, analytics, share and admin are not routed.
- admin-service needs at runtime: `AUTH_SERVICE_URI`, `CATALOG_SERVICE_URI`, `STORE_SERVICE_URI`, `PAYMENT_SERVICE_URI`, `PROMOTION_SERVICE_URI`, `SERVICE_TOKEN_SECRET`, `JWT_ISSUER`, `JWT_AUDIENCE`, `JWT_JWK_SET_URI`.
- **BUG-043 (S2):** store-service calls an auth route that does not exist, inside `@Transactional createStore`; needs a spec decision.
- Still open from earlier phases: P11 POS ETL and PayWay callbacks for POS; `BUG-041`, `BUG-042`; Q-83; the P10 staging slide payment. Port clash: media-service and review-service both default to 8089.

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations, the spec, `D:\khmer-craft-share` (read-only; do not run it).

## 7. Environment notes

- JDK: `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`; run `.\mvnw.cmd` from PowerShell. Docker Desktop must be running (Testcontainers: Postgres, RabbitMQ, Redis, `mongo:8.0` for the ETL tests).
- Ports: auth 8082, notification 8083, catalog 8084, store 8085, cart 8086, order 8087, payment 8088, media/review 8089, payout 8090, promotion 8091, pos 8092, support 8093, analytics 8094, share 8095, admin 8096.
- `AdminFlowIT` stubs all five services with one JDK `HttpServer` on `/internal/` and moves a test clock to test the 60 s cache.
- Run `bash scripts/ci/verify-contracts.sh main HEAD` after every contract export (MIS-019).
- Contract export: set `OPENAPI_CONTRACT_EXPORT=true` and run the service's `OpenApiContractIT`.
