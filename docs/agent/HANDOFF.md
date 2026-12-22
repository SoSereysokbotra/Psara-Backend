# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S074 · 2026-12-22 · Agent: Claude · Branch: `feat/p12-notification-service` (from `main` `18ca11c`, committed, not merged)

## 1. Phase state

- **Current phase:** P12 — Support, notifications, analytics, share and admin, started under exception `ISS-023` (P6 and P8–P11 gates still open). One branch per service: support-service is on `main` (`18ca11c`, CI green); notification-service is the second.
- **Last completed work:** `services/notification-service` P12-T3 and P12-T4: 20 domain event types → in-app notifications and event-driven email through a dispatch queue, `notification.created.v1`, list/read/read-all, SSE with resume, the legacy seller feed; auth-service `GET /internal/users/{id}`. P12-T5 (preferences) is not built: no endpoint is specified (Q-115). See `SESSION_LOG.md` S074.
- **Next exact action:** owner review, then squash-merge `feat/p12-notification-service` to `main` and push (commit message: `P12/notification-service: in-app notifications, SSE and event-driven email (P12-T3, P12-T4, NOTIF-1 to NOTIF-4)`). Then start `analytics-service` on a new branch: P12-T6 (dims + `fact_sales`, idempotent on `order_line_id`), P12-T7 (consumers), P12-T8 (rollups).

## 2. Verification status

- `.\mvnw.cmd -B -o -pl services/notification-service,services/auth-service verify` — exit 0, BUILD SUCCESS, 6:47 min. notification-service: 38 unit (`FeedCategoryTest` 11, `NotificationRulesTest` 14, `NotificationArchitectureTest` 3, `NotificationDispatcherTest` 1, `NotificationStreamTest` 1, plus the P1 tests 8) + 28 IT (`NotificationFlowIT` 18, `EmailRequestedConsumerIT` 9, `OpenApiContractIT` 1). auth-service: 32 unit + 167 IT incl. `InternalUserIT` 2. 0 failures; JaCoCo met, Checkstyle 0, SpotBugs 0 in both.
- `npx @redocly/cli@2.87.0 lint contracts/openapi/notification-service.yaml` — valid, 1 warning (license). `npx @asyncapi/cli@6.2.2 validate contracts/asyncapi/khmercraft-events.yaml` — valid (1 info).
- Full reactor `clean verify` not run locally; CI on the pushed `main` commit is the full check.

## 3. Files touched

- `services/notification-service/**` — domain (`NotificationRules`, `Intent`, `Recipient`, `EventFacts`), service (`NotificationIntake`, `NotificationDispatcher`, `Dispatches`, `Inbox`, `NotificationStream`, `NotificationQueries`, `ReadModels`), api (two controllers, exception handler), clients, config (scheduling, RestClients, security, queue binding), `V4__notification_inbox.sql`, tests (`NotificationRulesTest`, `FeedCategoryTest`, `NotificationDispatcherTest`, `NotificationStreamTest`, `NotificationArchitectureTest`, `NotificationFlowIT`, `OpenApiContractIT`, test `application-test.yml`), `EmailRequestedConsumerIT` contract check now includes sent types.
- `services/auth-service/**` — `InternalUserController`, `UserDirectory`, `InternalUserIT`, `application.yml` (service-token secret).
- `contracts/openapi/notification-service.yaml` (new), `contracts/fixtures/internal/user-response.json` (new), `contracts/asyncapi/khmercraft-events.yaml`.
- Docs listed in `SESSION_LOG.md` S074.

## 4. Open decisions (defaults applied)

- Q-112…Q-116 in `open-questions.md`. The ones the owner should look at first:
  - **Q-113:** who gets notified of what. No seller "new order" notification, because the as-built `order.placed.v1` has no `storeId` (ISS-024).
  - **Q-115:** no notification preferences: no table, no endpoint; every email a rule names is sent.
  - **Q-112:** email retries 5 times (30 s doubling to 30 min), then the dispatch row is `FAILED`. That row is the dead letter, not a RabbitMQ DLQ.
  - **Q-116:** read-all is `POST` (§20.16), not the §5.10 `PATCH`; the legacy and v1 list shapes are the same.
- Q-110: auth-service now has the user lookup, but support still shows fixed sender names until the owner decides.

## 5. Known broken / partial

- **BUG-043 (S2):** store-service `AuthClient` calls `POST /internal/users/{id}/seller-onboarding`, which auth-service does not have, and does so inside `@Transactional` `createStore`. Against a real auth-service, store creation answers `503`. Not fixed: it needs a spec decision.
- P12: analytics, share and admin services are not started. Mailpit evidence for the 14 templates (G5) has not been taken. The support ETL has not been run on the production copy.
- notification-service now needs `JWT_ISSUER`, `JWT_AUDIENCE`, `JWT_JWK_SET_URI`, `SERVICE_TOKEN_SECRET`, `AUTH_SERVICE_URI`, `STORE_SERVICE_URI` at runtime. auth-service now needs `SERVICE_TOKEN_SECRET`.
- Still open from earlier phases: P11 POS ETL on the production copy and PayWay callbacks for POS; `BUG-041`, `BUG-042`; the Q-83 bank reconciliation; the P10 staging slide payment. Port clash: media-service and review-service both default to 8089.

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations, the spec, `D:\khmer-craft-share` (read-only; do not run it). `V4__notification_inbox.sql` is not applied to any shared database yet.

## 7. Environment notes

- JDK: `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`; run `.\mvnw.cmd` from PowerShell. Docker Desktop must be running (Testcontainers: Postgres, RabbitMQ, Redis, `mongo:8.0` for the ETL tests).
- notification-service: port 8083, schema `notification`. Ports in use: auth 8082, notification 8083, catalog 8084, store 8085, cart 8086, order 8087, payment 8088, media/review 8089, payout 8090, promotion 8091, pos 8092, support 8093.
- notification tests: `application-test.yml` sets the dispatch interval and the stream heartbeat to 1 h, so tests call `dispatchDue()` and `heartbeat()` themselves. `NotificationFlowIT` and `OpenApiContractIT` disable Rabbit listeners, so a cached context never competes with `EmailRequestedConsumerIT`.
- Contract export: set `OPENAPI_CONTRACT_EXPORT=true` and run the service's `OpenApiContractIT`.
