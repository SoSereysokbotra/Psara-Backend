# Architecture Decision Record — Index and Log

> **Status:** ACTIVE · **Owner:** Architecture · **Last reviewed:** P0 planning
> **Practice:** decisions are immutable once accepted. A reversal is a new ADR that supersedes the old one; the old one stays in the log marked `SUPERSEDED`.

---

## 1. How decisions are recorded here

Two forms are used, deliberately:

- **ADR-0001 … ADR-0016 — decision log entries.** These are the locked decisions `D1–D16` from spec §19.1. They were taken during the blueprint and are recorded in full below rather than as separate files, because they are already normative in the specification and splitting them into sixteen files would create a second source of truth. Each entry carries context, decision, consequences and status.
- **ADR-0017 onward — standalone files.** These are decisions made *during planning of the build* that the specification does not itself resolve (module structure, phase-plan reconciliation, error-envelope implementation). Each has its own file.

Adding a decision: copy [`ADR-TEMPLATE.md`](ADR-TEMPLATE.md), number it next in sequence, add a row here, and reference it from the document it affects.

---

## 2. Status summary

| ADR | Title | Status | Source |
|---|---|---|---|
| 0001 | Message broker: RabbitMQ 4.x | Accepted (locked) | spec §19.1 D1 |
| 0002 | Database: PostgreSQL 17, schema per service | Accepted (locked) | D2 |
| 0003 | Public API shape: legacy paths preserved + `/api/v1` aliases | Accepted (locked) | D3 |
| 0004 | Identity: RS256 access JWT + opaque rotating refresh | Accepted (locked) | D4 |
| 0005 | IDs: UUIDv7 with `legacy_id` retention | Accepted (locked) | D5 |
| 0006 | Money: USD only, `numeric(14,2)`, HALF_UP | Accepted (locked) | D6 |
| 0007 | Time: store UTC, render `Asia/Phnom_Penh` | Accepted (locked) | D7 |
| 0008 | Frontend: reuse the existing Angular app | Superseded by 0028 | D8 (amended) |
| 0009 | Runtime: Docker Compose on one VM for v1 | Accepted (locked) | D9 |
| 0010 | Search: PostgreSQL FTS/trigram first, OpenSearch later | Accepted (locked) | D10 |
| 0011 | Media: S3-compatible object storage + CDN | Accepted (locked) | D11 |
| 0012 | Pagination: 1-based `page` + `limit` | Accepted (locked) | D12 |
| 0013 | Error body: legacy envelope on legacy paths | Accepted (locked) | D13 |
| 0014 | Rate limiting: Redis + Bucket4j at the gateway | Accepted (locked) | D14 |
| 0015 | POS connectivity: online-only in v1 | Accepted (locked) | D15 |
| 0016 | PayWay currency: USD | Accepted (locked) | D16 |
| 0017 | Service module structure (resolves §11.3 vs §23.3) | Accepted | this document set |
| 0018 | Phase plan reconciliation (§10 milestones vs §22.1 P0–P13) | Accepted | this document set |
| 0019 | Dual error-envelope implementation | Accepted | this document set |
| 0020 | Branch and commit discipline | Partly superseded by 0022 (rules 2, 5) | this document set |
| 0021 | Scoped, expiring waiver for unfixable container findings (Q-37a) | Accepted | this document set |
| 0022 | Direct merge to `main` without a pull request | Accepted | this document set |

---

## 3. Decision log: ADR-0001 … ADR-0016

### ADR-0001 — Message broker: RabbitMQ 4.x

**Context.** Side effects (email, notifications, search indexing, analytics, payout accrual) must leave the request path. The event catalog is broker-neutral; the team is small; operational simplicity matters more than replay.
**Decision.** RabbitMQ 4.x with topic exchange `kc.events` and dead-letter exchange `kc.dlx`, behind a `platform-messaging` adapter using Spring AMQP.
**Consequences.** Task-style queues, retries and DLQs are straightforward. Event replay is limited to the outbox retention window. Swapping to Kafka later touches only the adapter, because producers publish an envelope, not a broker-specific message. Developers must not use RabbitMQ-specific features in domain code.

### ADR-0002 — Database: PostgreSQL 17, one cluster, one schema and role per service

**Context.** The legacy system is one MongoDB database with no cross-document transactions. The target needs strong local transactions, conditional updates for stock, and partial unique indexes for the payout guard.
**Decision.** PostgreSQL 17; one cluster for cost; **one schema and one role per service**; Flyway per service; no cross-schema grants.
**Consequences.** ACID per service with no distributed transactions. Cross-service consistency is saga + outbox. Isolation is weaker than separate clusters — enforced by grants and review, not by physics. A move to per-service clusters changes only configuration.

### ADR-0003 — Public API shape: legacy paths preserved, `/api/v1` added

**Context.** An Angular SPA consumes the current API. A coordinated frontend release during a 30-week migration is not acceptable.
**Decision.** Every §20 endpoint exists at its legacy path **and** at a `/api/v1` alias. Legacy shapes and status codes are frozen; `/api/v1` carries the clean contract.
**Consequences.** Two contracts to maintain temporarily; the gateway holds the rewrite table; retirement requires zero-traffic telemetry and an ADR (see [`../architecture/API_CONTRACT_STRATEGY.md`](../architecture/API_CONTRACT_STRATEGY.md) §9).

### ADR-0004 — Identity: RS256 access JWT + opaque rotating refresh

**Context.** Multiple services must verify tokens without a per-request network hop; the legacy stack must accept tokens minted by the new stack during transition.
**Decision.** RS256 access token (15 min) with claims `sub, role, ver, iss, aud, iat, exp, jti`; opaque refresh token (7 days) stored as a SHA-256 hash, rotating, with reuse detection that revokes the family. httpOnly cookies `khmercraft_access` / `khmercraft_refresh`, plus `Bearer` and body token for non-browser clients.
**Consequences.** Public-key distribution enables a token bridge with the legacy app (P1) without introspection. Key rotation needs an overlap window. `token_version` gives immediate revocation semantics for suspension and password change.

### ADR-0005 — IDs: UUIDv7, `legacy_id` retained during migration

**Context.** Mongo ObjectIds are 24-hex and are referenced by bookmarked URLs and support links.
**Decision.** New entities use UUIDv7 (time-ordered) in the application; migrated tables carry `legacy_id VARCHAR(24) UNIQUE` until cutover, then the column is dropped.
**Consequences.** Good index locality and safe exposure. ETL is traceable and re-runnable. Public URLs use slugs; internal APIs use ids. Sequential DB ids are never exposed.

### ADR-0006 — Money: USD only, `numeric(14,2)`, HALF_UP at defined boundaries

**Context.** The legacy code uses JavaScript numbers with `Math.round(v*100)/100` at each boundary; that only looks correct because of the re-rounding.
**Decision.** `BigDecimal` in Java, `NUMERIC(14,2)` in PostgreSQL, `setScale(2, RoundingMode.HALF_UP)` at every boundary BR-01 defines; optional `*_minor BIGINT` on payment/payout records. USD only (PayWay merchant constraint).
**Consequences.** Exact arithmetic and provider compatibility. `double`/`float` for money is a build/review failure. Multi-currency would touch every money column and the payment adapter — a deliberate non-goal (D6).

### ADR-0007 — Time: store UTC, render `Asia/Phnom_Penh`

**Decision.** `TIMESTAMPTZ` and `Instant` internally; ISO-8601 UTC in JSON; UI renders in `Asia/Phnom_Penh`.
**Consequences.** No ambiguous timestamps; settlement day boundaries and payout weekday calculations are defined in the platform timezone and tested explicitly (BR-27).

### ADR-0008 — Frontend: reuse the existing Angular app

> Superseded by [ADR-0028](ADR-0028-new-nextjs-frontend.md): the website is new, in Next.js. The text below is history.

**Decision.** Only `API_BASE` and image field handling change; new screens for the 14 new endpoints are scoped separately.
**Consequences.** Backend contract stability is a hard requirement (ADR-0003). A frontend rewrite is a separate project and must not be bundled into a phase.

### ADR-0009 — Runtime: Docker Compose on one VM for v1

**Decision.** Compose for v1; Kubernetes only when multi-node availability is genuinely required.
**Consequences.** Lowest operational cost for the expected scale; the operational burden of 19 services on one VM is real and must be managed with strict resource limits and observability. Migration to K8s is configuration, not code.

### ADR-0010 — Search: PostgreSQL FTS/trigram first, OpenSearch optional

**Decision.** Postgres `tsvector`/trigram behind a `ProductSearch` port; OpenSearch added at ~50k+ products without changing the API.
**Consequences.** One less moving part at launch; Khmer tokenisation quality is a known limitation, mitigated by trigram matching and a golden query set. The port keeps the swap isolated.

### ADR-0011 — Media: S3-compatible storage + CDN

**Decision.** Presigned uploads, server-side validation, variants `thumb`/`card`/`full`, CDN URLs; MinIO locally; base64 is removed from every response.
**Consequences.** Product pages drop from ~3.9 MB to well under the 250 KB budget. Migration must decode legacy base64 and upload it. Media becomes an availability dependency for uploads only — existing CDN URLs keep working during an outage.

### ADR-0012 — Pagination: 1-based `page` + `limit`

**Decision.** `?page=1&limit=12`, response `{total, page, limit, totalPages}` on legacy paths.
**Consequences.** Matches the Angular paginator; no client change. `/api/v1` may later add keyset pagination under a new parameter without breaking this contract.

### ADR-0013 — Error body: legacy envelope on legacy paths

**Decision.** `{ "error": { "code", "message", "details" } }` on legacy paths; RFC 9457 `ProblemDetail` on `/api/v1`, carrying the same `code`. One handler selects by path.
**Consequences.** No client change; the stable `code` becomes the observability key. Implementation detail in ADR-0019.

### ADR-0014 — Rate limiting: Redis + Bucket4j at the gateway

**Decision.** Shared limits per IP, IP+email (credential endpoints) and user id (checkout); `429` with `Retry-After` and `RATE_LIMITED`.
**Consequences.** Correct limits across replicas. Redis becomes a dependency for the edge: on outage the gateway degrades to a conservative per-instance limit, never to unlimited.

### ADR-0015 — POS connectivity: online-only in v1

**Decision.** POS requires connectivity; commands are idempotent and timestamped so an offline mode can be added later.
**Consequences.** No local queue and no conflict resolution in v1. Offline POS is explicitly out of scope and requires its own design.

### ADR-0016 — PayWay currency: USD

**Decision.** All PayWay transactions are USD; KHR is rejected by this merchant account; `currency=KHR` requests fail fast.
**Consequences.** POS cash may be recorded in KHR where the store operates that way, but marketplace settlement and PayWay remain USD. Never mix currencies in one total.

---

## 4. Decisions taken during build planning

| ADR | File |
|---|---|
| 0017 — Service module structure | [`ADR-0017-service-module-structure.md`](ADR-0017-service-module-structure.md) |
| 0018 — Phase plan reconciliation | [`ADR-0018-phase-plan-reconciliation.md`](ADR-0018-phase-plan-reconciliation.md) |
| 0019 — Dual error-envelope implementation | [`ADR-0019-dual-error-envelope.md`](ADR-0019-dual-error-envelope.md) |
| 0020 — Branch and commit discipline | [`ADR-0020-branch-and-commit-discipline.md`](ADR-0020-branch-and-commit-discipline.md) |
| 0021 — Scoped, expiring waiver for unfixable container findings | [`ADR-0021-scoped-vulnerability-waiver.md`](ADR-0021-scoped-vulnerability-waiver.md) |
| 0022 — Direct merge to `main` without a pull request | [`ADR-0022-direct-merge-to-main.md`](ADR-0022-direct-merge-to-main.md) |
| 0023 — The legacy checks of G1 move to the identity cutover | [`ADR-0023-legacy-checks-at-identity-cutover.md`](ADR-0023-legacy-checks-at-identity-cutover.md) |
| 0024 — P2 closes on demo data; the production-data run moves to the cutover | [`ADR-0024-catalog-production-data-at-cutover.md`](ADR-0024-catalog-production-data-at-cutover.md) |
| 0025 — Internal calls carry a short-lived signed service token | [`ADR-0025-service-tokens-for-internal-routes.md`](ADR-0025-service-tokens-for-internal-routes.md) |
| 0026 — Five catalog classes move to `platform-common` | [`ADR-0026-shared-legacy-classes-in-platform-common.md`](ADR-0026-shared-legacy-classes-in-platform-common.md) |
| 0027 — The marketplace is called Psara; the code keeps `khmercraft` | [`ADR-0027-public-name-psara.md`](ADR-0027-public-name-psara.md) |
| 0028 — A new Next.js website replaces the Angular app | [`ADR-0028-new-nextjs-frontend.md`](ADR-0028-new-nextjs-frontend.md) |

---

## 5. Decisions deliberately left open

These are recorded as questions, not ADRs, because they do not change the architecture until answered: contract-testing tool (Pact vs OpenAPI diff only), frontend scope for the 14 new endpoints, POS offline behaviour, notification push mechanism beyond SSE, report export format details. See [`open-questions.md`](open-questions.md). Each has a default applied so no phase blocks.

---

*Do not reopen a locked decision (ADR-0001…0016) without amending spec §19.1 and the affected DDL/contract in the same change.*
