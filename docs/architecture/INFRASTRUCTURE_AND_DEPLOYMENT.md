# Infrastructure and Deployment

> **Status:** ACTIVE · **Owner:** Platform / SRE · **Last reviewed:** P0 planning
> **Source:** spec §11, §14, §23.6 · Normative on conflict: spec §19–§23
> **Runtime decision:** Docker Compose on one VM for v1 (D9); Kubernetes later without code change.

---

## 1. Environments

| Environment | Purpose | Data | Lifetime |
|---|---|---|---|
| `local` | developer machine, compose infrastructure | seeded fixtures (spec §22.3) | persistent |
| `ci` | ephemeral, Testcontainers | generated | per job |
| `dev` | shared integration, continuous deploy from `main` | synthetic | persistent |
| `staging` | production parity, release candidate, load tests | anonymised subset | persistent |
| `prod` | live | real | persistent |
| `preview` | per-PR namespace (optional) | fixtures | deleted on merge |

Staging runs the **same images**, the same migration path and the same configuration structure as production. If staging differs, it stops predicting production.

---

## 2. Local development topology

```text
cp deploy/compose/.env.example deploy/compose/.env          # once; gitignored local credentials (A-17)
docker compose -f deploy/compose/docker-compose.dev.yml up -d --wait
  postgres:17-alpine                  :5432   one cluster, one schema + role per service
  redis:7.4-alpine                    :6379   password-protected (requirepass)
  rabbitmq:4.1-management-alpine      :5672 / :15672
  axllent/mailpit:v1.34.1             :1025 / :8025
  opensearch:2.19.8 (--profile search):9200   only when the search port is being exercised
  pgsty/minio:RELEASE.2026-08-04     :9000 / :9001   community MinIO rebuild, digest-pinned (upstream images withdrawn; Q-33)
```

Every container has a health check (`--wait` blocks until all are healthy) and every port binds to `127.0.0.1`. Credentials come from `deploy/compose/.env` (copied from the committed `.env.example`, local-only values).

Observability scaffold (P0-T15): `docker compose -f deploy/compose/docker-compose.dev.yml --profile observability up -d` starts Prometheus (`:9090`), Grafana (`:3001`, admin/admin by default), Loki (`:3100`), Tempo (`:3200`, OTLP HTTP `:4318`), and Promtail. Dashboards/alerts are provisioned from `deploy/observability/`; every Prometheus alert rule carries a `runbook` annotation.

Services run **from the IDE**, not in containers, during development: hot reload and debugger attachment matter more than parity, which the integration tests provide. One command must bring up every dependency; a clean checkout passes `./mvnw -q verify` with only Docker running (spec §23.6). `verify` runs unit tests (Surefire, `*Test`) and Testcontainers integration tests (Failsafe, `*IT`, enabled in the root POM since P0-T6).

The Eureka discovery server runs standalone on port `8761`; it does not register itself or query a peer registry. Both control-plane apps use graceful shutdown and expose liveness/readiness probes. Eureka's health endpoint is `/actuator/health`, and the registry API is `/eureka/**`. Keep the registry reachable only from the private service network in shared environments.

The Config Server listens on port `8888` and uses the Spring Cloud Config Git backend. `CONFIG_REPO_URI` is required, `CONFIG_REPO_SEARCH_PATHS` defaults to `.`, and remote repositories are cloned during startup so an invalid or unavailable remote fails fast. A local `file:` URI points directly to the existing workspace Git repository. Local development sets `deploy/config-repo` as the search path; shared environments may use a separate read-only configuration repository. The accepted file layout and local command are documented in [`../../deploy/config-repo/README.md`](../../deploy/config-repo/README.md). Store only non-secret values in Git, and expose the Config Server only on the private service network. Its Git repository health indicator remains enabled; the Config Client health probe is disabled on this server because it does not load configuration from another Config Server.

Java 21 (Temurin) is mandatory; the committed Maven wrapper is the only build entry point.

---

## 3. Images

- One image per service, multi-stage, layered jar, **non-root**, pinned base image digest.
- Tagged with the git SHA (`catalog-service:1.4.2-a1b2c3d`) plus a semver alias for releases. **Never** deploy `latest`; prefer registry immutability.
- Built **once** in CI and promoted by digest through environments — never rebuilt per environment.
- SBOM (Syft) and signature (Cosign) at build time; the cluster rejects unsigned images.
- `-XX:MaxRAMPercentage=75`, ZGC, graceful shutdown; no fixed `-Xmx`.
- `.dockerignore` excludes `node_modules`, `dist`, `.git`, `target`; build context is the repository root because of the multi-module reactor.

---

## 4. Runtime shape (v1)

```text
                 ┌──────────────┐
  Internet ─────►│ Nginx / ALB  │  TLS, WAF, HSTS; website = Next.js on Node.js (ADR-0028)
                 └──────┬───────┘
                        │
                 ┌──────▼───────┐
                 │  gateway     │  routing, Redis rate limit, JWT pre-check
                 └──────┬───────┘
      ┌─────────────────┼──────────────────┐
 ┌────▼────┐      ┌─────▼─────┐      ┌─────▼─────┐
 │ auth    │      │ catalog   │      │  order    │   … one container per service
 └────┬────┘      └─────┬─────┘      └─────┬─────┘
      └─────────────────┼──────────────────┘
   ┌────────────────────▼─────────────────────────┐
   │ PostgreSQL (schema per service) · Redis      │
   │ RabbitMQ · MinIO/S3 + CDN · observability    │
   └──────────────────────────────────────────────┘
```

MinIO is local/dev only; production uses S3-compatible object storage behind a CDN.

### Gateway runtime settings (P0-T12)

`platform-services/gateway` listens on port `8080` and sends every path not rejected locally to `LEGACY_UPSTREAM_URI` (default `http://localhost:3001`). CORS origins are an explicit comma-separated `CORS_ALLOWED_ORIGINS` allowlist (default `http://localhost:4200,http://localhost:3000`); credentials are enabled only for those origins. Cookie-authenticated mutations also require an `Origin` or `Referer` that is the gateway's own origin or on that allowlist, so the public web app origin must be listed, including behind a TLS proxy. The edge removes client-supplied `X-User-Id`, `X-User-Role` and `X-Token-Version`; optional RS256 pre-checking is enabled with `GATEWAY_JWT_PRECHECK_ENABLED=true` and requires `JWT_JWK_SET_URI`, `JWT_ISSUER` and `JWT_AUDIENCE`. Invalid or absent tokens remain anonymous during the legacy-upstream period.

**Request body limits (P13-T4, Q-128).** `GATEWAY_MAX_BODY_SIZE` (default `6MB`) caps every non-multipart body and `GATEWAY_MAX_MULTIPART_BODY_SIZE` (default `25MB`) caps `multipart/*` bodies. A larger body is refused with `413 FILE_TOO_LARGE` before or while it streams; nothing past the limit reaches a service.

**Aggregated API docs (P13-T6, Q-131).** Non-production only. `GATEWAY_API_DOCS_ENABLED=true` makes the gateway serve every service's committed contract at `/v3/api-docs/<service>` and the list at `/v3/api-docs/swagger-config` (point a Swagger UI's `configUrl` at it). Off by default; never enable it in production.

**Deprecation headers (P13-T11, Q-130).** Off by default. `GATEWAY_DEPRECATION_ENABLED=true` adds `Deprecation` and `Sunset` to responses on legacy paths that have an `/api/v1` twin; it requires `GATEWAY_DEPRECATED_AT` and `GATEWAY_SUNSET` (ISO-8601, e.g. `2027-01-01T00:00:00Z`, sunset later), else startup fails. Turn it on when the frontend migration starts (spec §7.2).

**Retries and circuit breakers (P13-T5, Q-129).** A `GET` or `HEAD` the gateway gets no answer to is tried up to twice more; nothing else is retried. Each route has a circuit breaker that opens when at least half of the last 20 calls (after 10) got no answer, and stays open for 10 s: `GATEWAY_BREAKER_WINDOW`, `GATEWAY_BREAKER_MIN_CALLS`, `GATEWAY_BREAKER_FAILURE_RATE`, `GATEWAY_BREAKER_OPEN_FOR`. Breaker state is per gateway instance and is exported with the Resilience4j metrics.

When an upstream refuses or drops a call, the gateway answers `503 UPSTREAM_UNAVAILABLE` in the platform error envelope and logs the path and exception type at `WARN` (Q-61).

**Per-service cutover switches (P1-T22, P2-T16, P3-T18, P4-T12; since P13-T1 one per service, Q-127).** Every switch is **off by default**. `GATEWAY_<SERVICE>_ROUTE_ENABLED=true` sends every path in that service's contract, all methods, unchanged, to `<SERVICE>_SERVICE_URI`; with the switch off those paths stay on `LEGACY_UPSTREAM_URI`. The paths are listed in `platform-services/gateway/src/main/resources/gateway-routes.yml`, generated from `contracts/openapi/` (never edit it by hand).

| Switch | Upstream setting (default) |
|---|---|
| `GATEWAY_AUTH_ROUTE_ENABLED` | `AUTH_SERVICE_URI` (`http://localhost:8082`) |
| `GATEWAY_NOTIFICATION_ROUTE_ENABLED` | `NOTIFICATION_SERVICE_URI` (`8083`) |
| `GATEWAY_CATALOG_ROUTE_ENABLED` | `CATALOG_SERVICE_URI` (`8084`) |
| `GATEWAY_STORE_ROUTE_ENABLED` | `STORE_SERVICE_URI` (`8085`) |
| `GATEWAY_CART_ROUTE_ENABLED` | `CART_SERVICE_URI` (`8086`) |
| `GATEWAY_ORDER_ROUTE_ENABLED` | `ORDER_SERVICE_URI` (`8087`) |
| `GATEWAY_PAYMENT_ROUTE_ENABLED` | `PAYMENT_SERVICE_URI` (`8088`) |
| `GATEWAY_MEDIA_ROUTE_ENABLED` | `MEDIA_SERVICE_URI` (`8089`) |
| `GATEWAY_REVIEW_ROUTE_ENABLED` | `REVIEW_SERVICE_URI` (`8089`, the same default port as media: set one of them explicitly) |
| `GATEWAY_PAYOUT_ROUTE_ENABLED` | `PAYOUT_SERVICE_URI` (`8090`) |
| `GATEWAY_PROMOTION_ROUTE_ENABLED` | `PROMOTION_SERVICE_URI` (`8091`) |
| `GATEWAY_POS_ROUTE_ENABLED` | `POS_SERVICE_URI` (`8092`) |
| `GATEWAY_SUPPORT_ROUTE_ENABLED` | `SUPPORT_SERVICE_URI` (`8093`) |
| `GATEWAY_ANALYTICS_ROUTE_ENABLED` | `ANALYTICS_SERVICE_URI` (`8094`) |
| `GATEWAY_SHARE_ROUTE_ENABLED` | `SHARE_SERVICE_URI` (`8095`) |
| `GATEWAY_ADMIN_ROUTE_ENABLED` | `ADMIN_SERVICE_URI` (`8096`) |

Turn auth on in a shared environment only when the legacy application accepts auth-service tokens and its users have been migrated (ADR-0023, `PHASE-P1.md` §6), and before the services whose writes depend on its sessions. A switch now moves a service's writes with its reads: catalog and store writes no longer stay on legacy when their switch is on. `/.well-known/jwks.json` and `GET /api/sellers/my-stores/{id}/finance` (ISS-027) stay on legacy with every switch on.

**Next.js SSR client-IP forwarding (S065).** Off by default (`GATEWAY_SSR_FORWARDING_ENABLED=false`). When enabled (`true`), `SSR_TRUSTED_IPS` (comma-separated literal IPv4/IPv6 addresses) and `SSR_PROXY_SECRET` are required at startup (A-17). Requests from a trusted peer with a matching `SSR_PROXY_SECRET_HEADER` (default `X-Psara-Proxy-Secret`) may supply the visitor's literal IP in `SSR_CLIENT_IP_HEADER` (default `X-Psara-Client-IP`); both headers are stripped before forwarding upstream.

**Store and catalog settings (P3).** store-service listens on `8085` and calls catalog-service at `CATALOG_SERVICE_URI` (default `http://localhost:8084`). Both need `SERVICE_TOKEN_SECRET` (ADR-0025). When catalog-service does not answer within 2 seconds, `GET /api/sellers` and the collection pages answer `503 UPSTREAM_UNAVAILABLE`; the store directory and the store page keep working.

**Analytics settings (P12).** analytics-service listens on `8094` (schema `analytics`, `DB_ANALYTICS_*`) and calls order-service at `ORDER_SERVICE_URI` (default `http://localhost:8087`) and store-service at `STORE_SERVICE_URI` (default `http://localhost:8085`) with 2-second timeouts and `SERVICE_TOKEN_SECRET` (ADR-0025). `REPORT_URL_SECRET` signs report download links and is required at startup, at least 32 bytes (A-17). `ANALYTICS_REFRESH_INTERVAL` and `ANALYTICS_REPORT_INTERVAL` (default `5s`) pace the order-facts and report workers (Q-117, Q-121).

**Share settings (P12).** share-service listens on `8095`, has no database, and calls catalog-service at `CATALOG_SERVICE_URI` (default `http://localhost:8084`) and store-service at `STORE_SERVICE_URI` (default `http://localhost:8085`) with 2-second timeouts. `WEB_URL` (where a person lands) and `API_PUBLIC_URL` (the host of share links and product photos) are required absolute http(s) URLs; startup fails without them (Q-122).

**Admin settings (P12).** admin-service listens on `8096` and calls auth (`AUTH_SERVICE_URI`, default `http://localhost:8082`), catalog (`CATALOG_SERVICE_URI`, 8084), store (`STORE_SERVICE_URI`, 8085), payment (`PAYMENT_SERVICE_URI`, 8088), promotion (`PROMOTION_SERVICE_URI`, 8091) and payout (`PAYOUT_SERVICE_URI`, 8090) on their `/internal` routes with a service token (`SERVICE_TOKEN_SECRET`) and 2-second timeouts (payout 10 s); `JWT_ISSUER`, `JWT_AUDIENCE` and `JWT_JWK_SET_URI` are required (Q-123, Q-125). Since P12-T13 it also needs its database (`DB_ADMIN_URL`, `DB_ADMIN_USER`, `DB_ADMIN_PASSWORD`; schema `admin`, role `svc_admin`, already in the bootstrap) and RabbitMQ (`RABBITMQ_HOST`, `RABBITMQ_PORT`, `RABBITMQ_USER`, `RABBITMQ_PASSWORD`) for the `admin.audit` queue (Q-124). The gateway routes it behind `GATEWAY_ADMIN_ROUTE_ENABLED` (P13-T1).

The default distributed global limit is 300 requests per IP per 15 minutes, as specified in §8.6. Bucket4j stores shared token buckets in Redis; if Redis is unavailable, the gateway falls back to a stricter per-instance limit of 20 requests per IP per minute. `GATEWAY_GLOBAL_RATE_LIMIT`, `GATEWAY_GLOBAL_RATE_WINDOW`, `GATEWAY_FALLBACK_RATE_LIMIT` and `GATEWAY_FALLBACK_RATE_WINDOW` configure these values. The client IP comes from the socket peer and is sent upstream as the only `X-Forwarded-For` value; a value sent by the caller is dropped. Set `TRUST_PROXY=true` only when exactly one reverse proxy sits in front of the gateway **and** the gateway is not reachable around it: the last `X-Forwarded-For` entry is then the client IP (Q-59). Without it, everyone behind that proxy shares one budget. `/internal` and `/internal/**` return 404 before rate limiting or proxying. Auth-specific limits (login 5 / 15 min per IP+email, registration 10 / hour per IP, password reset/resend 5 / 15 min per IP+email) are enforced again inside auth-service since P1-T16 as defense in depth; keys and defaults are in `SECURITY_ARCHITECTURE.md` §5 and Q-57.

**Kubernetes migration (when justified, not before):** one `Deployment` per service, HPA on CPU + RPS, `PodDisruptionBudget minAvailable: 1`, default-deny `NetworkPolicy` with explicit allows, `ServiceMonitor` per service, Eureka replaced by DNS.

---

## 5. CI/CD pipeline

```text
PR opened
  ├─ format + static analysis (Spotless, Checkstyle, SpotBugs/ErrorProne)
  ├─ compile (Java 21, Enforcer)
  ├─ unit + slice tests (affected modules)
  ├─ integration tests (Testcontainers)
  ├─ contract verification (OpenAPI diff + Pact)
  ├─ dependency + container scan (fail on high)
  ├─ OpenAPI export committed / diff clean
  └─ image build (no push) + Trivy

Merge to main
  ├─ build + push images by SHA · sign · SBOM
  ├─ deploy to dev (rolling) → smoke tests
  └─ deploy to staging (canary 10% → 100%)

Release tag
  ├─ migrations job (before rollout, backward compatible)
  ├─ deploy one service at a time, canary 5% → 25% → 100% with automatic rollback
  ├─ post-deploy synthetic checkout (sandbox)
  └─ changelog + release notes
```

**Path-filtered CI:** a change under `services/catalog-service/**` builds and tests only that module and its dependants (spec §11.1).

**P0/P13 CI implementation:** `.github/workflows/ci.yml` runs on pull requests to `main`, pushes to `main`, and manual dispatch (`workflow_dispatch` runs the full reactor, contract suite, and reference image). `scripts/ci/select-maven-projects.sh` runs the full reactor for root/build/shared-platform/infra/contract changes, selects an application module with Maven `-am` for service-local changes, and skips Java work for documentation-only changes. The Java job uses JDK 21 and `./mvnw verify`; Maven enforces the platform rules, Checkstyle, SpotBugs, and JaCoCo thresholds. The `contracts` job runs `scripts/ci/verify-contracts.sh` (Redocly OpenAPI lint + diff, AsyncAPI CLI validation, golden JSON fixture validation, gateway route-table coverage) plus the non-Docker Maven contract unit suite (`EventContractTest`, `ContractSuiteTest`, `GatewayRouteTableTest`, `LegacyUrlParityReportTest`; Pact awaits Q-01/Q-134). Pull requests also run GitHub dependency review (fail on high or critical), and Gitleaks. The repository dependency graph must be enabled for dependency review to run. The reference-service path builds a local non-root image and fails Trivy scans on high or critical findings. The workflow only builds images; publishing, signing, and deployment need separately configured environments and credentials. PR #3's first Trivy run found unresolved findings and is tracked as ISS-012 / Q-37; the fail-closed scan remains in place.

The reference image upgrades Ubuntu packages during its build. The root POM sets compatible patch versions above the Boot 3.5.16 BOM defaults for Jackson 2.21.8, pgJDBC 42.7.15, RabbitMQ's Java client 5.36.0, Tomcat 10.1.61, and Netty 4.1.139.Final (the BOM manages 4.1.135.Final). Those overrides followed the T14 Trivy reports: the first pass cut the scan from 34 findings to 4, of which two are Netty advisories already fixed in the 4.1.136 and 4.1.137 patches that the Netty override now selects. The remaining two are Spring Framework advisories (`CVE-2026-47884`, `CVE-2026-47890`) whose only upstream fix is Spring Framework 7.0.9, so they cannot be resolved on the mandated Boot 3.5.x line (Q-37). Spring Framework stays on that line.

**Waiver handling:** the image job keeps the gate fail-closed at `HIGH`/`CRITICAL`, then applies exactly two waivers from `deploy/ci/trivy-waivers.txt`, each with an expiry and each authorised by [ADR-0021](../decisions/ADR-0021-scoped-vulnerability-waiver.md) and repaid by TD-011. An unrestricted scan runs first, so the waived findings are printed in every run's log. The file is deliberately not named `.trivyignore`, so Trivy cannot apply it implicitly; a guard step fails the job if the file contains anything the ADR did not approve, lacks a valid expiry, or has expired.

---

## 6. Database operations

- **Migrations** run as a separate job **before** the new version rolls out and must be compatible with the previous version (expand → migrate → contract).
- Flyway per service, forward-only, never edited after application.
- **Backups:** nightly full + continuous WAL archiving; PITR to 5 minutes; restore drills quarterly, timed, into an isolated environment.
- **One cluster, one schema and role per service** (D2). No cross-schema grants; cross-service queries are forbidden. Separate clusters change only configuration.
- `deploy/compose/postgres/10-service-schemas.sql` provisions the catalogued service roles from distinct environment passwords, revokes shared database/schema creation access, sets each role's search path to its own schema, and enables the required `pg_trgm` extension. For an existing local volume, rerun the mounted SQL using the command in [`../ops/database.md`](../ops/database.md).
- **Connection budget:** local Postgres pins `max_connections=100`; the 19 product service roles each have `CONNECTION LIMIT 4` (76 total), and the P0-only reference harness adds at most four connections. The resulting cap of 80 is the application budget after reserving 20%; the arithmetic and recovery steps live in [`../ops/database.md`](../ops/database.md). Recalculate when the server limit or service count changes.
- **P0 reference harness:** the non-product `reference-service` is opt-in via `--profile reference`; it builds `platform-services/reference-service/Dockerfile`, binds only `127.0.0.1:8081`, and has a readiness health check. Its temporary `svc_reference_service` role has a four-connection cap and is excluded from the product service count. Run `docker compose -f deploy/compose/docker-compose.dev.yml --profile reference up -d --build --wait reference-service`; verify `POST http://127.0.0.1:8081/reference/ping` creates a row and publishes `platform.reference.pinged.v1`. Roll back the demo container with one command: tag the known-good image (`docker tag khmercraft/reference-service:local khmercraft/reference-service:previous`) then `REFERENCE_IMAGE_TAG=previous docker compose -f deploy/compose/docker-compose.dev.yml --profile reference up -d --no-deps --force-recreate reference-service` (S024: 18.5 s to previous image with readiness 200). The reference profile also sets `KHMERCRAFT_REFERENCE_FAIL_DRILL_ENABLED=true`, registering the synthetic `/reference/fail-drill` 500 endpoint used only for the G0 alert drill.
- Reporting/export queries run on a read replica so a large export cannot slow checkout.

---

## 7. Configuration and secrets

- Non-secret configuration: Config Server (Git) or ConfigMap, keyed by `spring.application.name` + profile.
- Config Server's local port is `8888`; `CONFIG_REPO_URI` selects its Git backend and is required. `CONFIG_REPO_SEARCH_PATHS` defaults to the repository root for external config repositories; local development uses `deploy/config-repo` in the workspace.
- Secrets: secret manager → environment variables or mounted files. Never in Git, images, or logs.
- A missing required value for a security-sensitive setting fails startup (A-17); no silent defaults.
- Rotation: JWT keys 90 d, DB credentials 90 d, gateway/provider keys 30 d, always with an overlap window.

---

## 8. Scaling model

| Component | Signal | Notes |
|---|---|---|
| Stateless services | CPU 60% + RPS | all state in Postgres/Redis |
| Gateway | connections + RPS | minimum 2 replicas for availability |
| Postgres | connections, IOPS, CPU | vertical first, then read replicas for analytics |
| Redis | memory, ops/s | managed preferred; cache, locks, rate limits |
| RabbitMQ | queue depth, consumer lag | add consumers before brokers |
| OpenSearch | heap, query latency | isolated from OLTP; rebuildable from Postgres |
| Media/CDN | bandwidth | object storage scales horizontally |

Known hotspots: checkout (spiky), search (CPU-bound), admin reports (heavy scans). Isolate reporting on a replica.

---

## 9. Deployment strategies and rollback

| Strategy | Use for | Rollback |
|---|---|---|
| Rolling update | stateless services, backward-compatible schema | roll back the image; schema stays |
| Blue/green | gateway, auth (session-sensitive) | switch traffic back |
| Canary | order, payment, checkout | automatic on error-rate or latency regression |
| Feature flag | new UI surfaces, admin tools | disable the flag, no deploy |
| Gateway weight | strangler-fig prefix cutover | weight back to 0 (instant) |

Automatic rollback threshold: error rate > 1% or any payment discrepancy for 5 minutes. Decision owner: on-call lead.

---

## 10. Release checklist

- [ ] Migration applied and verified in staging, then prod, **before** the app rolls out.
- [ ] Canary metrics compared to baseline for ≥ 30 minutes.
- [ ] Error budget healthy; no open sev-1/sev-2.
- [ ] Runbook updated for any new failure mode.
- [ ] Feature flags default off for anything not fully rolled out.
- [ ] Rollback exercised in staging within the last release cycle.
- [ ] Changelog and stakeholder note published.
- [ ] Backup verified within 24 h of the release.

---

## 11. Disaster recovery

| Scenario | RTO | RPO | Procedure |
|---|---|---|---|
| Service crash | < 1 min | 0 | orchestrator restart; readiness gate |
| Bad deploy | < 5 min | 0 | rollback image; schema untouched |
| Database corruption | < 1 h | ≤ 5 min | PITR restore, replay outbox since snapshot |
| Broker loss | < 30 min | 0 (outbox retains events) | restart; relay drains backlog |
| Object storage outage | degraded | 0 | existing CDN cache serves; uploads fail with `503` |
| Region loss | < 4 h | ≤ 15 min | restore in secondary region from backups (documented drill) |

Game days are run in staging each release cycle: kill a database, a broker and a payment provider, and verify the documented behaviour.

---

## 12. Cost controls

One PostgreSQL cluster with schema-per-service rather than 16 clusters until isolation is genuinely required. Log retention 30/90 days, trace retention 7 days, metrics 13 months reduced. Preview environments destroyed on merge. OpenSearch: single node dev, two nodes prod. JVM sized by container limit percentage, not fixed heap. Cost per service is tracked monthly.

---

*Infrastructure changes that alter a gate, an environment or a recovery property require an ADR and a phase-note update.*
