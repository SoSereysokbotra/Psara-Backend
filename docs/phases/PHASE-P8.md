# Phase P8 — Reviews (`review-service`)

> **Status:** IN_PROGRESS (S069, 2026-12-22; exception `ISS-023`) · **Milestone:** M4 · **Gate:** G4 · **Depends on:** P5, P7 · **Effort:** ~4 person-weeks
> **Spec:** §5.9, §19.3 (BR-34…BR-37), §20.6, §22.1 (P8), §22.2 (REV-1…REV-8)
> **Services:** `review-service`

---

## 1. Objective

Only real buyers of delivered products may review, once per product per order, and ratings must be derived, never incremented. Reviews are the highest-visibility trust signal in the marketplace and the easiest place to accidentally allow fake or duplicated feedback.

---

## 2. Scope

### 2.1 Endpoints

| Method | Path | Notes |
|---|---|---|
| POST | `/api/reviews` | `{orderId, productId, rating, comment, images?}` ≤6 images |
| GET | `/api/products/{id}/reviews` | `{reviews[], ratingBreakdown{1..5}, total, page, limit, totalPages}`; sort `newest|oldest|highest|lowest`; approved only |
| GET | `/api/sellers/my-stores/{storeId}/reviews` | owner; `rating?`, `sort` |
| POST | `/api/sellers/my-stores/{storeId}/reviews/{reviewId}/reply` | one reply; `409 ALREADY_REPLIED`; editable 24 h |
| POST | `/api/sellers/my-stores/{storeId}/reviews/{reviewId}/flag` | `{reason?}`; never auto-deletes |

### 2.2 Business rules
BR-34 (eligibility: owned order → `404`, product in order → `404 ORDER_ITEM_NOT_FOUND`, delivered → `409 ORDER_NOT_DELIVERED`, uniqueness → `409 ALREADY_REVIEWED`), BR-35 (`verifiedPurchase` always true, server-derived; `moderationStatus` defaults `APPROVED`), BR-36 (aggregates recomputed from approved reviews, average rounded to 1 decimal), BR-37 (public list approved only + breakdown; `totalPages` minimum 1).

### 2.3 Schema
`reviews` (unique `(buyer_id, order_id, product_id)`), `review_images`. Q-06: single `seller_response` column and `is_flagged` boolean for v1; `review_replies`/`review_flags` only if multi-reply/flag-history is adopted.

### 2.4 Events
**Publish:** `review.created.v1`, `review.replied.v1`, `review.flagged.v1`, `review.aggregate.updated.v1` (`productId`, `storeId`, `rating`, `reviewCount`). The rating is the product's; decide here how a store gets its own (P3 built no handler for it).
**Consume:** `order.delivered.v1` (enables review eligibility cache, if used).

### 2.5 Cross-service calls
`GET /internal/orders/{id}` for eligibility (timeout + breaker). If order-service is unreachable, review creation fails closed with `503` — never accept a review that cannot be verified. Catalog and store consume the aggregate event; review-service never writes their tables.

---

## 3. Tasks

| ID | Task |
|---|---|
| P8-T1 | Migrations: reviews, review_images (+ outbox, processed_events) |
| P8-T2 | `Review` entity, `ReviewModerationStatus` enum; unique constraint as the backstop |
| P8-T3 | Eligibility service: order ownership, product presence, delivered state, uniqueness |
| P8-T4 | Create review with server-derived `verifiedPurchase`, image cap, comment rules |
| P8-T5 | Aggregate recomputation (AVG/COUNT over approved) → `review.aggregate.updated.v1` |
| P8-T6 | Public review list with breakdown, sorting, pagination (approved only) |
| P8-T7 | Seller list with filters; ownership `404` |
| P8-T8 | Reply (one per review, 24 h edit window) + flag |
| P8-T9 | Catalog/store consumer integration verified end-to-end (rating reaches product & store) |
| P8-T10 | ETL: legacy reviews, natural key re-derived; unlinkable reviews become unverified rather than dropped |
| P8-T11 | OpenAPI export + review-list fixture per §19.6 |

---

## 4. Dependencies and prerequisites

P5 (order internal API, delivered state) and P7 (products/stores exist to attach aggregates). Catalog and store consumers from P2/P3 must be enabled.

---

## 5. Testing requirements

**Acceptance IDs:** `REV-1 … REV-8`.
- REV-1 delivered order → `201`, `verifiedPurchase=true`, `APPROVED`; REV-2 duplicate → `409 ALREADY_REVIEWED`;
- REV-3 undelivered → `409 ORDER_NOT_DELIVERED`; REV-4 product not in order → `404 ORDER_ITEM_NOT_FOUND`;
- REV-5 another buyer's order → `404`; REV-6 `verifiedPurchase` in body → `422`; REV-7 seven images → `422`;
- REV-8 rating and count recomputed, average to 1 decimal.

**Additional mandatory tests:** rating 0 and 6 → `422`; empty comment → `422`; seller reply from a foreign store → `404`; second reply → `409`; reply edit after 24 h rejected; flag does not hide the review; breakdown sums to total; `totalPages` ≥ 1 for zero results; PII (buyer email/phone) absent from every review payload; aggregate recalculation after moderation change; order-service down → `503`, no review created.

---

## 6. Exit gate (G4, review items)

- [ ] `REV-1 … REV-8` green.
- [ ] Rating propagated to product and store via events (verified in both databases).
- [ ] No buyer PII in any review response (assertion).
- [ ] Legacy review ETL reconciles counts; unlinkable reviews marked unverified and reported.
- [ ] Aggregate rounding proven with a fixture whose average is x.x5.
- [ ] Completion report appended.

---

## 7. Risks and watch items

| Risk | Watch for | Response |
|---|---|---|
| Incremental rating updates | drift after moderation/deletion | always recompute (BR-36) |
| Eligibility cached too long | reviews after a refund/cancel | re-check at creation; cache only as an optimisation |
| Duplicate under concurrency | two reviews for one order item | unique constraint + `409` mapping |
| PII leak in list payloads | buyer name/phone over-exposed | name only, abbreviated; absence test |
| Store sees other stores' reviews | data leak | ownership `404` + test |

---

## 8. Documentation to update

`DATA_MODEL.md` (review tables + Q-06 outcome), `open-questions.md` Q-06, `EVENT_AND_SAGA_DESIGN.md` (aggregate event payload), `PROGRESS.md`.

---

## 9. Completion report

`AGENTS.md` §9 template: endpoints, BR-34…BR-37, tests, `REV-1…REV-8`, migrations, events, aggregate propagation evidence, contract diff, verification.
