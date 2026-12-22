# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S079 · 2026-12-22 · Agent: Claude · Branch: `feat/p12-notification-preferences` (from `main` `c29c066`, committed, not pushed)

## 1. Phase state

- **Current phase:** P12 (support, notifications, analytics, share and admin), running under exception `ISS-023`; the P6 and P8–P11 gates are still open.
  - On `main`: support, notification, analytics, share, admin overview/sellers, admin settings and the admin audit log. Main CI is green on `c29c066`.
- **Last completed work:**
  - P12-T5 notification preferences: `notification_preferences` per category (ORDER, ADVERTISEMENT, FINANCE, SUPPORT, REVIEW, STORE), `GET|PUT /api/notifications/preferences` (+ `/api/v1`). Intake and every dispatch attempt skip a channel that is off; verify-email and password-reset (`email.requested.v1`) always send.
  - The routes are not in §20.16: the owner chose to build them (A-1 deviation, Q-115).
  - See `SESSION_LOG.md` S079.
- **Next exact action:**
  1. Owner approval to push and squash-merge this branch to `main`. Commit message: `P12/notification-service: notification preferences per category; critical email bypasses them (P12-T5, Q-115)`.
  2. Next P12 work: P12-T14 (analytics backfill; needs an order list route), P12-T15 (fixtures), then the G5 gate evidence (Mailpit).

## 2. Verification status

- `./mvnw -B -pl services/notification-service clean verify -Dfailsafe.runOrder=reversealphabetical`: BUILD SUCCESS, 38 unit + 33 IT, coverage met, Checkstyle 0, SpotBugs 0.
- `contracts/openapi/notification-service.yaml` re-exported (`OPENAPI_CONTRACT_EXPORT=true`). Run `bash scripts/ci/verify-contracts.sh main HEAD` after the commit.
- Full reactor not run locally (CI runs it). No other module changed.

## 3. Files touched

- **notification-service main:**
  - `db/migration/V5__notification_preferences.sql` (new table).
  - `domain/NotificationCategory` (new; moved out of `SellerNotificationController`), `domain/Delivery` (new).
  - `service/NotificationPreferences` (new: read, list, partial update with validation).
  - `service/NotificationIntake`, `service/NotificationDispatcher` (apply preferences).
  - `api/NotificationController` (preferences routes), `api/SellerNotificationController` (uses the moved enum).
- **notification-service tests:** `NotificationFlowIT` (+5 tests, `put` helper), `OpenApiContractIT` (paths), `api/FeedCategoryTest` (moved enum).
- **Contracts:** `contracts/openapi/notification-service.yaml`.
- **Docs:** `open-questions.md` (Q-115, Q-10), `PHASE-P12.md`, `DATA_MODEL.md`, `SERVICE_CATALOG.md`, `API_CONTRACT_STRATEGY.md`, `TRACEABILITY.md`, `PROGRESS.md`, `SESSION_LOG.md`, this file.

## 4. Open decisions (defaults applied)

- **Q-115 (preferences):**
  - The preference `type` is a notification category (the seller feed's event families), not an event type.
  - `PUT` changes only the flags given, all or nothing, and answers the whole list.
  - An email turned off before a retry is not sent; the dispatch closes `DONE`.
  - "Critical" = `email.requested.v1` (verify-email, password-reset); every other email can be turned off.
  - No client calls the routes yet.
- Q-117…Q-125 are still open.

## 5. Known broken / partial

- Not built: P12-T14 backfill. The Mailpit evidence for G5 has not been taken. The support ETL has not been run on the production copy.
- The gateway routes only auth, catalog, store and cart; support, notification, analytics, share and admin are not routed.
- Dispute resolution and refund approval emit no audit event: they have no admin route yet.
- **BUG-043 (S2):** store-service calls an auth route that does not exist, inside `@Transactional createStore`.
- Still open from earlier phases: BUG-041, BUG-042, Q-83, the P11 POS ETL, and the media/review port clash (both 8089).

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations (notification `V4` still says the preferences table is not created; leave it, `V5` creates it), the spec, `D:\khmer-craft-share` (read-only; do not run it).

## 7. Environment notes

- **JDK:** `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`. Run `.\mvnw.cmd` from PowerShell, or `./mvnw` from Git Bash with `JAVA_HOME` exported.
- **Docker Desktop** must be running for Testcontainers.
- **Ports:** auth 8082, notification 8083, catalog 8084, store 8085, cart 8086, order 8087, payment 8088, media/review 8089, payout 8090, promotion 8091, pos 8092, support 8093, analytics 8094, share 8095, admin 8096.
- **After changing a platform module**, install it (`-pl platform/... install -DskipTests`) or build with `-am` before running a single service (MIS-020).
- **Before merging new ITs**, run the module once with `-Dfailsafe.runOrder=reversealphabetical` (MIS-021).
- **A `NoClassDefFoundError` naming a class without its package** means a stale class in `target/` (the IDE compiler can write one while a file has an error): run with `clean`.
- **Output filters:** don't pipe Maven through PowerShell `Select-Object -First N`; it stops the build. Write the log to a file and grep it.
- **Contracts:** after every export, run `bash scripts/ci/verify-contracts.sh main HEAD` (MIS-019). To export, set `OPENAPI_CONTRACT_EXPORT=true` and run the service's `OpenApiContractIT`.
