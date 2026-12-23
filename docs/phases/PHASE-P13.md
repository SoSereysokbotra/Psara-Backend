# Phase P13 — Gateway Rewrites, Contract Suite and Cutover Rehearsal

> **Status:** IN_PROGRESS (S083, under exception ISS-023; P12 gate open) · **Milestone:** M5 · **Gate:** G6 · **Depends on:** P12 (and all previous) · **Effort:** ~7 person-weeks
> **Spec:** §7.1, §10.9, §10.12, §20.15, §22.1 (P13), §22.4, §23.7
> **Services:** `api-gateway` (final routing), all services (contract verification)

---

## 1. Objective

Make the switch boring. Every prefix has an explicit route, every route has a test, every endpoint has a contract, and a full cutover has been rehearsed and rolled back at least once in staging. After this phase the legacy application can be retired without discovery work.

---

## 2. Scope

### 2.1 Route finalisation
Implement the complete rewrite table of spec §20.15 with **longest-prefix-first** matching, and cover every ambiguous family with a test:

| Family | Split across |
|---|---|
| `/api/sellers/**` | store (stores, my-stores, profile, apply), order (`orders`, `customers`), review (`reviews`), pos (`pos/**`), promotion (`promotions`), support (`support-cases`), payout (`finance`), analytics (`analytics`), notification (`notifications`) |
| `/api/admin/**` | admin (reads, settings, overview) delegating to auth/catalog/store/order/payout/analytics for commands |
| `/auth/**` and `/api/auth/**` | auth (both prefixes, same handlers) |
| `/api/v1/**` | aliases for every legacy path |
| `/internal/**` | rejected at the edge; reachable only service-to-service |

### 2.2 Contract and compatibility suite
- OpenAPI export for all 19 services, committed, diff-clean.
- Legacy-shape golden fixtures for every §19.6 response.
- Consumer-driven contract tests (Pact or equivalent) for the pairs in Q-01's decision.
- AsyncAPI schema validation for every event (producer + consumer).
- A **legacy URL parity report**: every path in §20 answered by the new stack with the documented method/status/shape.

### 2.3 Cutover rehearsal
Shadow → canary 5% → 25% → 50% → 100% → rollback, executed end-to-end in staging per prefix family, with evidence.

### 2.4 Decommission readiness
Legacy freeze procedure, final delta sync, Mongo archive, key rotation, removal of the token bridge, deletion of dead code — written, and executed once in staging.

---

## 3. Tasks

| ID | Task |
|---|---|
| P13-T1 | Finalise gateway route table; one test per route asserting the target service |
| P13-T2 | Sub-path rewrite tests for every ambiguous family in §2.1 |
| P13-T3 | Reject `/internal/**` externally; verify trusted-header injection only from the gateway |
| P13-T4 | CORS allowlist per environment; request-size limits (JSON 6 MB compatibility, multipart 25 MB) |
| P13-T5 | Retry policy: idempotent GETs only; circuit breakers per route with fallbacks |
| P13-T6 | OpenAPI aggregation + non-production gating of docs |
| P13-T7 | Full contract suite in CI: OpenAPI diff, golden fixtures, Pact verification, AsyncAPI |
| P13-T8 | Legacy URL parity report generated and attached to the phase |
| P13-T9 | Shadow-read harness for every remaining read family; mismatch report |
| P13-T10 | Canary + rollback rehearsal per prefix; timings recorded |
| P13-T11 | Deprecation headers on legacy routes (`Deprecation`, `Sunset`) per C-11 |
| P13-T12 | Decommission runbook written and executed in staging |
| P13-T13 | Token bridge removal plan (execute only after legacy traffic is zero) |
| P13-T14 | Performance validation: k6 smoke + load against the full stack; p95 and payload budgets asserted |
| P13-T15 | Final documentation pass: every doc reflects the shipped system |

---

### 3.1 Progress

- [x] **P13-T1** (S083): `gateway-routes.yml` is generated from `contracts/openapi/*.yaml` (306 paths, 16 services; `/.well-known/jwks.json` left on legacy), one off-by-default switch per service (`GATEWAY_<SERVICE>_ROUTE_ENABLED`), exact paths passed through unchanged (Q-127). `GatewayRouteTableTest` (4) fails on a stale file or on two services claiming one path; `RouteMapIT` sends every contract path through the gateway with every switch on and checks the answering service.
- [x] **P13-T2** (S083, updated S090): `RouteMapIT.sharedFamiliesSplitByExactPath` (25 cases) covers `/api/sellers/my-stores/{id}/*` (store, order, pos, review, promotion, analytics, notification, support), `/api/products/{id}/reviews` (review) and `/api/admin/*` (admin, auth, catalog, order, payment, analytics, support). `finance` → payout now passes (`ISS-027` closed S090, `RouteMapIT` 343).
- [x] **P13-T3**, external half: `/internal/**` is `404` at the edge with every switch on (`RouteMapIT`, `InternalPathFilter`); trusted headers are stripped at the edge since P0. The service-to-service half is covered by each service's internal-route ITs.
- [x] **P13-T4** (S084): `RequestSizeFilter` refuses non-multipart bodies over 6 MB and multipart bodies over 25 MB with `413 FILE_TOO_LARGE`, by declared length or while streaming (Q-128); `RequestSizeIT` (5). The CORS allowlist is per environment through `CORS_ALLOWED_ORIGINS` since P0-T12.
- [x] **P13-T5** (S085): every route has a circuit breaker around a retry of `GET`/`HEAD` only; both act only when the gateway gets no answer, an open breaker answers `503 UPSTREAM_UNAVAILABLE` at once, no custom fallback bodies (Q-129); `ResilienceIT` (5).
- [x] **P13-T11** (S086): `LegacyDeprecationFilter` adds `Deprecation` (RFC 9745) and `Sunset` (RFC 8594) to the 152 legacy contract paths with an `/api/v1` twin, off until the owner sets the dates (Q-130); `LegacyDeprecationIT` (13), `DeprecationPropertiesTest` (3).
- [x] **P13-T6** (S087): the gateway serves the 16 committed contracts at `/v3/api-docs/<service>` and their list at `/v3/api-docs/swagger-config`, off by default and non-production only (Q-131); `ApiDocsIT` (3), `WebsiteRoutesDisabledIT` (off by default), `PackagedJarIT` (contracts in the jar).
- [x] **P13-T8** (S088): generated `docs/ops/legacy-url-parity.md` and `LegacyUrlParityReportTest` (2 tests; exports on `PARITY_REPORT_EXPORT=true`, asserts freshness otherwise, and checks the embedded snapshot 1:1 against `D:\khmer-craft-share\apps\api\src\` when present). Covers 164 legacy Express routes + 199 combined §20.1–§20.16 targets: 191 `MATCH`, 1 `MISSING` (`GET /api/sellers/my-stores/{storeId}/finance`, `ISS-027`), 2 `DEV-ONLY` (`simulate`, `Q-132`), 5 `SYSTEM` (`/`, `/health`, `/ready`, `/api-docs`, `/api-docs.json`, `Q-132`), 14 matched routes lacking `/api/v1` twins on `media-service`/`payment-service` (`ISS-028`), and 20 extra OpenAPI operations (`Q-109`, `Q-115`, `Q-120`, `Q-121`, `Q-127`, `Q-133`).
- [x] **P13-T7** (S089; `Q-01`/`Q-134` closed S092): expanded `scripts/ci/verify-contracts.sh` (validates all 38 `contracts/fixtures/**/*.json` golden fixtures and gateway route-table OpenAPI coverage alongside Redocly lint/diff + AsyncAPI CLI validation) and added `ContractSuiteTest` (4 tests in `platform-test`, checking UTF-8 JSON without BOM, §19.6 fixture invariants, all 20 services' `EventContract.typesNamedIn(...)` against `khmercraft-events.yaml`, and OpenAPI coverage), `contracts/fixtures/promotion/active-slides-response.json` (array-shaped `/api/promotions/active`, asserted in `PromotionFlowIT`), and the fast Maven unit contract step + `workflow_dispatch` full-run fix in `.github/workflows/ci.yml` / `scripts/ci/select-maven-projects.sh`. Owner closed `Q-01`/`Q-134`: keep OpenAPI diff + golden/internal fixtures + AsyncAPI checks, no Pact broker.
- [ ] **P13-T12**, written half (S092): [`docs/ops/decommission-runbook.md`](../ops/decommission-runbook.md) written (prerequisites, legacy freeze, final delta sync, `mongodump` archive + isolated restore verification, key/secret rotation, token-bridge handoff, dead-code removal, rollback, staging rehearsal checklist). Staging execution still pending.
- [x] **P13-T13** (S092): [`docs/ops/token-bridge-removal-plan.md`](../ops/token-bridge-removal-plan.md) written (hard 14-day zero-traffic gate, `/.well-known/jwks.json` cutover off `KEPT_ON_LEGACY` in `GatewayRouteTableTest`, legacy verifier retirement, RS256 rotation, verification & rollback). Execution waits for zero legacy traffic.
- [ ] P13-T9, P13-T10, P13-T12 (staging execution), P13-T14 and P13-T15 not started. T9, T10, T12 rehearsal and T14 need staging.

## 4. Dependencies and prerequisites

All prior gates green. Staging with production-parity configuration and anonymised data. Monitoring capable of showing canary error rate and latency per prefix.

---

## 5. Testing requirements

| Test | Asserts |
|---|---|
| Route map test | every §20 path resolves to the documented service; no path falls through to legacy unintentionally |
| Ambiguous-path tests | `my-stores/{id}/orders` → order; `/pos/**` → pos; `reviews` → review; `finance` → payout; `analytics` → analytics |
| `/internal/**` rejection | external request → `404`; service-to-service request succeeds with identity |
| Golden fixture suite | every §19.6 shape matches field for field, including `token`+`accessToken`, product `image:null`/`hasImage`, array-shaped `promotions/active` |
| Parity report | every legacy endpoint answered by the new stack with the documented status |
| Shadow-read diff | < 0.1% mismatch per read family, all diffs explained |
| Canary + rollback | error rate and latency thresholds trigger rollback automatically |
| k6 load | p95 within SLOs at 200 VU; payload < 250 KB; no cascading failure at stress |
| Contract-suite green | OpenAPI diff, Pact, AsyncAPI all pass in CI |

No new §22.2 IDs are introduced; P13 asserts **all** of them plus the routing/parity evidence.

---

## 6. Exit gate (G6)

- [ ] Route map tests + ambiguous-path tests green.
- [ ] `/internal/**` unreachable externally.
- [ ] Full contract suite green; OpenAPI diff clean; AsyncAPI validation green.
- [ ] Legacy URL parity report: zero unexplained differences.
- [ ] Shadow-diff per read family < 0.1%, diffs explained.
- [ ] Identity cutover checks passed before `GATEWAY_AUTH_ROUTE_ENABLED` was turned on (ADR-0023, TD-013): login replay for 100% of migrated users, tokens accepted by the legacy app, login p95 not worse than legacy.
- [ ] Catalog migration and shadow comparison passed on production data before catalog-service received real traffic (ADR-0024, ISS-018; `docs/ops/catalog-migration.md`).
- [ ] The same for the stores before store-service received real traffic (`docs/ops/store-migration.md`).
- [ ] Canary and rollback rehearsed with recorded timings; automatic rollback proven.
- [ ] Performance smoke + load within SLOs; payload budget asserted.
- [ ] Decommission runbook executed in staging (archive + restore verified).
- [ ] Legacy traffic zero for 14 consecutive days (or the remaining prefixes and their plan recorded).
- [ ] Every document in this set reflects the shipped system.
- [ ] Final completion report appended; `PROGRESS.md` shows the project state truthfully.

---

## 7. Risks and watch items

| Risk | Watch for | Response |
|---|---|---|
| Ambiguous routing discovered at cutover | a sub-path served by the wrong service | route test per family, written before cutover |
| Client breakage only visible in production | Angular interceptor failing on a shape change | golden fixtures + shadow diff |
| Rollback untested | panic during an incident | rehearsal is a gate item |
| Parity report ignored | unexplained differences shipped | zero-unexplained rule |
| Decommission before quiet period | data loss window | 14-day traffic rule |
| Performance regression under real routing | gateway overhead | k6 against the full stack, not service-by-service |

---

## 8. Documentation to update

`API_CONTRACT_STRATEGY.md` (final route table, deprecation ledger), `SYSTEM_ARCHITECTURE.md` (shipped topology), `INFRASTRUCTURE_AND_DEPLOYMENT.md` (production runbook), `OBSERVABILITY_AND_SLO.md` (final dashboards/alerts), `agent/PROGRESS.md`, `agent/LESSONS_LEARNED.md`.

---

## 9. Completion report

Append the `AGENTS.md` §9 template for the gateway work, plus:
- the legacy URL parity summary (paths covered / differences),
- shadow-diff numbers per family,
- canary and rollback timings,
- k6 results against SLOs,
- the decommission rehearsal outcome,
- an explicit statement of anything still on legacy, with the reason and the owning question id.
