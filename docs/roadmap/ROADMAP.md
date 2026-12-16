# Development Roadmap

> **Status:** ACTIVE · **Owner:** Engineering Lead · **Last reviewed:** P0 planning
> **Authoritative phase source:** spec §22.1 (see [ADR-0018](../decisions/ADR-0018-phase-plan-reconciliation.md))
> **Rule:** work moves strictly P0 → P13. A phase may not start while a dependency is not `DONE`.

---

## 1. How to read this roadmap

- **Phases are `P0 … P13`.** They are the only unit of work. Each has a file in [`../phases/`](../phases/) with objectives, tasks, tests and an exit gate.
- **Milestones are `M0 … M5`.** They are reporting groupings mapped onto phases (ADR-0018) and carry the six gates `G0 … G6`. Milestones are never used as work units.
- **A phase ends with a gate, not a date.** Dates are planning guidance only; the gate is what stops or releases work.
- **Status lives in [`../agent/PROGRESS.md`](../agent/PROGRESS.md)**, not here. This document describes the plan; PROGRESS describes reality.

---

## 2. Phase ↔ milestone map

| Milestone | Phases | Gate | Question the gate answers |
|---|---|---|---|
| **M0 Foundation** | P0 | **G0** Platform ready | Can we deploy, observe and roll back a service? |
| **M1 Edge and identity** | P1 | **G1** Identity ready | Does identity work end to end on the new stack? (Existing users: at the cutover, ADR-0023) |
| **M2 Catalog and store read path** | P2, P3, P7 (media) | **G2** Read parity | Do catalog and store reads match legacy? |
| **M3 Commerce write path** | P4, P5, P6 | **G3** Money safe | Does checkout reconcile to the cent? |
| **M4 Seller and admin** | P7 (write), P8, P9, P10, P11 | **G4** Seller complete, **G5** Admin complete | Can a seller run a full day? Can an admin operate without the legacy app? |
| **M5 Hardening and cutover** | P12, P13 | **G6** Decommission-ready | Is the legacy app unused? |

---

## 3. Dependency graph

```mermaid
flowchart TD
    P0[P0 Foundation<br/>POM · platform libs · compose · gateway skeleton · CI]
    P1[P1 auth-service]
    P2[P2 catalog read]
    P3[P3 store read]
    P4[P4 cart-service]
    P5[P5 order-service]
    P6[P6 payment-service<br/>PayWay + subscriptions]
    P7[P7 store write + media-service]
    P8[P8 review-service]
    P9[P9 payout-service]
    P10[P10 promotion-service]
    P11[P11 pos-service]
    P12[P12 support · notification · analytics · share · admin]
    P13[P13 Gateway rewrites · contract suite · cutover rehearsal]

    P0 --> P1
    P1 --> P2
    P1 --> P3
    P2 --> P4
    P3 --> P4
    P4 --> P5
    P5 --> P6
    P2 --> P7
    P3 --> P7
    P5 --> P8
    P7 --> P8
    P5 --> P9
    P7 --> P9
    P7 --> P10
    P9 --> P10
    P7 --> P11
    P6 --> P12
    P8 --> P12
    P9 --> P12
    P10 --> P12
    P11 --> P12
    P12 --> P13
```

**Hard edges worth naming:** `auth` gates everything (no service can enforce identity until tokens are issued or verified). `catalog` and `store` are mutually dependent at read time (a product needs a store name), so P2 and P3 ship close together. `order` and `payment` are sequential — P6 cannot start meaningfully before P5's order contract is stable.

---

## 4. Phase table

Acceptance-id ranges follow spec §22.2 (the test catalog), not the summary ranges in §22.1 — where they differ, §22.2 wins and the difference is recorded in ADR-0018 and Q-23/Q-24.

| Phase | Deliverable | Depends on | Services touched | Effort (person-weeks) |
|---|---|---|---|---:|
| **P0** | Parent POM, `platform-*` libraries, dev compose, Postgres roles/schemas, RabbitMQ/Redis/MinIO, Eureka, Config Server, gateway skeleton, CI pipeline, observability baseline | — | platform, gateway | 12 |
| **P1** | `auth-service` complete + notification email templates | P0 | auth, notification | 18 |
| **P2** | `catalog-service` read side + taxonomy seed | P1 | catalog | 12 |
| **P3** | `store-service` read side (directory, detail) | P1 | store | 6 |
| **P4** | `cart-service` | P2, P3 | cart | 5 |
| **P5** | `order-service` (checkout, lifecycle, seller/buyer views) | P4 | order | 14 |
| **P6** | `payment-service` (PayWay KHQR, subscriptions, refunds) | P5 | payment | 13 |
| **P7** | `store-service` write side + `media-service` | P3, P2 | store, catalog (write), media | 12 |
| **P8** | `review-service` | P5, P7 | review | 4 |
| **P9** | `payout-service` | P5, P7 | payout | 8 |
| **P10** | `promotion-service` | P7, P9 | promotion | 5 |
| **P11** | `pos-service` | P7 | pos | 8 |
| **P12** | `support-service`, `notification-service` (in-app/SSE), `analytics-service`, `share-service`, `admin-service` | all | support, notification, analytics, share, admin | 20 |
| **P13** | Gateway rewrite table, full contract suite, cutover rehearsal, decommission runbook | all | gateway, all | 7 |
| | | | **Total** | **144** |

Estimates include tests, documentation and review. They are planning ranges, not commitments (ADR-0018 §3). The spec's §16.3 total of 146–156 person-weeks remains the reference envelope.

**Sequential critical path:** P0 → P1 → P2 → P4 → P5 → P6 → P12 → P13. Nothing shortens this chain except finishing each phase cleanly.

---

## 5. What may run in parallel

Parallelism is allowed **only inside a phase**, across services with no dependency edge, and only when each unit is listed in `HANDOFF.md` before it starts.

| Window | Safe parallel work | Never parallel |
|---|---|---|
| P0 | platform libs · compose/infra · CI · observability | — (one platform track) |
| P2 + P3 | catalog read and store read (different services, one shared read of store summary via internal API) | — |
| P5 | order aggregate · lifecycle/state machine · seller/buyer query views | checkout saga with anything that changes reservation semantics |
| P7 | store write · media · catalog write | two agents editing `catalog-service` at once |
| P9 + P10 | payout and promotion (promotion depends on payment, not on payout) | — |
| P12 | support · analytics · admin · share · notification are independent | analytics and admin editing the same read model |
| P13 | contract suite · cutover rehearsal · docs | changing routing while running the rehearsal |

**Anti-parallelism:** never run two agents on the same service module, never start a later phase's schema while an earlier phase's tests are red, and never parallelise a phase whose gate depends on a single integration test (P5's checkout saga, P6's settlement).

---

## 6. Gate definitions and evidence

Each gate is signed off in the phase file that closes it, with evidence pasted in. A gate is not "passed" because time elapsed.

### G0 — Platform ready (closes M0 / P0)
- `docker compose up` starts every infrastructure container from a clean checkout.
- `./mvnw -q verify` passes on the module skeleton.
- One trivial service deploys end-to-end through the gateway.
- A request produces a trace spanning gateway → service → database.
- A deliberate 500 triggers a test alert.
- Rollback of that service is one command, demonstrated.

### G1 — Identity ready (closes M1 / P1)
- All §22.2 `AUTH-1 … AUTH-12` tests green.
- Refresh rotation and reuse detection proven.
- A verifier with no shared secret accepts tokens minted by `auth-service` (token bridge contract).
- Moved to the identity cutover by [ADR-0023](../decisions/ADR-0023-legacy-checks-at-identity-cutover.md): login replay for 100% of migrated users, tokens accepted by the legacy app, login p95 against the legacy baseline.

### G2 — Read parity (closes M2 / P2, P3, P7-media)
- `CAT-1 … CAT-10` and `STORE-1 … STORE-4`, `MEDIA-1 … MEDIA-5` green.
- Shadow-diff of catalog and store reads against legacy: mismatch < 0.1%, every remaining diff explained. *(Catalog: done on demo data; the production-data run is at the cutover, [ADR-0024](../decisions/ADR-0024-catalog-production-data-at-cutover.md).)*
- 24-item product page < 250 KB; no base64 anywhere (measured).
- Image URLs resolve from object storage/CDN with correct cache headers.

### G3 — Money safe (closes M3 / P4, P5, P6)
- `CART-*`, `ORD-1 … ORD-14`, `PAY-1 … PAY-10` green.
- Scripted end-to-end purchase against PayWay sandbox: QR → settlement → stock decrement → cart clear.
- Killing the payment service mid-saga leaves the order pending and releases stock after the timeout (chaos test).
- Duplicate webhooks do not double-settle.
- 7 consecutive days of settlement reconciliation with zero diff.

### G4 — Seller complete (closes M4 / P7-write, P8, P9, P10, P11)
- `STORE-5 … STORE-16`, `REV-*`, `PAYOUT-*`, `PROMO-*`, `POS-*` green.
- A seller can complete a full day: onboard → product with image → receive order → deliver → get paid → see analytics → open/close a POS shift.
- Five pilot stores complete that journey in staging.

### G5 — Admin complete (closes M4)
- `ADMIN-1 … ADMIN-7` green; every admin mutation writes an audit row.
- An admin can operate without the legacy app: approvals, moderation, payouts, settings, reports.
- Ops checklist signed off (runbooks exercised once).

### G6 — Decommission-ready (closes M5 / P12, P13)
- Full contract suite green; legacy URL parity report shows zero unexplained differences.
- Every §20 endpoint served by the new stack.
- Legacy traffic zero for 14 consecutive days.
- Mongo archived read-only; decommission runbook executed in staging.

---

## 7. Cutover sequencing (inside and after P13)

At P13, every prefix already has a documented cutover recipe: **shadow → canary 5% → ramp 25/50/100 (≥48 h per step) → retire after ≥1 week quiet**, with rollback = gateway weight back to 0.

Automatic rollback threshold for any canary: error rate > 1% or any payment discrepancy for 5 minutes. Decision owner: on-call lead.

Decommission (post-P13 operational work, not a coding phase): freeze legacy to read-only → final delta sync → archive Mongo to object storage (readable 90 days) → remove legacy route → delete deployment → rotate keys → delete dead code and migration scripts (keep them in `ops/migration/` for audit).

---

## 8. Risks by phase

| Phase | Dominant risk | Early warning | Mitigation built into the phase |
|---|---|---|---|
| P0 | Platform shortcuts repaid by every later phase | agents improvising config, duplicated security setup | G0 exit criteria are non-negotiable |
| P1 | Token incompatibility between stacks | legacy rejects new tokens | token bridge tested in P1, not discovered in P2 |
| P2 | Payload still too large | response-size metric trending up | summary DTOs + a size assertion in the contract test |
| P3 | Ownership bypass | cross-tenant tests skipped | 404 tests required per endpoint |
| P4 | Price snapshot creeping into `cart_items` | a `unit_price` column appears | schema review + CART-7 |
| P5 | Oversell / orphaned reservations | orders pending > 30 min, negative-stock attempts | conditional update, idempotent reserve/release keyed by `orderId`, recovery job |
| P6 | Double settlement / mis-settlement | settlement diff ≠ 0, duplicate `tran_id` errors | unique `tran_id`, settle only from `check-transaction-2`, daily reconciliation |
| P7 | Base64 surviving migration | response-size regression | import path + assertion that no response contains `data:` |
| P8 | Rating drift | product rating mismatch vs recomputed | recompute from approved reviews, never increment |
| P9 | Double payout | an order appearing in two payouts | partial unique index + ledger uniqueness + PAYOUT-8 |
| P10 | `isPaid` inverted, or free advertising | paid slides with no settled payment | BR-47 + payments integration test |
| P11 | Shift math wrong | variance non-zero on a clean shift | formula test with table-driven cases (POS-2) |
| P12 | Admin writing domain data directly | cross-schema writes appearing | audit requirement + command-only design |
| P13 | Routing ambiguity | one sub-path served by the wrong service | explicit rewrite table + a test per route |

Cross-project risks (organisational, scope, cost) are tracked in [`../agent/ISSUES.md`](../agent/ISSUES.md).

---

## 9. Change control

- **Adding scope** to a phase requires: a note in the phase file, the affected §20 endpoint or BR reference, and an entry in `PROGRESS.md`. Scope that is not in §9/§20 does not enter a phase (A-1).
- **Removing scope** requires the same, plus an entry in `TECH_DEBT.md` and an explicit statement in the completion report — "not done" must never be silent.
- **Re-ordering phases** requires an ADR and a dependency-graph update here.
- **Slipping a gate** is legitimate; **weakening a gate** is not. If a gate cannot pass, the phase reports `BLOCKED` with the failing evidence.
- New phases are appended, never inserted, so phase files stay stable for agents.

---

## 10. Definition of a finished project

The project is complete when: all 81 features are served by the new stack, G0–G6 are signed, every §22.2 test id is green, the legacy application is decommissioned and archived, and every document in this set reflects the shipped system. Until then, `PROGRESS.md` is the single source of truth for where we are.

---

*Plans change; evidence does not. When this roadmap and `PROGRESS.md` disagree, `PROGRESS.md` is what actually happened — and this document is corrected in the same change.*
