# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S071 · 2026-12-22 · Agent: Claude · Branch: `feat/p10-promotion-service` (from `main` `b44762d`, committed, not merged)

## 1. Phase state

- **Current phase:** P10 — Promotions and discounts (`services/promotion-service`), started under exception `ISS-023` (P7/P9 gates still open).
- **Last completed work:** `promotion-service` `P10-T1`–`P10-T14`; payment-service slide payments (`POST /internal/payments/slides`, `V3__slide_payments.sql`); order-service ignores slide `payment.succeeded.v1`; new error codes in platform-common; OpenAPI `promotion-service.yaml`; AsyncAPI `slide.*` + `PaymentSucceededData`. See `SESSION_LOG.md` S071.
- **Next exact action:** owner review, then squash-merge `feat/p10-promotion-service` to `main` and push (commit message: `p10/promotion: implement promotion-service and slide payments (P10-T1 to P10-T14, PROMO-1 to PROMO-11)`). Then the staging run: one slide paid through the PayWay sandbox, to tick the last P10 gate item.

## 2. Verification status

- `.\mvnw.cmd -B -o -pl services/promotion-service verify` — exit 0, BUILD SUCCESS: 49 unit + 13 IT, 0 failures; JaCoCo, Checkstyle 0, SpotBugs 0.
- `.\mvnw.cmd -B -o -pl services/payment-service,services/order-service verify` — exit 0, BUILD SUCCESS (order 8 + 153, payment 6 + 6).
- Redocly lint on `promotion-service.yaml` and AsyncAPI validate — valid. `git diff --check` — exit 0.
- Full reactor `clean verify` not run locally; CI on the pushed `main` commit is the full check.

## 3. Files touched

- `services/promotion-service/**` — the new service (domain, service, api, event, migration, client, config, tests, `V2__promotion_schema.sql`, `promotion/default-brand-slides.json`).
- `services/payment-service` — `PaymentApplicationService` (slide create/settle/fail), `InternalPaymentController`, `PaymentIntentRepository`, `PaywayTransaction`, `V3__slide_payments.sql`, `PaymentFlowIT`.
- `services/order-service` — `PaymentEventConsumer` (skip slide payments), `OrderLifecycleIT`.
- `platform/platform-common` — `ErrorCode` (+5 codes), `ErrorEnvelopeTest`.
- `pom.xml` — module + `*SlidePricer` 100% branch rule.
- `contracts/openapi/promotion-service.yaml`, `contracts/asyncapi/khmercraft-events.yaml`.
- Docs listed in `SESSION_LOG.md` S071.

## 4. Open decisions (defaults applied)

- Q-87…Q-100 in `open-questions.md`. The ones the owner should look at first:
  - **Q-95:** the curated `BRAND_ADS` fallback (copied from legacy) names Louis Vuitton and Dior and uses Unsplash images. Confirm or replace before go-live.
  - **Q-88:** pay opens a PayWay QR; `isPaid` only from `payment.succeeded.v1`.
  - **Q-89:** sellers can no longer self-approve through `PATCH`.
- **TD-017:** `SLIDE_PAYMENT_MODE=LEGACY_NO_CHARGE` reproduces the legacy free "pay". Default is `PAYWAY`; never set the legacy mode in production.

## 5. Known broken / partial

- P10 gate: staging slide payment through the PayWay sandbox not done.
- `LegacyPromotionMigration` is tested against a Mongo container only; not yet run on the production copy.
- Still open from P9: `BUG-041`, `BUG-042`, the Q-83 bank reconciliation. Port clash: media-service and review-service both default to 8089 (payout 8090, promotion 8091).

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations, the spec, `D:\khmer-craft-share` (read-only; do not run it). `V2__promotion_schema.sql` and payment `V3__slide_payments.sql` are not applied to any shared database yet.

## 7. Environment notes

- JDK: `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`; run `.\mvnw.cmd` from PowerShell. Docker Desktop must be running (Testcontainers: Postgres, RabbitMQ, Redis, `mongo:8.0` for the ETL tests).
- promotion-service: port 8091, schema `promotion`, env `DB_PROMOTION_*`, `SLIDE_PAYMENT_MODE` (default `PAYWAY`), `SLIDE_EXPIRY_INTERVAL_MS` (default 300000).
- Contract export: set `OPENAPI_CONTRACT_EXPORT=true` and run the service's `OpenApiContractIT`.
