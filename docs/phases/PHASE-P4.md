# Phase P4 — Cart (`cart-service`)

> **Status:** READY (P2 and P3 DONE) · **Milestone:** M3 · **Gate:** G3 · **Depends on:** P2, P3 · **Effort:** ~5 person-weeks
> **Spec:** §5.4, §19.3 (BR-02…BR-04, BR-13), §19.6 (cart shape), §20.3, §22.1 (P4), §22.2 (CART-1…CART-8)
> **Services:** `cart-service`

---

## 1. Objective

One server-side cart per user, with totals computed server-side on every read and prices never stored. Simple service, but it is where the two most common money defects originate: a cached price and a client-supplied total.

---

## 2. Scope

### 2.1 Endpoints

| Method | Path | Notes |
|---|---|---|
| GET | `/api/cart` | enriched from catalog; totals computed |
| POST | `/api/cart/items` | `{productId, quantity}`; existing line increments, sum validated against stock |
| PATCH | `/api/cart/items/{itemId}` | `{quantity}` 1–999 |
| DELETE | `/api/cart/items/{itemId}` | |
| DELETE | `/api/cart/clear` | literal path **before** `/{itemId}` in the router |
| internal | `GET /internal/carts/{userId}` | checkout source |
| internal | `DELETE /internal/carts/{userId}` | idempotent; used after order creation |

### 2.2 Business rules
BR-02 (price always from catalog; stored price ignored; deleted products dropped silently), BR-03 (flat delivery: 0 if subtotal 0, 0 if ≥ 50, else 3.50), BR-04 (total = round(subtotal + fee), `itemCount` = sum of quantities), BR-13 (ACTIVE and stock > 0; merged quantity ≤ stock, else `409` with `{available, requested}`).

### 2.3 Schema
`carts` (unique `user_id`), `cart_items` (unique `(cart_id, product_id)`, **no price column**) + outbox. Q-18 correction applies.

### 2.4 Events
**Publish:** none required.
**Consume:** `product.updated.v1` → invalidate stale lines/cache.

### 2.5 Cross-service calls
`POST /internal/products/batch` (≤100 ids) for one-round-trip enrichment. Timeout 500 ms/2 s, circuit breaker, degraded behaviour: drop enrichment and return line ids with `status: UNKNOWN` rather than failing the cart.

---

## 3. Tasks

| ID | Task |
|---|---|
| P4-T1 | Migrations: carts, cart_items, outbox |
| P4-T2 | `Cart`/`CartItem` entities; one cart per user (create on demand, race-safe via unique constraint) |
| P4-T3 | Add/merge semantics with merged-quantity stock validation |
| P4-T4 | `DeliveryFee` policy + `CartTotals` calculator (pure, unit-tested) |
| P4-T5 | Batch enrichment client with timeout, breaker, degraded path |
| P4-T6 | Drop deleted/archived lines from the response without erroring |
| P4-T7 | Clear + internal get/clear endpoints (idempotent) |
| P4-T8 | Redis cache: short TTL, invalidate on write; never cache prices beyond the request |
| P4-T9 | `product.updated.v1` consumer (idempotent) |
| P4-T10 | OpenAPI export + cart-shape fixture per §19.6 |

---

## 4. Dependencies and prerequisites

P2 (catalog read + batch endpoint), P3 (store summary for `storeName` in cart lines). Catalog batch endpoint contract-tested.

---

## 5. Testing requirements

**Acceptance IDs:** `CART-1 … CART-8`.
- CART-1 empty cart zeros; CART-2 $20×2 → subtotal 40, fee 3.50, total 43.50; CART-3 subtotal exactly 50 → fee 0; CART-4 duplicate add merges; CART-5 over-stock → `409` with `details`; CART-6 archived product dropped silently; CART-7 price change reflected; CART-8 remove last item → empty.

**Additional mandatory tests:** fee boundary at 49.99/50.00; quantity 0 → `422`; quantity 1000 → `422`; foreign `itemId` → `404`; concurrent adds of the same product do not duplicate a line; enrichment timeout returns a degraded but valid cart; clear is idempotent; internal clear is idempotent.

---

## 6. Exit gate (G3, joint with P5, P6)

- [ ] `CART-1 … CART-8` green.
- [ ] `cart_items` has no price column (schema assertion in review + migration check).
- [ ] Totals recomputed on every read proven by CART-7.
- [ ] Degraded enrichment demonstrated (breaker open, cart still renders).
- [ ] Internal cart endpoints contract-tested for order-service.
- [ ] Completion report appended.

---

## 7. Risks and watch items

| Risk | Watch for | Response |
|---|---|---|
| Price snapshot creeping in | a `unit_price` column or a cached line price | BR-02 assertion + review checklist |
| N+1 enrichment | one call per line | batch endpoint + query-count test |
| Router captures `clear` as an item id | delete-cart returning `404 CART_ITEM_NOT_FOUND` | literal path registered first |
| Cache serving stale prices | pricing divergence after an edit | never cache price beyond the request; TTL on ids only |
| Cart user race | two carts created for one user | unique constraint + on-demand creation retry |

---

## 8. Documentation to update

`DATA_MODEL.md` (cart tables, no price), `API_CONTRACT_STRATEGY.md` if any envelope detail differs, `open-questions.md` Q-12 (guest carts — default stands), `PROGRESS.md`.

---

## 9. Completion report

`AGENTS.md` §9 template with endpoints, BR-02…BR-04/BR-13, tests, `CART-1…CART-8`, migrations, contract diff, verification.
