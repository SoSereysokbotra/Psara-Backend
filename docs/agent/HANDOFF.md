# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S078 · 2026-12-22 · Agent: Claude · Branch: `feat/p12-admin-settings-audit` (from `main` `e01ac45`, committed, not pushed)

## 1. Phase state

- **Current phase:** P12 (support, notifications, analytics, share and admin), running under exception `ISS-023`; the P6 and P8–P11 gates are still open.
  - On `main`: support, notification, analytics, share and admin overview/sellers (`e01ac45`).
  - **Main CI is red on `e01ac45`** (ISS-026): `InternalAdminPromotionIT` expected 2 pending slides but found 3 (left by `PromotionFlowIT` on Linux). The fix is on this branch.
- **Last completed work:**
  - P12-T12 settings: `GET|PUT /api/admin/settings` (+ `/api/v1`), which combines payout settings with `planPrices` (Q-125).
  - P12-T13 admin audit: `admin_audit_log` is filled from `admin.action.performed.v1`. Six owning services append that event in their own transactions (Q-124).
  - See `SESSION_LOG.md` S078.
- **Next exact action:**
  1. Owner approval to push and squash-merge this branch to `main`. Commit message: `P12/admin-service: settings and admin audit log; test isolation fix for main (P12-T12, P12-T13, ISS-026)`.
  2. Watch CI. When green, close ISS-026.
  3. Next P12 work: P12-T5 (notification preferences, Q-115), P12-T14 (analytics backfill; needs an order list route), P12-T15 (fixtures). Then the G5 gate evidence (Mailpit).

## 2. Verification status

- `./mvnw -B -o -fae -pl <touched modules> verify -Dfailsafe.runOrder=reversealphabetical` (PowerShell `.\mvnw.cmd` for the platform modules). Each module had coverage met, Checkstyle 0 and SpotBugs 0:

  | Module | Tests |
  |---|---|
  | platform-common | 49 |
  | platform-security | 100 |
  | auth | 32 unit + 168 IT |
  | catalog | 52 + 178 |
  | store | 64 IT |
  | payment | 6 + 11 |
  | payout | 27 + 20 |
  | promotion | 49 + 14 |
  | admin | 7 + 18 |

- Catalog and admin failed on the first run:
  - Catalog: an older category count over the whole table; now scoped to its own categories.
  - Admin: a down upstream answered 500; now `503 UPSTREAM_UNAVAILABLE`.
  - Both passed on the rerun.
- Admin contract: `redocly lint` valid; `redocly diff` against main shows 0 major, 2 minor. `asyncapi validate`: 0 errors. Run `bash scripts/ci/verify-contracts.sh main HEAD` after the commit.
- Full reactor not run locally (CI runs it).

## 3. Files touched

- **platform-common:** `audit/AdminAction`, `audit/RequestOrigin` (+ test).
- **platform-security:** `web/RequestOrigins` (+ test).
- **auth:** `AdminUserService` (audit event; the interim log line is removed), `AdminUserIT`.
- **catalog:** `AdminCatalogService` (status/unpublish audit), `AdminCatalogIT`.
- **store:** `SellerApplicationService` (review audit), `StoreWriteIT`.
- **payout:** `PayoutAuditor` (also emits), `SettingsService.update(UUID, …)`, new `InternalAdminPayoutController`, `PayoutFlowIT.settingsThroughAdminService`.
- **promotion:** `PromotionAuditor` (also emits), `PromotionFlowIT`, `InternalAdminPromotionIT` (cleans before each test).
- **payment:** new `PlanPriceService`, `InternalAdminPaymentController` (plan-prices routes), `InternalAdminPaymentIT` (cleans before each test, plus a plan-prices test).
- **admin-service:**
  - Configuration: `pom.xml` (jdbc, amqp, messaging, flyway, postgres), `application.yml`, `db/migration/V2__admin_audit_log.sql`.
  - New classes: `AdminActionConsumer`, `ActorEmails`, `AuditTrail`, `AuditLogRepository`, `AuditAddresses`, `AuditQueueConfiguration`, `AdminSettingsService`, `SettingsView`.
  - Changed: `Upstreams` (payout client, settings commands, user email), `AdminConfiguration`, `AdminSecurityConfiguration` (PUT settings), `AdminController`, `AdminExceptionHandler` (upstream failure is 503), `AdminViews.Settings`.
  - Tests: `AdminFlowIT` (settings), `AdminAuditIT` (new).
- **Contracts:** `contracts/openapi/admin-service.yaml`, `contracts/asyncapi/khmercraft-events.yaml`.
- **Docs:** listed in S078.

## 4. Open decisions (defaults applied)

- **Q-124 (audit):**
  - The owner appends the event in its own transaction, and admin-service stores it once per event id.
  - The actor email is read from auth before the consumer transaction.
  - If auth is down, the message is retried, then dead-lettered to `dlq.admin.audit`.
  - There is no read route.
- **Q-125 (settings):**
  - The write order is payout, then payment, and it is not atomic: if payout is saved and payment then fails, the answer is `503` with `details.saved = payout`.
  - Delivery fee and feature flags are not built.
- Q-117…Q-123 are still open.

## 5. Known broken / partial

- Main is red until this branch merges (ISS-026).
- Not built: P12-T5 preferences and P12-T14 backfill. The Mailpit evidence for G5 has not been taken. The support ETL has not been run on the production copy.
- The gateway routes only auth, catalog, store and cart; support, notification, analytics, share and admin are not routed.
- admin-service now also needs `DB_ADMIN_URL`, `DB_ADMIN_USER`, `DB_ADMIN_PASSWORD`, `RABBITMQ_*` and `PAYOUT_SERVICE_URI`, besides the five service URIs, `SERVICE_TOKEN_SECRET` and the JWT settings.
- Dispute resolution and refund approval emit no audit event: they have no admin route yet.
- **BUG-043 (S2):** store-service calls an auth route that does not exist, inside `@Transactional createStore`.
- Still open from earlier phases: BUG-041, BUG-042, Q-83, the P11 POS ETL, and the media/review port clash (both 8089).

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations, the spec, `D:\khmer-craft-share` (read-only; do not run it).

## 7. Environment notes

- **JDK:** `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`. Run `.\mvnw.cmd` from PowerShell, or `./mvnw` from Git Bash with `JAVA_HOME` exported.
- **Docker Desktop** must be running for Testcontainers.
- **Ports:** auth 8082, notification 8083, catalog 8084, store 8085, cart 8086, order 8087, payment 8088, media/review 8089, payout 8090, promotion 8091, pos 8092, support 8093, analytics 8094, share 8095, admin 8096.
- **After changing a platform module**, install it (`-pl platform/... install -DskipTests`) or build with `-am` before running a single service (MIS-020).
- **Before merging new ITs**, run the module once with `-Dfailsafe.runOrder=reversealphabetical` (MIS-021).
- **Output filters:** don't pipe Maven through PowerShell `Select-Object -First N`; it stops the build. Write the log to a file and grep it.
- **Contracts:** after every export, run `bash scripts/ci/verify-contracts.sh main HEAD` (MIS-019). To export, set `OPENAPI_CONTRACT_EXPORT=true` and run the service's `OpenApiContractIT`.
