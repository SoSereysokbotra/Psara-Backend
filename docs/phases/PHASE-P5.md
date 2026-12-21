# Phase P5 — Orders (`order-service`)

> **Status:** IN_PROGRESS (S067, 2026-12-18) · **Milestone:** M3 · **Gate:** G3 (joint with P6) · **Depends on:** P4 (DONE) · **Effort:** ~14 person-weeks
> **Spec:** §5.5, §3.9, §19.3 (BR-05…BR-18), §19.4 (order state machine), §20.4, §22.1 (P5), §22.2 (ORD-1…ORD-14)
> **Services:** `order-service`

---

## 1. Objective

Own the order aggregate and its lifecycle, orchestrate checkout across catalog/cart/payment, and make oversell impossible. **This is the highest-risk phase in the project.** Half of the system's correctness lives in the state machine, the stock compensation and the price snapshot.

---

## 2. Scope

### 2.1 Endpoints

| Method | Path | Notes |
|---|---|---|
| POST | `/api/orders` | `Idempotency-Key` honoured; `items` optional (else consume cart); always `201` |
| GET | `/api/orders/my-orders` | buyer-scoped, newest first, `status` filter (Q-04: filtering implemented) |
| GET | `/api/orders/seller` | seller lines with `myItems[]`, `myTotal`, `availableActions[]` |
| GET | `/api/orders/{idOrNumber}` | owner, seller-with-a-line, or admin; else `404` |
| PATCH | `/api/orders/{id}/status` | `{status, note?}`; lifecycle policy |
| GET | `/api/sellers/my-stores/{storeId}/orders` | store view |
| GET | `/api/sellers/my-stores/{storeId}/customers` | distinct buyers + aggregates |
| GET | `/api/sellers/my-stores/{storeId}/customers/{customerId}` | customer detail + orders |
| GET | `/api/admin/orders` | read-only cross-store monitoring |
| internal | `GET /internal/orders/{id}`, `POST /internal/orders/{id}/mark-paid`, `POST /internal/orders/{id}/refund`, `GET /internal/orders/open-for-product/{productId}` | for payment, payout, review, catalog |

### 2.2 Business rules
BR-05 (totals from DB; client totals rejected `422`), BR-06 (line snapshot), BR-07 (order number `KC-YYMMDD-XXXXXX`), BR-09 (merge duplicate lines), BR-11 (cancel restores stock exactly once), BR-14 (initial payment status per method), BR-15 (initial `PENDING` + history row), BR-16 (items or cart; empty cart `400 CART_EMPTY`), BR-17 (visibility → `404`), BR-18 (history row per transition), BR-57 (open-orders query used by catalog archive).

### 2.3 State machine (§19.4) — the only authority

| From | To | Actors |
|---|---|---|
| `PENDING` | `CONFIRMED` | SELLER, ADMIN |
| `PENDING` | `CANCELLED` | BUYER, SELLER, ADMIN |
| `CONFIRMED` | `SHIPPED` | SELLER, ADMIN |
| `CONFIRMED` | `CANCELLED` | SELLER, ADMIN (buyer loses the right) |
| `SHIPPED` | `DELIVERED` | SELLER, ADMIN |
| `DELIVERED`, `CANCELLED` | — | terminal |

Illegal → `409 ILLEGAL_TRANSITION`; same status → `409 ALREADY_IN_STATUS`. Every transition appends history and emits `order.status.changed.v1`.

### 2.4 Schema
`orders`, `order_items`, `delivery_info`, `order_status_history`, `processed_events` (+ `order_sagas` only if richer compensation is adopted — Q-entry if so) + `outbox_events`, `idempotency_keys`.

### 2.5 Events
**Publish:** `order.placed.v1`, `order.status.changed.v1`, `order.cancelled.v1`, `order.delivered.v1`.
**Consume:** `payment.succeeded.v1` (mark paid), `payment.failed.v1`, `payment.refunded.v1` — all idempotent.

### 2.6 Cross-service calls (the saga)
`GET /internal/carts/{userId}` → `POST /internal/stock/reserve` (one catalog transaction, keyed by `orderId`) → persist order → `DELETE /internal/carts/{userId}` (best effort) → `POST /internal/payments` when `ABA_PAYWAY`. On any failure after reserve: `POST /internal/stock/release` keyed by the same `orderId`. Full sequence and compensation matrix: [`../architecture/EVENT_AND_SAGA_DESIGN.md`](../architecture/EVENT_AND_SAGA_DESIGN.md) §6.

---

## 3. Tasks

| ID | Task |
|---|---|
| P5-T1 | Migrations: orders, order_items, delivery_info, order_status_history, processed_events, idempotency_keys |
| P5-T2 | Entities + `OrderStatus`, `PaymentStatus`, `PaymentMethod`, `OrderChannel`, `RefundStatus`, `StatusActor` enums (§19.2 verbatim) |
| P5-T3 | `OrderNumber` generator (UTC date + 6 base36, unique) |
| P5-T4 | `OrderStateMachine` with actor-aware transitions — 100% branch coverage, table-driven |
| P5-T5 | Checkout saga: validation → merge lines → reserve → persist → clear cart → payment intent |
| P5-T6 | Idempotency: `Idempotency-Key` store, replay returns the stored response, conflicting payload `409` |
| P5-T7 | Stock reserve/release client (timeouts, breaker, compensation on every failure path) |
| P5-T8 | Order creation transaction: snapshot lines, delivery, totals, initial history, outbox event |
| P5-T9 | Status transition endpoint with history + event |
| P5-T10 | Cancel path: release stock exactly once; paid order → refund request |
| P5-T11 | Buyer/seller/admin query views (`myItems`, `myTotal`, `availableActions`) |
| P5-T12 | Customer aggregation queries (distinct buyers, aggregates, detail) |
| P5-T13 | `payment.*` consumers, idempotent on `event_id` |
| P5-T14 | Internal endpoints for payment/payout/review/catalog + `open-for-product` |
| P5-T15 | Recovery job for reservations without an order (reconciles by `orderId`) |
| P5-T16 | ETL: historical orders + lines (snapshots preserved, never re-priced) |
| P5-T17 | OpenAPI export + order/review/customer fixtures per §19.6 |

---

## 4. Dependencies and prerequisites

P4 gate (cart internal endpoints). Catalog reservation endpoint contract-tested (`/internal/stock/reserve|release`) with idempotency by `orderId`. Payment-service may not exist yet: behind a feature flag, `ABA_PAYWAY` checkout returns a documented `503 PAYMENT_UNAVAILABLE` until P6 — never a fake QR.

---

## 5. Testing requirements

**Acceptance IDs:** `ORD-1 … ORD-14`.
- ORD-1 COD from cart: `201`, `PENDING`/`PENDING`, cart cleared, stock decremented, `sold_count` incremented.
- ORD-3 `totalAmount` in body → `422`; ORD-4 two buyers race for the last unit → exactly one `201`;
- ORD-5 duplicate product ids merged; ORD-6 one line out of stock → nothing persisted, nothing left decremented;
- ORD-7 confirm appends history; ORD-8 buyer cancel after confirm → `409`; ORD-9 cancel restores once; ORD-10 double cancel no-ops/`409` without double restore;
- ORD-11 foreign buyer `404`; ORD-12 seller with one line `200`; ORD-13 number regex + uniqueness; ORD-14 page 2 correct and newest-first.

**Additional mandatory tests:** full `OrderStateMachineTest` (every legal and illegal transition × every actor); price-snapshot immutability after a product edit (BR-06); order lookup by number in `GET` and `PATCH`; saga compensation on reserve failure, persist failure, payment-initiation failure; recovery job (reserve without order); concurrency test for two simultaneous status transitions (`@Version` → one wins, one `409`); payload-size and N+1 assertions on seller order lists.

---

## 6. Exit gate (G3, joint with P4, P6)

- [ ] `ORD-1 … ORD-14` green.
- [ ] `OrderStateMachineTest` at 100% branch coverage; the matrix is generated from the §19.4 table.
- [ ] Oversell race test green (ORD-4) and repeated 100× without a single double-success.
- [ ] Every compensation path exercised (kill payment-service mid-saga; kill catalog before/after reserve).
- [ ] No order left with unreserved stock or reserved stock without an order (recovery job evidence).
- [ ] Historical order ETL reconciles count and money totals exactly.
- [ ] Cross-tenant reads return `404` across buyer, seller and admin scopes.
- [ ] Completion report appended.

---

## 7. Risks and watch items

| Risk | Watch for | Response |
|---|---|---|
| Reserve/persist ordering | orphaned reservations or oversell | reserve → persist → compensate; keyed idempotency; recovery job |
| Client totals accepted | a body field influencing totals | BR-05 rejection test |
| Re-pricing history | lines resolved from current catalog | snapshot DTOs, immutability test |
| Cancel double-restores stock | stock inflation | idempotent release keyed by `orderId` |
| Concurrent transitions | last-writer-wins corruption | `@Version` + `409` |
| Seller sees other stores' lines | data leak | `myItems` filtered by `seller_user_id` + test |
| Status events dropped | notifications/analytics gaps | outbox in the same transaction as the transition |

---

## 8. Documentation to update

`EVENT_AND_SAGA_DESIGN.md` (any compensation change), `DATA_MODEL.md` (final order columns/indexes), `API_CONTRACT_STRATEGY.md` (order quirks), `open-questions.md` Q-04, `SECURITY_ARCHITECTURE.md` if visibility rules move, `PROGRESS.md`.

---

## 9. Completion report

Not written yet. A §9 report is written only when every exit-gate item above is met and ticked (AGENTS.md §6, §9).
