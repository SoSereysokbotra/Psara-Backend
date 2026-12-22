# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S075 · 2026-12-22 · Agent: Claude · Branch: `feat/p12-analytics-service` (from `main` `a6a1ba8`, committed, not merged)

## 1. Phase state

- **Current phase:** P12 — Support, notifications, analytics, share and admin, started under exception `ISS-023` (P6 and P8–P11 gates still open). One branch per service: support-service (`18ca11c`) and notification-service (`a6a1ba8`) are on `main`; analytics-service is the third.
- **Last completed work:** `services/analytics-service` P12-T6–T10: facts and dims from 17 event types, order facts refreshed from order-service's internal order outside the consumer transaction, daily rollups, seller analytics (legacy `period` + v1 range), seller dashboard, admin overview, report jobs with signed downloads. order-service's `GET /internal/orders/{id}` now also answers `lines[]`. P12-T14 (backfill) is not built. See `SESSION_LOG.md` S075.
- **Next exact action:** owner review, then squash-merge `feat/p12-analytics-service` to `main` and push (commit message: `P12/analytics-service: facts, rollups, seller analytics, dashboard and report jobs (P12-T6 to P12-T10, ANA-1 to ANA-6)`). Then start `share-service` (P12-T11) or `admin-service` (P12-T12, T13) on a new branch.

## 2. Verification status

- `.\mvnw.cmd -B -o -pl services/analytics-service,services/order-service verify` — exit 0, BUILD SUCCESS, 4:46 min. analytics-service: 22 unit + 17 IT (`AnalyticsFlowIT` 16, `OpenApiContractIT` 1). order-service: 8 unit + 153 IT. 0 failures; JaCoCo met (incl. 100% branch on `RefundAllocation`), Checkstyle 0, SpotBugs 0.
- `npx @redocly/cli@2.87.0 lint contracts/openapi/analytics-service.yaml` — valid, 1 warning (license). `npx @asyncapi/cli@6.2.2 validate contracts/asyncapi/khmercraft-events.yaml` — valid (1 info).
- Full reactor on this branch not run locally; CI on the pushed commit is the full check.

## 3. Files touched

- `services/analytics-service/**` (new): `pom.xml`, `application.yml`, `V2__analytics_schema.sql`; domain (`RefundAllocation`, `DateRange`, `LegacyPeriod`, `ReportType`, `ReportFormat`, `Csv`, `StoreDay`, `InvalidRangeException`); service (`AnalyticsIntake`, `OrderRefreshQueue`, `OrderFactsWorker`, `FactStore`, `Dimensions`, `Rollups`, `StoreAccess`, `SellerAnalyticsService`, `SellerDashboardService`, `AdminAnalyticsService`, `ReportQueries`, `ReportService`, `ReportWorker`, `ReportSigner`); consumer; api (three controllers, exception handler); clients; config; tests.
- `services/order-service`: `InternalOrderResponse` (`lines`), `OrderLifecycleIT`.
- Root `pom.xml` (module, coverage rule). `contracts/openapi/analytics-service.yaml` (new), `contracts/asyncapi/khmercraft-events.yaml`.
- Docs listed in `SESSION_LOG.md` S075.

## 4. Open decisions (defaults applied)

- Q-117…Q-121 in `open-questions.md`. The ones the owner should look at first:
  - **Q-120:** the dashboard `balance` is null with `degraded:["balance"]`: payout-service has no internal balance route. Users registered before analytics ran are not counted.
  - **Q-121:** reports are JSON and CSV only (no XLSX); files live in `report_files` behind 15-minute signed links because there is no object store.
  - **Q-119:** the legacy analytics keep legacy quirks: `totalSales` includes cancelled orders, an unknown `period` counts all time.
  - **Q-117:** order facts come from `GET /internal/orders/{id}` after each order or payment event; retries never give up.

## 5. Known broken / partial

- **Main CI for `a6a1ba8` failed** (run 51021680999, job "Build, tests, coverage, and static analysis", reactor step died after 36 s; logs need GitHub auth). A local full reactor `verify` of `a6a1ba8` passed (BUILD SUCCESS, 23 of 23 modules, 35:26 min), so the failure is environmental: rerun the CI job, or the next push re-runs it.
- **BUG-043 (S2):** store-service calls an auth route that does not exist, inside `@Transactional createStore`. Not fixed: needs a spec decision.
- P12: share and admin services are not started; P12-T14 backfill not built (no route lists orders; P5/P6/P9 migrations not run); Mailpit evidence for the 14 templates (G5) not taken; the support ETL not run on the production copy.
- analytics-service needs at runtime: `DB_ANALYTICS_*`, `JWT_ISSUER`, `JWT_AUDIENCE`, `JWT_JWK_SET_URI`, `SERVICE_TOKEN_SECRET`, `REPORT_URL_SECRET` (≥ 32 bytes), `ORDER_SERVICE_URI`, `STORE_SERVICE_URI`, RabbitMQ credentials.
- Still open from earlier phases: P11 POS ETL on the production copy and PayWay callbacks for POS; `BUG-041`, `BUG-042`; the Q-83 bank reconciliation; the P10 staging slide payment. Port clash: media-service and review-service both default to 8089.

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations, the spec, `D:\khmer-craft-share` (read-only; do not run it). `V2__analytics_schema.sql` is not applied to any shared database yet.

## 7. Environment notes

- JDK: `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`; run `.\mvnw.cmd` from PowerShell. Docker Desktop must be running (Testcontainers: Postgres, RabbitMQ, Redis, `mongo:8.0` for the ETL tests).
- Ports: auth 8082, notification 8083, catalog 8084, store 8085, cart 8086, order 8087, payment 8088, media/review 8089, payout 8090, promotion 8091, pos 8092, support 8093, analytics 8094.
- analytics tests: `application-test.yml` sets both worker intervals to 1 h and a test `REPORT_URL_SECRET`, so tests call `refreshDue()` and `runPending()` themselves; `AnalyticsFlowIT` and `OpenApiContractIT` disable Rabbit listeners. The test clock ignores `withZone`, so production code takes market days with `LocalDate.ofInstant(clock.instant(), MARKET_ZONE)`.
- Contract export: set `OPENAPI_CONTRACT_EXPORT=true` and run the service's `OpenApiContractIT`.
