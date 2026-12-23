# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S087 · 2026-12-23 · Agent: Claude · Branch: none open; everything is merged to `main` (`b673519`, main CI green)

## 1. Phase state

- **Current phase:** P13 (gateway), started under exception `ISS-023` at the owner's request; the P12 gate (and P5–P11 gates) are still open. BUG-041, BUG-042 and BUG-043 are merged (`40f4c27`, `54283ba`, `26280ea`).
- **Last completed work:**
  - P13-T1/T2 and the external half of T3, merged as `b56eec0` (main CI green): every service's contract paths behind one off-by-default switch per service (Q-127). See S083.
  - P13-T4: request body limits, 6 MB (25 MB multipart), `413 FILE_TOO_LARGE` (Q-128), merged as `2838e80` (main CI green). See S084.
  - P13-T5: a circuit breaker per route around a `GET`/`HEAD`-only retry (Q-129), merged as `991ba21` (main CI green). See S085.
  - P13-T11: `Deprecation`/`Sunset` headers on legacy paths with an `/api/v1` twin, off by default (Q-130), merged as `3668ea9` (main CI green). See S086.
  - P13-T6: aggregated docs from the committed contracts at `/v3/api-docs/<service>`, off by default (Q-131), merged as `b673519` (main CI green). See S087.
- **Next exact action:**
  1. P13-T8: legacy URL parity report (`docs/phases/PHASE-P13.md` §2.2, §5): every legacy route in `D:\khmer-craft-share` (read-only, do not run it) and every §20 path, each mapped to its owning service's contract path or flagged. New branch from `main`.
  2. P13-T7: the contract suite in CI (OpenAPI diff already runs via `scripts/ci/verify-contracts.sh`; add the missing golden-fixture and AsyncAPI checks, and record the Pact decision as an open question if the spec's Q-01 is unresolved).
  3. T9, T10, T12 and T14 need staging and the owner.
  4. Owner decisions waiting: the deprecation and sunset dates (Q-130) and ISS-027 (the seller finance endpoint no service serves).

## 2. Verification status

- `./mvnw -B -pl platform-services/gateway clean verify -Dfailsafe.runOrder=reversealphabetical`: BUILD SUCCESS, 14 unit + 467 IT (`RouteMapIT` 341, `LegacyDeprecationIT` 13, `ApiDocsIT` 3, `RequestSizeIT` 5, `ResilienceIT` 5), coverage met, Checkstyle 0, SpotBugs 0.
- No contract change. Full reactor not run locally (CI runs it).
- Main CI green on `54283ba` (the three bug fixes), `b56eec0` (route table), `2838e80` (size limits), `991ba21` (retries and breakers), `3668ea9` (deprecation headers) and `b673519` (aggregated docs).

## 3. Files touched

- **S087 gateway:** `pom.xml` (copies the contracts into the jar), `docs/ApiDocsConfiguration` (new), `application.yml`; tests `ApiDocsIT` (new), `WebsiteRoutesDisabledIT`, `PackagedJarIT`. Docs: Q-131, `API_CONTRACT_STRATEGY.md` §6, `SECURITY_ARCHITECTURE.md`, `INFRASTRUCTURE_AND_DEPLOYMENT.md`, `PHASE-P13.md`, `PROGRESS.md`, `SESSION_LOG.md`, this file.
- **S086 gateway:** `config/DeprecationProperties` (new), `filter/LegacyDeprecationFilter` (new), `config/GatewayConfiguration` (registers the properties), `application.yml`; tests `LegacyDeprecationIT`, `config/DeprecationPropertiesTest` (new), `WebsiteRoutesDisabledIT`. Docs: Q-130, `API_CONTRACT_STRATEGY.md` §9, `INFRASTRUCTURE_AND_DEPLOYMENT.md`, `PHASE-P13.md`, `PROGRESS.md`, `SESSION_LOG.md`, this file.
- **S085 gateway:** `pom.xml` (reactive Resilience4j breaker), `config/GatewayConfiguration` (`resilient`), `filter/GatewayErrorHandler` (open breaker is 503), `application.yml` (breaker settings); tests `ResilienceIT` (new), `GatewayTestSupport` (`drop=true`, `slow=true`). Docs: Q-129, `INFRASTRUCTURE_AND_DEPLOYMENT.md`, `PHASE-P13.md`, `PROGRESS.md`, `SESSION_LOG.md`, this file.
- **S084 gateway:** `filter/RequestSizeFilter` (new), `filter/GatewayErrorHandler` (a `PlatformException` keeps its code), `config/GatewayProperties` (two limits), `application.yml`; tests `RequestSizeIT` (new), `GatewayTestSupport` (body-reading upstream path). Docs: Q-128, `INFRASTRUCTURE_AND_DEPLOYMENT.md`, `PHASE-P13.md`, `PROGRESS.md`, `SESSION_LOG.md`, this file.
- **S083 gateway main:** `config/RouteTable` (new, reads the table), `config/ServiceRouteProperties` (new, one switch per service), `config/GatewayConfiguration` (routes from the table), `resources/gateway-routes.yml` (new, generated), `resources/application.yml` (16 switches); removed `Auth/Catalog/Store/CartRouteProperties`.
- **gateway tests:** `config/GatewayRouteTableTest` (new), `RouteMapIT` (new), `GatewayTestSupport` (an upstream per service), `AuthRouteIT`, `WebsiteRoutesEnabledIT` (property names; catalog and store writes follow their switch).
- **Docs:** `open-questions.md` (Q-127), `ISSUES.md` (ISS-023, ISS-027), `API_CONTRACT_STRATEGY.md`, `INFRASTRUCTURE_AND_DEPLOYMENT.md`, `PHASE-P13.md`, `PROGRESS.md`, `TRACEABILITY.md`, `TECH_DEBT.md`, `SESSION_LOG.md`, this file.

## 4. Open decisions (defaults applied)

- **Q-127 (route table):**
  - The gateway routes exact contract paths, unchanged, instead of the prefix rewrites of §20.15.
  - A switch moves all of a service's paths and methods, so writes move with reads.
  - Paths no contract declares stay on legacy, and so does `/.well-known/jwks.json` (it moves with the identity cutover, ADR-0023).
  - When a contract changes, rerun the gateway tests with `GATEWAY_ROUTES_EXPORT=true` to regenerate `gateway-routes.yml`.
- **Q-128 (body limits):** every non-multipart body gets the 6 MB limit, not only JSON; a body without a length is counted as it streams; the refusal is `413 FILE_TOO_LARGE`.
- **Q-129 (retries, breakers):** only `GET`/`HEAD` with no answer are retried; a breaker counts only calls with no answer, never a service's own error; no custom fallback bodies; time limiter and bulkhead off.
- **Q-130 (deprecation headers):** off until the owner sets both dates; only legacy paths with an `/api/v1` twin are marked (media and payment have none); RFC 9745/8594 syntax.
- **Q-131 (aggregated docs):** the committed contracts, not the live documents; no Swagger UI bundled; off by default.
- **ISS-027:** `GET /api/sellers/my-stores/{id}/finance` has no service, so it stays on legacy. The owner decides whether payout-service builds it.
- Q-115 and Q-117…Q-126 are still open.

## 5. Known broken / partial

- The finance endpoint is missing (ISS-027).
- The media and review services both default to port 8089, so one URI must be set explicitly when both switches are on.
- P13-T7…T10 and T12…T15 are not started. Breaker state is per gateway instance.
- Not built: P12-T14 backfill. The G5 Mailpit evidence has not been taken. The support ETL has not been run on the production copy.
- Still open from earlier phases: Q-83 and the P11 POS ETL.
- No open defects in `BUGS.md`.

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations, the spec, `D:\khmer-craft-share` (read-only; do not run it).
- Do not hand-edit `gateway-routes.yml`; regenerate it.

**Owner working rules:** push and squash-merge each finished, verified task branch to `main` without asking; do not wait for CI (watch it in the background, report only failures); never ask the owner to run `gh auth login`; report in plain, simple language.

## 7. Environment notes

- **JDK:** `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`. Run `.\mvnw.cmd` from PowerShell, or `./mvnw` from Git Bash with `JAVA_HOME` exported.
- **Docker Desktop** must be running for Testcontainers.
- **Ports:** auth 8082, notification 8083, catalog 8084, store 8085, cart 8086, order 8087, payment 8088, media/review 8089, payout 8090, promotion 8091, pos 8092, support 8093, analytics 8094, share 8095, admin 8096. Gateway 8080.
- **After changing a platform module**, install it (`-pl platform/... install -DskipTests`) or build with `-am` before running a single service (MIS-020).
- **Before merging new ITs**, run the module once with `-Dfailsafe.runOrder=reversealphabetical` (MIS-021).
- **A `NoClassDefFoundError` naming a class without its package** means a stale class in `target/`: run with `clean`.
- **Output filters:** don't pipe Maven through PowerShell `Select-Object -First N`; it stops the build. Write the log to a file and grep it.
- **Contracts:** after every export, run `bash scripts/ci/verify-contracts.sh main HEAD` (MIS-019). To export, set `OPENAPI_CONTRACT_EXPORT=true` and run the service's `OpenApiContractIT`. A contract change also needs the gateway table regenerated (`GATEWAY_ROUTES_EXPORT=true`).
