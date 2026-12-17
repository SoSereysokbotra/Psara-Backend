# System Architecture

> **Status:** ACTIVE · **Owner:** Architecture · **Last reviewed:** P0 planning
> **Derived from:** spec §3, §7, §10, §11, §14 · **Normative on conflict:** spec §19–§23
> **Audience:** architects, agents implementing cross-cutting concerns, security and SRE reviewers

---

## 1. Purpose

Psara is a multi-vendor marketplace for Cambodian stores with three user surfaces — marketplace, seller portal, admin — served today by one Express process and one MongoDB database. This document describes the target runtime shape: **19 deployables = 16 domain services + 3 platform services** (`api-gateway`, `discovery-server`, `config-server`), each owning its data, communicating synchronously only where a user is waiting and asynchronously everywhere else. The count is authoritative in [`SERVICE_CATALOG.md`](SERVICE_CATALOG.md) §2 and matches spec §3.3.

The migration is a **strangler fig**. The legacy Express API stays reachable until each capability is proven behind the gateway; the Angular client never learns which backend served a request.

---

## 2. Architectural principles (operational restatement)

| # | Principle | What it forbids in practice |
|---|---|---|
| 1 | Bounded context per service | A service exposing entities, tables or repositories; "convenience" cross-service queries |
| 2 | Database per service | Cross-schema joins, shared entities, one shared DB user |
| 3 | API first | Any capability that exists only as an internal method with no documented contract |
| 4 | Asynchronous by default for side effects | Sending email, indexing search or accruing payouts inside the request transaction |
| 5 | Synchronous only for user-blocking reads/writes | Chatty synchronous fan-out to build a page; blocking checkout on analytics |
| 6 | Idempotency everywhere | Retryable mutation without `Idempotency-Key`; consumer without `processed_events` |
| 7 | Fail closed on security, fail open on enrichment | Missing signing key starting anyway; a broken ratings widget failing a product page |
| 8 | Observable by construction | A service with no probes, no metrics, no alert, no runbook |
| 9 | Strangler-fig migration | Any big-bang cutover; dual writes without a single-writer rule |

---

## 3. Context and runtime view

```mermaid
flowchart TB
    subgraph Clients
        WEB[Angular marketplace]
        SELLER[Angular seller portal]
        ADMIN[Angular admin]
    end

    WEB --> EDGE
    SELLER --> EDGE
    ADMIN --> EDGE

    EDGE[Nginx / ALB<br/>TLS · WAF · static Angular build]
    EDGE --> GW[api-gateway :8080<br/>routing · CORS · rate limit · JWT pre-check · correlation id]

    subgraph Platform
        DISC[discovery-server]
        CFG[config-server]
        REDIS[(Redis 7)]
        MQ[(RabbitMQ 4<br/>kc.events / kc.dlx)]
        OBS[Prometheus · Grafana · Loki · Tempo]
        OBJ[(MinIO / S3 + CDN)]
    end

    subgraph Core
        AUTH[auth-service]
        STORE[store-service]
        CAT[catalog-service]
        CART[cart-service]
        ORDER[order-service]
        PAY[payment-service]
        NOTIF[notification-service]
    end

    subgraph Growth and back office
        REVIEW[review-service]
        PROMO[promotion-service]
        POS[pos-service]
        PAYOUT[payout-service]
        SUPPORT[support-service]
        MEDIA[media-service]
        ANALYTICS[analytics-service]
        ADMIN_SVC[admin-service]
        SHARE[share-service]
    end

    GW --> AUTH & STORE & CAT & CART & ORDER & PAY & REVIEW & PROMO & POS & PAYOUT & SUPPORT & MEDIA & NOTIF & ANALYTICS & ADMIN_SVC & SHARE

    AUTH --- AUTHDB[(auth schema)]
    STORE --- STOREDB[(store schema)]
    CAT --- CATDB[(catalog schema)]
    CART --- CARTDB[(cart schema)]
    ORDER --- ORDERDB[(order schema)]
    PAY --- PAYDB[(payment schema)]
    REVIEW --- REVIEWDB[(review schema)]
    PROMO --- PROMODB[(promotion schema)]
    POS --- POSDB[(pos schema)]
    PAYOUT --- PAYOUTDB[(payout schema)]
    SUPPORT --- SUPPORTDB[(support schema)]
    NOTIF --- NOTIFDB[(notification schema)]
    ANALYTICS --- ANALYTICSDB[(analytics schema)]
    MEDIA --- OBJ
    ADMIN_SVC -.- ADMINDB[(admin schema)]

    Core --> MQ
    MQ --> NOTIF & ANALYTICS & CAT & STORE & ORDER & PAYOUT & PROMO
    Core --> REDIS
    Core --> DISC
    Core --> CFG
    Core --> OBS
```

One PostgreSQL 17 cluster is acceptable for cost (D2), with **one schema and one role per service**, no cross-schema grants, and cross-service queries forbidden. Per-service clusters change only configuration — no code.

---

## 4. Request path (the sequence every endpoint follows)

```text
Browser
  │ 1. https + first-party cookies (khmercraft_access, khmercraft_refresh)
  ▼
Edge (Nginx/ALB)          TLS terminate · WAF · static assets · HSTS
  │ 2. path-based routing to the gateway
  ▼
api-gateway               CORS · Redis rate limit · request size limit
  │ 3. verify JWT signature/exp/iss/aud → inject X-User-Id / X-User-Role / X-Token-Version / X-Request-Id
  │ 4. longest-prefix route + documented rewrites (§20.15)
  ▼
service                   5. re-validate token (defence in depth) · route role check
                          6. ownership check in the service → 404 if not owned
                          7. Bean Validation on the DTO (unknown fields rejected where strict)
                          8. @Transactional application service → domain policy → repository
                          9. outbox row written in the same transaction
  ▼
PostgreSQL               10. local transaction commits
  ▼
outbox relay             11. publishes to kc.events after commit; marks published_at
  ▼
consumers                12. idempotent on event_id; retries → DLQ
```

Gateway rules that matter:

- **Longest prefix wins.** `/api/sellers/my-stores/{id}/orders` must reach `order-service`, not `store-service`. Every such sub-path rewrite is explicit in configuration and covered by a contract test (spec §20.15, §7.1).
- **Retries only for idempotent GETs.** Never auto-retry a `POST`.
- **Circuit breakers per route** with a documented fallback for non-critical reads; a broken widget degrades, it does not 500.
- **`/internal/**` is rejected at the gateway.** Internal calls are service-to-service only.
- **Correlation id** generated or propagated (`X-Request-Id`, W3C `traceparent`).

---

## 5. Service topology and dependency edges

| Service | Depends on (sync) | Publishes | Consumes | Phase |
|---|---|---|---|---|
| `api-gateway` | all (routing) | — | — | P0 |
| `discovery-server`, `config-server` | — | — | — | P0 |
| `auth-service` | notification (async), Redis | `user.*` | — | P1 |
| `catalog-service` | store (read), media (read) | `product.*`, `stock.*` | `review.aggregate.updated`, `store.updated` | P2, P7 |
| `store-service` | auth (internal user), review (aggregate) | `store.*` | `user.registered.v1` (seller intent → draft store, Q-26), `subscription.paid`, `review.aggregate.updated` | P3, P7 |
| `cart-service` | catalog (batch product lookup) | — | `product.updated` (invalidate) | P4 |
| `order-service` | catalog (reserve/release), cart (read/clear), payment (intent) | `order.*` | `payment.succeeded/failed/refunded` | P5 |
| `payment-service` | PayWay (external), order (mark paid) | `payment.*`, `subscription.paid` | `order.placed`, `order.cancelled` | P6 |
| `media-service` | object storage | `media.ready` | — | P7 |
| `review-service` | order (eligibility) | `review.*` | `order.delivered` | P8 |
| `payout-service` | order (delivered facts) | `payout.*` | `order.delivered`, `payment.refunded` | P9 |
| `promotion-service` | payment (slide/intent) | `slide.*` | `payment.succeeded` | P10 |
| `pos-service` | catalog (stock), order (POS orders), payment (KHQR) | `pos.*` | — | P11 |
| `support-service` | order, payment (dispute→refund) | `support.*` | `order.*`, `payout.*` | P12 |
| `notification-service` | SMTP | `notification.created` | all `*` (email/notification triggers) | P1 (templates), P12 (full) |
| `analytics-service` | — (read models only) | `report.generated` | `order.*`, `payment.*`, `review.*`, `product.*`, `user.*` | P12 |
| `admin-service` | domain services (commands) | `admin.action.performed` | all | P12 |
| `share-service` | catalog, store (read) | — | — | P12 |

**Dependency rule:** a service may only depend on a service earlier in the build order, or one it reaches asynchronously. This keeps P0 → P13 a valid topological order and prevents circular startup dependencies.

---

## 6. Failure domains and degradation policy

| Failure | Effect | Required behaviour |
|---|---|---|
| `analytics-service` down | dashboards empty | Seller dashboard returns partial data + `degraded: ["analytics"]`; never a 500 |
| `notification-service` down | no email/in-app | Business transactions still commit; outbox retains events; alerts fire on lag |
| `media-service` down | no new uploads | Existing CDN URLs keep working; product create with a new image fails with a clear `503`, product edit without image succeeds |
| `catalog-service` down | browsing fails | Checkout fails closed with `503` (cannot price or reserve); browsing shows a maintenance path |
| `cart-service` down | cart unusable | Checkout with explicit `items` still works (documented) |
| `payment-service` down | no online payment | COD checkout still succeeds; PayWay checkout fails with `503 PAYMENT_UNAVAILABLE`; orders stay `PENDING` |
| `RabbitMQ` down | side effects delayed | Writes still commit (outbox); relay backs off; alert at lag threshold |
| `Redis` down | rate limits and cache miss | Rate limiting degrades to a conservative per-instance limit; **never** fail open to unlimited |
| PostgreSQL primary down | service unavailable | Readiness fails fast; no restart loop (liveness excludes dependencies) |

**Rule:** side-effect dependencies are asynchronous and never block a commit. Data dependencies (catalog, order, payment) fail closed with a stable error code and a documented user-visible message.

---

## 7. Data flow boundaries

- **Product/price/stock** originate only in `catalog-service`. Everything else holds a snapshot or an id.
- **Order history is immutable**: `order_items` snapshot name, price, seller and image at purchase time (BR-06). Re-pricing history by re-resolving the catalog is a defect.
- **Payment is the source of truth for money collected**; order status is the source of truth for fulfilment. Neither is inferred from the other without reconciliation.
- **Payout accrual is event-driven** from `order.delivered`, reversed by `payment.refunded`; `payout-service` owns the ledger and derives balances rather than storing a mutable running total.
- **Ratings** are recomputed by `review-service` from approved reviews and pushed to catalog/store/search via `review.aggregate.updated` (BR-36) — never incremented in place.
- **Analytics** is a read model built from events; it never reads another service's schema and never joins across databases at query time.

Detail: [`DATA_MODEL.md`](DATA_MODEL.md).

---

## 8. Migration strategy (strangler fig)

Three rules make cutover safe (spec §10.1):

1. **The gateway is the only switch.** A prefix moves from `legacy` to `new` by configuration, with rollback = weight back to 0.
2. **One aggregate at a time.** A prefix switches only after its data is migrated, reads are verified against production snapshots, and writes have a rollback path.
3. **No cross-store transactions.** Where the monolith used one Mongo session, the target uses a saga with tested compensation.

Per-prefix cutover: **shadow** (mirror, compare, write nothing) → **canary** (5% sticky by user) → **ramp** (25 → 50 → 100, ≥48 h per step) → **retire** (after ≥1 week quiet).

Automatic rollback threshold: error rate > 1% or any payment discrepancy for 5 minutes. Owner: on-call lead.

Token bridge during transition (P1): both stacks validate the same RS256 key so legacy keeps accepting tokens minted by `auth-service`. Removed at decommission.

Detail: [`../roadmap/ROADMAP.md`](../roadmap/ROADMAP.md), spec §10.

---

## 9. Cross-cutting mechanisms (where they live)

| Mechanism | Implementation home | Consumed by |
|---|---|---|
| Error model + stable codes | `platform-common` (`ProblemDetail` factory, `ErrorCode`) | all services |
| Legacy vs v1 error envelope selection | `platform-common` (`GlobalExceptionHandler` base) | all services |
| UUIDv7 ids, `Money`, `PageResponse`, `Clock` | `platform-common` | all services |
| JWT resource-server config, `CurrentUser`, ownership guards | `platform-security` | all services |
| Outbox entity, envelope, relay, idempotent-consumer base | `platform-messaging` | producers/consumers |
| JSON logging, redaction, Micrometer tags, trace propagation | `platform-observability` | all services |
| Testcontainers base class, JWT factory, fixture builders | `platform-test` | tests only |
| Rate limiting | gateway (Bucket4j + Redis) | edge |
| Idempotency store | per-service table (§21.2) | money mutations |
| Audit log | `admin-service` table + calls from domain services | admin actions |

Platform libraries stay **thin** (AR-8): no domain logic, no business events. A shared library that grows business rules becomes a distributed monolith with lockstep upgrades.

---

## 10. Non-functional targets (summary)

| Concern | Target |
|---|---|
| Availability | Browse/search 99.9%, checkout 99.5%, admin 99.0% (30-day SLOs, [`OBSERVABILITY_AND_SLO.md`](OBSERVABILITY_AND_SLO.md)) |
| Latency | p95: listing < 400 ms, detail < 300 ms, checkout < 800 ms, seller dashboard < 1 s |
| Payload | 24-item product page < 250 KB; no base64 |
| Scale | Horizontal per service; stateless; state in Postgres/Redis |
| RTO/RPO | RTO 1 h, RPO 5 min via PITR |
| Recovery | Rollback of any service is one command; gateway weight flip is instant |
| Deployability | One image per service, immutable tags, promoted by digest |

---

## 11. Explicit non-goals for v1

Recorded so agents do not build them: Kubernetes orchestration (Compose first, D9); OpenSearch (Postgres FTS until ~50k products, D10); offline POS (D15); multi-currency and FX (D6); frontend rewrite (D8); card storage/PCI vault; multi-region; WebSocket push (SSE is sufficient); event sourcing as a system-wide pattern (outbox + read models only).

---

*Design changes require an ADR. If reality diverges from this document, the document is corrected in the same change (AGENTS.md A-22).*
