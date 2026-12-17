# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S065 · 2026-12-17 · Agent: Antigravity · Branch: `feat/gateway-nextjs-routes` (uncommitted)

## 1. Phase state

- **Current phase:** P4 — Cart, `DONE` (P0–P4 complete; Part A gateway work for the Next.js website implemented on `feat/gateway-nextjs-routes`).
- **Last completed work:** Part A (`P2-T16`, `P3-T18`, `P4-T12`, `ISS-019` closed): gateway route switches for catalog, store, and cart, default CORS origin for Next.js (`http://localhost:3000`), and fail-closed SSR client-IP forwarding.
- **Next exact action:** wait for the owner to (1) approve committing/merging/pushing `feat/gateway-nextjs-routes` to `main`, and (2) explicitly approve starting **Part B — Phase P5 (`order-service`)**.
- G3 remains open and is joint with P5 and P6.

## 2. Verification status

- Baseline (before edits): `.\mvnw.cmd -B clean verify` with Java 21 — exit 0, **BUILD SUCCESS**, 20:39 min across all 15 modules; Checkstyle and SpotBugs passed.
- Focused gateway suite (after gateway edits): `.\mvnw.cmd -pl platform-services/gateway -am verify` — exit 0, **BUILD SUCCESS**, 02:11 min; `platform-common` 46 unit tests, `gateway` 7 unit + 98 integration tests (105 gateway tests total), 0 failures/errors/skips; JaCoCo, Checkstyle, and SpotBugs passed.
- Full reactor verify + `git diff --check` (final check): `.\mvnw.cmd -B clean verify` — exit 0, **BUILD SUCCESS**, 20:46 min across all 15 modules (JaCoCo, Checkstyle, SpotBugs green); `git diff --check` — exit 0, no whitespace errors.

## 3. Files touched

- `platform-services/gateway/src/main/java/dev/khmercraft/gateway/config/{CatalogRouteProperties,StoreRouteProperties,CartRouteProperties,SsrProxyProperties}.java` — off-by-default route switches and fail-closed SSR proxy config.
- `platform-services/gateway/src/main/java/dev/khmercraft/gateway/config/{GatewayConfiguration,GatewayProperties}.java` — catalog/store `GET` routes, cart routes, and default `http://localhost:3000` CORS origin.
- `platform-services/gateway/src/main/java/dev/khmercraft/gateway/filter/{ClientAddressResolver,ClientAddressHeadersFilter}.java` — trusted SSR client-IP resolution and secret/header stripping.
- `platform-services/gateway/src/main/resources/application.yml` — new route, CORS, and SSR proxy defaults.
- `platform-services/gateway/src/test/java/dev/khmercraft/gateway/{GatewayTestSupport,WebsiteRoutesEnabledIT,WebsiteRoutesDisabledIT,CorsAndSsrProxyIT}.java` & `config/SsrProxyPropertiesTest.java` — route on/off, CORS, SSR rate-limit, forged-header, and fail-closed config tests.
- `docs/phases/{PHASE-P2,PHASE-P3,PHASE-P4}.md`, `docs/agent/{ISSUES,TECH_DEBT,PROGRESS,SESSION_LOG,HANDOFF}.md`, `docs/architecture/{SECURITY_ARCHITECTURE,INFRASTRUCTURE_AND_DEPLOYMENT,API_CONTRACT_STRATEGY}.md`.

## 4. Local environment variables needed by the website (`Psara-Frontend`)

To route the Next.js website (`http://localhost:3000`) through the gateway (`http://localhost:8080`), start the gateway with:

```env
GATEWAY_AUTH_ROUTE_ENABLED=true
GATEWAY_CATALOG_ROUTE_ENABLED=true
GATEWAY_STORE_ROUTE_ENABLED=true
GATEWAY_CART_ROUTE_ENABLED=true
# CORS_ALLOWED_ORIGINS already defaults to http://localhost:4200,http://localhost:3000
```

Optional, only if running Next.js SSR client-IP forwarding (for per-visitor rate limiting behind SSR):

```env
GATEWAY_SSR_FORWARDING_ENABLED=true
SSR_TRUSTED_IPS=127.0.0.1
SSR_PROXY_SECRET=<shared-secret>
# Next.js server fetches send X-Psara-Proxy-Secret and X-Psara-Client-IP
```

## 5. Open decisions

- `TD-014`: owner accepted the 15-minute revoked-token window behind off-by-default switches for local/dev website integration; must be repaid before production routing of cart writes or store owner reads.
- Part B (Phase P5 `order-service`) awaits explicit owner approval.

## 6. Known broken / partial

- Nothing is broken. G3 remains open until P5/P6.

## 7. Do not touch

- `.kilo/` (untracked).
- `D:\khmer-craft-share`; read-only and do not run the legacy app.
- Applied migrations and the specification (except owner-approved amendments).
- Never stop or alter `edl-*` containers; do not open `deploy/compose/.env`.
- `D:\Psara\Psara-Frontend`.

## 8. Environment notes

- Windows; use `JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`. `mvn` is not on PATH; use `.\mvnw.cmd`.
- Docker 29.5.2 is running; Testcontainers cleans up disposable containers automatically.
