# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S082 · 2026-12-22 · Agent: Claude · Branches: `fix/bug-041-partial-refunds` (from `main` `26280ea`) and `fix/bug-042-pdf-receipts` (stacked on it); both committed, not pushed

## 1. Phase state

- **Current phase:** P12 (support, notifications, analytics, share and admin), running under exception `ISS-023`; the P6 and P8–P11 gates are still open. BUG-043 (store creation) merged as `26280ea`.
- **Last completed work:**
  - BUG-041 (`fix/bug-041-partial-refunds`): `OrderLifecycleService.markRefunded` adds each refund to `refundedAmount`, capped at the total. See S081.
  - BUG-042 (`fix/bug-042-pdf-receipts`): `POST /internal/media/from-data-uri` takes an optional `kind`; payout receipts are sent as `DOCUMENT`, so a PDF is accepted. See S082.
- **Next exact action:**
  1. Owner approval to push both branches and squash-merge them to `main` in order: BUG-041 (`P5/order-service: partial refunds add up to the refunded total (BUG-041)`), then BUG-042 (`P9/payout-service: PDF payout receipts are stored as documents (BUG-042)`).
  2. Then P13 (gateway routes for every service), under the ISS-023 exception.

## 2. Verification status

- `./mvnw -B -pl services/order-service clean verify -Dfailsafe.runOrder=reversealphabetical`: BUILD SUCCESS, 8 unit + 154 IT.
- `./mvnw -B -fae -pl services/media-service,services/payout-service clean verify -Dfailsafe.runOrder=reversealphabetical`: BUILD SUCCESS, media 4 + 3, payout 27 + 20.
- Coverage met, Checkstyle 0, SpotBugs 0 in all three. No contract change. Full reactor not run locally (CI runs it).

## 3. Files touched

- **order-service:** `service/OrderLifecycleService` (`markRefunded`), `OrderLifecycleIT`.
- **media-service:** `api/InternalMediaController` (`kind`), `service/MediaService` (`importFromDataUri` takes the kind), `MediaFlowIT`.
- **payout-service:** `client/MediaClient` (`storeDocument`), `service/PayoutService` (receipts), `migration/LegacyPayoutMigration` (`proofUrl`), `PayoutFlowIT`.
- **Docs:** `BUGS.md`, `SERVICE_CATALOG.md`, `SESSION_LOG.md`, this file.

## 4. Open decisions (defaults applied)

- **Q-126 (store creation):**
  - Only store-service may call the onboarding route; any other service gets `404`.
  - Email verification is always required, as login requires it; the legacy app enforced it only with a mail provider.
  - The token version is not bumped: the old BUYER token only carries fewer rights.
  - If the store write fails after the promotion, the account is a SELLER without a store; creating it again works.
  - Not in this fix: the legacy `accessToken` body field, and opening an already approved applicant's store as verified.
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
- No open defects in `BUGS.md` once both branches merge.
- Still open from earlier phases: Q-83, the P11 POS ETL, and the media/review port clash (both 8089).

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
