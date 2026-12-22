# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S072 · 2026-12-22 · Agent: Claude · Branch: `feat/p11-pos-service` (from `main` `0e6ec09`, committed, not merged)

## 1. Phase state

- **Current phase:** P11 — In-store POS (`services/pos-service`), started under exception `ISS-023` (P7 gate still open).
- **Last completed work:** `pos-service` `P11-T1`–`P11-T13`; payment-service POS KHQR (`/internal/payments/pos-khqr`, `V4__pos_khqr.sql`); catalog-service restocks refunded items from `pos.refund.completed.v1`; new error codes in platform-common (`KHQR_NOT_SET_UP` now 409); OpenAPI `pos-service.yaml`; AsyncAPI `pos.*` events. See `SESSION_LOG.md` S072.
- **Next exact action:** owner review, then squash-merge `feat/p11-pos-service` to `main` and push (commit message: `p11/pos: implement pos-service, POS KHQR and refund restock (P11-T1 to P11-T13, POS-1 to POS-12)`). Then run `LegacyPosMigration` on the production copy to tick the last P11 gate item.

## 2. Verification status

- `.\mvnw.cmd -B -o -pl services/pos-service verify` — exit 0, BUILD SUCCESS: 26 unit + 14 IT, 0 failures; JaCoCo (incl. 100% branch on `ShiftReconciliation`), Checkstyle 0, SpotBugs 0.
- `.\mvnw.cmd -B -o -pl services/payment-service verify` and `-pl services/catalog-service verify` — exit 0, BUILD SUCCESS.
- `ErrorEnvelopeTest` (platform-common) — pass.
- `npx @redocly/cli@2.87.0 lint contracts/openapi/pos-service.yaml` — valid, 1 warning (license). `npx @asyncapi/cli@6.2.2 validate` — valid (1 info). `git diff --check` — exit 0.
- Full reactor `clean verify` not run locally; CI on the pushed `main` commit is the full check.

## 3. Files touched

- `services/pos-service/**` — the new service (domain, service, api, client, config, migration, tests, `V2__pos_schema.sql`).
- `services/payment-service` — `PosKhqrTransaction`, `PosKhqrTransactionRepository`, `PosKhqrService`, `InternalPaymentController`, `V4__pos_khqr.sql`, `PaymentFlowIT`.
- `services/catalog-service` — `PosRefundCompletedConsumer`, `CatalogWriteQueueConfiguration`, `PosRefundCompletedConsumerIT`.
- `platform/platform-common` — `ErrorCode` (+9 codes, `KHQR_NOT_SET_UP` → 409), `ErrorEnvelopeTest`.
- `pom.xml` — module + `*ShiftReconciliation` 100% branch rule.
- `contracts/openapi/pos-service.yaml`, `contracts/asyncapi/khmercraft-events.yaml`.
- Docs listed in `SESSION_LOG.md` S072.

## 4. Open decisions (defaults applied)

- Q-101…Q-106 in `open-questions.md`. The ones the owner should look at first:
  - **Q-103:** a Bakong KHQR pays the seller directly, so the cashier confirms it by ringing up the sale with `paymentTranId` (legacy behaviour). The Bakong account moved from the store document to pos-service.
  - **Q-104:** one refund per sale with a server-computed proportional amount; a repeated void answers `200`; a paid KHQR sale, or a cash sale of a closed shift, must be refunded instead of voided.
  - **Q-106:** the cashier name is the store name until auth-service has a user lookup (`TODO(decision)` in `PosStores`).
- Q-03 and Q-05 carry their P11 outcome.

## 5. Known broken / partial

- P11 gate: the legacy POS ETL is tested against a Mongo container only; not yet run on the production copy.
- PayWay callbacks are not wired for POS KHQR; a PayWay KHQR is settled by polling `check` (Q-103).
- Still open from P9/P10: `BUG-041`, `BUG-042`, the Q-83 bank reconciliation, the P10 staging slide payment. Port clash: media-service and review-service both default to 8089 (payout 8090, promotion 8091, pos 8092).

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations, the spec, `D:\khmer-craft-share` (read-only; do not run it). `V2__pos_schema.sql` and payment `V4__pos_khqr.sql` are not applied to any shared database yet.

## 7. Environment notes

- JDK: `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`; run `.\mvnw.cmd` from PowerShell. Docker Desktop must be running (Testcontainers: Postgres, RabbitMQ, Redis, `mongo:8.0` for the ETL tests).
- pos-service: port 8092, schema `pos`, env `DB_POS_*`, `STORE_SERVICE_URI`, `CATALOG_SERVICE_URI`, `PAYMENT_SERVICE_URI`, `PAYWAY_ENABLED` (shown as `paywayAvailable`). The KHQR simulation exists only with the `dev` profile.
- Contract export: set `OPENAPI_CONTRACT_EXPORT=true` and run the service's `OpenApiContractIT`.
