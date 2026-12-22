# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S080 · 2026-12-22 · Agent: Claude · Branch: `fix/bug-043-store-onboarding` (from `main` `88b20b5`, committed, not pushed)

## 1. Phase state

- **Current phase:** P12 (support, notifications, analytics, share and admin), running under exception `ISS-023`; the P6 and P8–P11 gates are still open. Main CI is green on `88b20b5` (notification preferences).
- **Last completed work:** BUG-043. Opening a store now calls a real auth route, `POST /internal/users/{id}/seller-onboarding`, before store-service's transaction. It checks the account is active and verified and makes a BUYER a SELLER with a new session when the onboarding names a plan or payment method (Q-126). See `SESSION_LOG.md` S080.
- **Next exact action:**
  1. Owner approval to push and squash-merge this branch to `main`. Commit message: `P7/store-service: store creation calls a real auth onboarding route outside its transaction (BUG-043, Q-126)`.
  2. BUG-041: order-service partial refunds (`orders.refunded_amount` and `refund_status = FULL`).
  3. BUG-042: media-service rejects a PDF receipt sent as a data URL.
  4. Then P13 (gateway routes for every service), under the ISS-023 exception.

## 2. Verification status

- `./mvnw -B -fae -pl services/auth-service,services/store-service clean verify -Dfailsafe.runOrder=reversealphabetical`: BUILD SUCCESS. auth 32 unit + 173 IT, store 17 unit + 65 IT; coverage met, Checkstyle 0, SpotBugs 0.
- No OpenAPI change. Run `bash scripts/ci/verify-contracts.sh main HEAD` after the commit.
- Full reactor not run locally (CI runs it).

## 3. Files touched

- **auth-service:** new `service/SellerOnboardingService`, new `api/InternalSellerOnboardingController`, new test `InternalSellerOnboardingIT`.
- **store-service:** `service/StoreWriteService` (auth first, then a `TransactionTemplate`), `service/AuthClient` (forwards address and user agent), `api/StoreWriteController` (passes the request origin), `StoreWriteIT` (fixture-backed stub, request check, outage test).
- **Contracts:** new `contracts/fixtures/internal/seller-onboarding-response.json`.
- **Docs:** `BUGS.md`, `open-questions.md` (Q-126), `SERVICE_CATALOG.md`, `SECURITY_ARCHITECTURE.md`, `PROGRESS.md`, `SESSION_LOG.md`, this file.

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
- **BUG-041, BUG-042 (S2):** still open; next on the list.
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
