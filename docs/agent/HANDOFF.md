# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S073 · 2026-12-22 · Agent: Claude · Branch: `feat/p12-support-service` (from `main` `7f4bcdc`, committed, not merged)

## 1. Phase state

- **Current phase:** P12 — Support, notifications, analytics, share and admin, started under exception `ISS-023` (P6 and P8–P11 gates still open). Split into one branch per service; `support-service` is the first.
- **Last completed work:** `services/support-service` (`P12-T1`, most of `P12-T2`): seller, buyer and admin cases, the status machine, case numbering, replies by role, three outbox events, the legacy `supportcases` ETL, OpenAPI `support-service.yaml`, AsyncAPI `support.*`. See `SESSION_LOG.md` S073. P11 is on `main` (`7f4bcdc`, CI green).
- **Next exact action:** owner review, then squash-merge `feat/p12-support-service` to `main` and push (commit message: `p12/support: implement support-service cases, status machine and events (P12-T1, P12-T2, SUPPORT-1 to SUPPORT-4, STORE-13, STORE-14)`). Then start `notification-service` on a new branch: P12-T3 (consume events → in-app rows + email, 14 templates), P12-T4 (SSE + polling fallback), P12-T5 (preferences).

## 2. Verification status

- `.\mvnw.cmd -B -o -pl services/support-service verify` — exit 0, BUILD SUCCESS: 69 unit + 14 IT, 0 failures; JaCoCo (incl. 100% branch on `SupportStatusPolicy`), Checkstyle 0, SpotBugs 0.
- `.\mvnw.cmd -B -o -pl platform/platform-test test -Dtest=EventContractTest` — 8 green.
- `npx @redocly/cli@2.87.0 lint contracts/openapi/support-service.yaml` — valid, 1 warning (license). `npx @asyncapi/cli@6.2.2 validate contracts/asyncapi/khmercraft-events.yaml` — valid (1 info).
- Full reactor `clean verify` not run locally; CI on the pushed `main` commit is the full check.

## 3. Files touched

- `services/support-service/**` — the new service (domain, service, api, client, config, migration, tests, `V2__support_schema.sql`); the `.gitkeep` placeholder is removed.
- `pom.xml` — module + `*SupportStatusPolicy` 100% branch rule.
- `contracts/openapi/support-service.yaml` (new), `contracts/asyncapi/khmercraft-events.yaml` (support messages, schemas, `supportServiceSends`).
- Docs listed in `SESSION_LOG.md` S073.

## 4. Open decisions (defaults applied)

- Q-107…Q-111 in `open-questions.md`. The ones the owner should look at first:
  - **Q-107:** the legacy seller list stays a bare array and the legacy reply answers `200` with `{text}` accepted; `/api/v1` uses pages and `201` as §20.11 says.
  - **Q-108:** a buyer's case must name a store (the DDL keeps `store_id` NOT NULL); the store's owner handles it. No endpoint yet lets a buyer read or answer their case (`TODO(decision)` in `SupportCaseService.buyerOpen`).
  - **Q-109:** the side moves of the status machine (reopen from `RESOLVED`, `IN_PROGRESS ↔ WAITING_FOR_SELLER`), reply effects by role, and the admin reply endpoint taken from §5.11.
  - **Q-110:** message names are "Store Owner" / "Psara Support" / "Customer" until auth-service has a user lookup (`TODO(decision)`).
- Q-10: `disputes`/`dispute_notes` not created; the dispute-to-refund saga waits for a specified endpoint.

## 5. Known broken / partial

- P12: notification in-app/SSE, analytics, share and admin services are not started. The support ETL is tested against a Mongo container only; not yet run on the production copy.
- No consumer of the `support.*` events exists yet (notification-service, P12-T3).
- Still open from earlier phases: P11 POS ETL on the production copy and PayWay callbacks for POS; `BUG-041`, `BUG-042`; the Q-83 bank reconciliation; the P10 staging slide payment. Port clash: media-service and review-service both default to 8089.

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations, the spec, `D:\khmer-craft-share` (read-only; do not run it). `V2__support_schema.sql` is not applied to any shared database yet.

## 7. Environment notes

- JDK: `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`; run `.\mvnw.cmd` from PowerShell. Docker Desktop must be running (Testcontainers: Postgres, RabbitMQ, Redis, `mongo:8.0` for the ETL tests).
- support-service: port 8093, schema `support`, env `DB_SUPPORT_*` (role `svc_support` already in `10-service-schemas.sql`), `STORE_SERVICE_URI`. Ports in use: auth 8082, notification 8083, catalog 8084, store 8085, cart 8086, order 8087, payment 8088, media/review 8089, payout 8090, promotion 8091, pos 8092, support 8093.
- Contract export: set `OPENAPI_CONTRACT_EXPORT=true` and run the service's `OpenApiContractIT`.
