# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S083 · 2026-12-22 · Agent: Claude · Branch: `feat/p13-gateway-routes` (from `main` `54283ba`); committed, not pushed

## 1. Phase state

- **Current phase:** P13 (gateway), started under exception `ISS-023` at the owner's request; the P12 gate (and P5–P11 gates) are still open. BUG-041, BUG-042 and BUG-043 are merged (`40f4c27`, `54283ba`, `26280ea`).
- **Last completed work:** P13-T1/T2 and the external half of T3. The gateway routes every service's contract paths behind one off-by-default switch per service (Q-127). See S083.
- **Next exact action:**
  1. Owner approval to push `feat/p13-gateway-routes` and squash-merge it to `main` (`P13/gateway: route every service's contract paths behind per-service switches (P13-T1, P13-T2)`).
  2. Then the remaining local P13 tasks: T4 request-size limits (`GatewayConfiguration` / `application.yml`), T5 retries for idempotent GETs and a circuit breaker per route, T11 `Deprecation`/`Sunset` headers on legacy routes. T9, T10, T12 and T14 need staging.
  3. Owner decision on ISS-027 (the seller finance endpoint no service serves).

## 2. Verification status

- `./mvnw -B -pl platform-services/gateway clean verify -Dfailsafe.runOrder=reversealphabetical`: BUILD SUCCESS, 11 unit + 439 IT (`RouteMapIT` 341, `GatewayRouteTableTest` 4), coverage met, Checkstyle 0, SpotBugs 0.
- No contract change. Full reactor not run locally (CI runs it).
- Main CI on `54283ba` (which also covers `40f4c27`) was still running at the end of the session; `26280ea`'s run was cancelled because the next push replaced it.

## 3. Files touched

- **gateway main:** `config/RouteTable` (new, reads the table), `config/ServiceRouteProperties` (new, one switch per service), `config/GatewayConfiguration` (routes from the table), `resources/gateway-routes.yml` (new, generated), `resources/application.yml` (16 switches); removed `Auth/Catalog/Store/CartRouteProperties`.
- **gateway tests:** `config/GatewayRouteTableTest` (new), `RouteMapIT` (new), `GatewayTestSupport` (an upstream per service), `AuthRouteIT`, `WebsiteRoutesEnabledIT` (property names; catalog and store writes follow their switch).
- **Docs:** `open-questions.md` (Q-127), `ISSUES.md` (ISS-023, ISS-027), `API_CONTRACT_STRATEGY.md`, `INFRASTRUCTURE_AND_DEPLOYMENT.md`, `PHASE-P13.md`, `PROGRESS.md`, `TRACEABILITY.md`, `TECH_DEBT.md`, `SESSION_LOG.md`, this file.

## 4. Open decisions (defaults applied)

- **Q-127 (route table):**
  - The gateway routes exact contract paths, unchanged, instead of the prefix rewrites of §20.15.
  - A switch moves all of a service's paths and methods, so writes move with reads.
  - Paths no contract declares stay on legacy, and so does `/.well-known/jwks.json` (it moves with the identity cutover, ADR-0023).
  - When a contract changes, rerun the gateway tests with `GATEWAY_ROUTES_EXPORT=true` to regenerate `gateway-routes.yml`.
- **ISS-027:** `GET /api/sellers/my-stores/{id}/finance` has no service, so it stays on legacy. The owner decides whether payout-service builds it.
- Q-115 and Q-117…Q-126 are still open.

## 5. Known broken / partial

- The finance endpoint is missing (ISS-027).
- The media and review services both default to port 8089, so one URI must be set explicitly when both switches are on.
- P13-T4…T15 are not started.
- Not built: P12-T14 backfill. The G5 Mailpit evidence has not been taken. The support ETL has not been run on the production copy.
- Still open from earlier phases: Q-83 and the P11 POS ETL.
- No open defects in `BUGS.md`.

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations, the spec, `D:\khmer-craft-share` (read-only; do not run it).
- Do not hand-edit `gateway-routes.yml`; regenerate it.

## 7. Environment notes

- **JDK:** `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`. Run `.\mvnw.cmd` from PowerShell, or `./mvnw` from Git Bash with `JAVA_HOME` exported.
- **Docker Desktop** must be running for Testcontainers.
- **Ports:** auth 8082, notification 8083, catalog 8084, store 8085, cart 8086, order 8087, payment 8088, media/review 8089, payout 8090, promotion 8091, pos 8092, support 8093, analytics 8094, share 8095, admin 8096. Gateway 8080.
- **After changing a platform module**, install it (`-pl platform/... install -DskipTests`) or build with `-am` before running a single service (MIS-020).
- **Before merging new ITs**, run the module once with `-Dfailsafe.runOrder=reversealphabetical` (MIS-021).
- **A `NoClassDefFoundError` naming a class without its package** means a stale class in `target/`: run with `clean`.
- **Output filters:** don't pipe Maven through PowerShell `Select-Object -First N`; it stops the build. Write the log to a file and grep it.
- **Contracts:** after every export, run `bash scripts/ci/verify-contracts.sh main HEAD` (MIS-019). To export, set `OPENAPI_CONTRACT_EXPORT=true` and run the service's `OpenApiContractIT`. A contract change also needs the gateway table regenerated (`GATEWAY_ROUTES_EXPORT=true`).
