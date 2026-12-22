# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S076 · 2026-12-22 · Agent: Claude · Branch: `feat/p12-share-service` (on `main` `b34fa90`; squash-merged with owner approval)

## 1. Phase state

- **Current phase:** P12 — Support, notifications, analytics, share and admin, started under exception `ISS-023` (P6 and P8–P11 gates still open). One branch per service: support-service (`18ca11c`), notification-service (`a6a1ba8`) and analytics-service (`a301dc0`) are on `main`; share-service is the fourth.
- **Last completed work:** `services/share-service` P12-T11: product and store Open Graph pages on the legacy paths and `/api/v1`, legacy preview rules (Q-122), one generic `404` page that names nothing, `503` + `no-store` when catalog or store is down. See `SESSION_LOG.md` S076.
- **Next exact action:** confirm main CI on the share-service merge, then start `admin-service` (P12-T12, T13) on a new branch.

## 2. Verification status

- `.\mvnw.cmd -B -o -pl services/share-service verify` — exit 0, BUILD SUCCESS: 12 unit + 10 IT (`ShareFlowIT` 9, `OpenApiContractIT` 1); JaCoCo met, Checkstyle 0, SpotBugs 0.
- Full reactor on this branch not run locally.

## 3. Files touched

- `services/share-service/**` (new): `pom.xml`, `application.yml`; api (`ShareController`), service (`SharePreviews`), domain (`SharePreview`, `Texts`), web (`SharePage`), clients (`CatalogClient`, `StoreClient`, `UpstreamUnavailableException`), config (`ShareConfiguration`, `ShareSecurityConfiguration`, `ShareLinks`); tests (`ShareFlowIT`, `OpenApiContractIT`, `SharePageTest`, `TextsTest`, `ShareLinksTest`, `ShareArchitectureTest`, test `application-test.yml`).
- Root `pom.xml` (module). `contracts/openapi/share-service.yaml` (new).
- Docs listed in `SESSION_LOG.md` S076.

## 4. Open decisions (defaults applied)

- **Q-122:** share pages follow the legacy module with the name Psara; a product by id only; a store key limited to letters, digits, marks, `-`, `_`; category matched by catalog's own filter; an upstream failure is `503` + `no-store` instead of the cached `404`.
- Q-117…Q-121 (analytics) are still open; see S075.

## 5. Known broken / partial

- **Main CI (ISS-025, MITIGATED):** `a6a1ba8` and `a301dc0` failed 35 s into `./mvnw -B -ntp verify` with no Maven cache restored. `b34fa90` caches `~/.m2/repository` and `~/.m2/wrapper` with `actions/cache` v6.1.0 and a `maven-<os>-` restore key; run 51039831682 is green. The red job logs were never read (they need a GitHub login), so a failed Maven Central download is likely, not confirmed. If CI fails again early, ask the owner for the job log first.
- **BUG-043 (S2):** store-service calls an auth route that does not exist, inside `@Transactional createStore`. Not fixed: needs a spec decision.
- P12: admin-service not started; P12-T14 backfill not built; Mailpit evidence for the 14 templates (G5) not taken; the support ETL not run on the production copy.
- The gateway routes only auth, catalog, store and cart; the P12 services (support, notification, analytics, share) are not routed yet.
- share-service needs at runtime: `WEB_URL`, `API_PUBLIC_URL`, `CATALOG_SERVICE_URI`, `STORE_SERVICE_URI`, `JWT_ISSUER`, `JWT_AUDIENCE`, `JWT_JWK_SET_URI`, `SERVICE_TOKEN_SECRET`.
- Still open from earlier phases: P11 POS ETL on the production copy and PayWay callbacks for POS; `BUG-041`, `BUG-042`; the Q-83 bank reconciliation; the P10 staging slide payment. Port clash: media-service and review-service both default to 8089.

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations, the spec, `D:\khmer-craft-share` (read-only; do not run it).

## 7. Environment notes

- JDK: `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`; run `.\mvnw.cmd` from PowerShell. Docker Desktop must be running (Testcontainers: Postgres, RabbitMQ, Redis, `mongo:8.0` for the ETL tests).
- Ports: auth 8082, notification 8083, catalog 8084, store 8085, cart 8086, order 8087, payment 8088, media/review 8089, payout 8090, promotion 8091, pos 8092, support 8093, analytics 8094, share 8095.
- share tests: `application-test.yml` sets `WEB_URL`/`API_PUBLIC_URL` to `psara.test` hosts; `ShareFlowIT` stubs catalog and store with a JDK `HttpServer`.
- Linux reproduction of CI: `git -c core.autocrlf=false archive <sha>` into a folder, then `docker run eclipse-temurin:21-jdk` with the folder, a Maven volume and the Docker socket mounted, `./mvnw -B -ntp verify`.
- Contract export: set `OPENAPI_CONTRACT_EXPORT=true` and run the service's `OpenApiContractIT`.
