# Events, Sagas and Asynchronous Consistency

> **Status:** ACTIVE · **Owner:** Architecture · **Last reviewed:** P0 planning
> **Source:** spec §3.7–§3.10, §19.8, §21.2, Appendix A · Normative on conflict: spec §19–§23
> **Audience:** any agent publishing or consuming an event, or touching checkout, refund, payout or settlement

---

## 1. Why this document exists

This system has no distributed transactions. Everything that must happen "as well as" a commit — email, notifications, search indexing, rating aggregates, analytics, payout accrual — happens through events. Everything that must happen "instead of" a commit — reserving stock, settling a payment, moving money — happens through an explicit saga with compensation.

Getting this wrong produces the two failure modes that have cost real marketplaces the most: **double-spending stock** and **double-settling money**. Both are prevented structurally here, not by care.

---

## 2. Transport and envelope

| Aspect | Decision |
|---|---|
| Broker | RabbitMQ 4.x (D1); topic exchange `kc.events`, dead-letter exchange `kc.dlx` |
| Routing key | the event type, e.g. `order.placed.v1` |
| Envelope | spec Appendix A: `id` (UUIDv7), `type`, `source`, `subject`, `time`, `traceparent`, `idempotencyKey`, `version`, `data` |
| Naming | `domain.entity.verb.v1`, past tense, facts not commands |
| Payload | ids plus the minimal facts needed to react — never a full aggregate snapshot |
| Ordering | guaranteed per partition key (`orderId`, `storeId`, `payoutId`) only; never globally |
| Contracts | JSON Schema for every event in one AsyncAPI document, `contracts/asyncapi/khmercraft-events.yaml`; producers and consumers are checked against it in tests (§13) |
| Breaking change | new `.vN` suffix; both versions run during overlap; the old one is retired by ADR |

The broker is an implementation detail behind the `platform-messaging` adapter: swapping to Kafka touches only that adapter (D1).

---

## 3. Outbox: the reliability mechanism

Every producer writes to `outbox_events` **in the same local transaction as the state change** (A-14). A separate relay publishes after commit.

```text
@Transactional {
    orderRepository.save(order);              // state
    outbox.append(OrderPlacedV1.of(order));   // same transaction
}                                             // commit → both or neither

relay (@Scheduled ~500ms, or pg_notify)
   select unpublished rows FOR UPDATE SKIP LOCKED
   publish with publisher confirms → set published_at
   on failure: attempts++, last_error, exponential backoff, alert at threshold
```

Rules:

- Never publish inside a business transaction directly to the broker — a commit rollback would leave a phantom event.
- The relay is idempotent and multi-instance safe (`SKIP LOCKED` or ShedLock).
- `occurred_at` orders the backlog; the relay drains oldest-first.
- Retention: published rows are purged after 7 days (≥ the reconciliation window).
- A stuck relay is a page-worthy alert: side effects stop even though writes succeed.

---

## 4. Consumers: idempotency and failure handling

```text
@RabbitListener(queues = "order.payment.succeeded")
@Transactional
void on(PaymentSucceededV1 event) {
    if (!processedEvents.claim(consumerGroup, event.id())) return;  // duplicate → no-op
    orderService.markPaid(event.data());                            // state change + its own outbox rows
}
```

| Rule | Detail |
|---|---|
| Deduplicate on `event_id` | `processed_events(consumer_group, event_id)` primary key — a duplicate delivery is normal, not an error |
| Manual ack, bounded retry | retry with backoff; after 5 failures route to `dlq.<queue>` with the reason |
| Unknown `type` | log at INFO and skip — never crash the consumer |
| Malformed known event | retry, then DLQ; never partially apply |
| Poison message | inspected and replayed manually, audited; never auto-dropped |
| Cross-service writes | a consumer never writes another service's data; it calls that service's internal API or emits a further event |
| Ordering | do not assume; use the id in the payload to fetch current state when needed |

---

## 5. Event catalog (canonical)

Full payload keys: spec §19.8. Summary by producer:

| Producer | Events |
|---|---|
| auth | `user.registered`, `user.verified`, `user.password.changed`, `user.suspended`, `user.profile.updated` |
| store | `store.created`, `store.updated`, `store.approved`, `store.rejected` |
| catalog | `product.created`, `product.updated`, `product.archived`, `stock.decremented`, `stock.restored` |
| order | `order.placed`, `order.status.changed`, `order.cancelled`, `order.delivered` |
| payment | `payment.succeeded`, `payment.failed`, `payment.refunded`, `subscription.paid` |
| payout | `payout.created`, `payout.paid`, `payout.cancelled` |
| promotion | `slide.submitted`, `slide.approved`, `slide.rejected`, `slide.expired` (P10, Q-93) |
| review | `review.created`, `review.replied`, `review.flagged`, `review.aggregate.updated` |
| pos | `pos.sale.completed`, `pos.refund.completed`, `pos.shift.closed` |
| support | `support.case.opened`, `support.message.added`, `support.case.resolved` |
| media | `media.ready` |
| notification | `notification.created` |
| any | `email.requested` |
| auth, catalog, store, payment, payout, promotion | `admin.action.performed` (P12-T13, Q-124): one per admin change, in the change's own transaction |

*(all `.v1`)*

**Seller intent (Q-26, Q-58).** `user.registered.v1` published by `POST /auth/register-seller` carries an additional `sellerIntent {storeId, slug, storeName, category, description}`; buyer registrations omit it. store-service must create the store with that `storeId` and may suffix `slug`. Upgrading an existing buyer publishes the event a second time for the same `userId` with role `SELLER`, so consumers upsert on `userId`. store-service does this since P3 (queue `store.seller-registered`): it creates the store with the given id and publishes `store.created.v1 {storeId, ownerId, name, slug}` in the same transaction. A person who already has a store keeps it unchanged. Sellers registered before the queue existed: [`../ops/store-migration.md`](../ops/store-migration.md) §3.

**Store ratings (Q-73, resolved 2026-12-22).** `review.aggregate.updated.v1` carries both the product aggregate (`rating`, `reviewCount`) and the store aggregate (`storeRating`, `storeReviewCount`), recomputed over `APPROVED` reviews. `store-service` consumes `review.aggregate.updated.v1` and updates `stores.rating` and `stores.review_count`.

**Consumption matrix (minimum required)**

| Consumer | Must react to |
|---|---|
| notification | `email.requested`; as built in P12 (Q-113): `order.placed`, `order.status.changed`, `order.delivered`, `order.cancelled`, `payment.succeeded`, `payment.failed`, `payment.refunded`, `review.replied`, `store.created`, `store.updated`, `store.approved`, `store.rejected`, `payout.created`, `payout.paid`, `subscription.paid`, `slide.approved`, `slide.rejected`, `support.case.opened`, `support.message.added`, `support.case.resolved`. The `user.*` events are not consumed: verification and reset mail come through `email.requested` |
| catalog | `review.aggregate.updated` (built in P2 behind `CATALOG_REVIEW_AGGREGATES_ENABLED`, off until P8 publishes it), `store.updated`, `media.ready`, `pos.refund.completed` (P11; consumer group `catalog.pos-refund-completed`) |
| store | `user.registered` (seller intent → create draft store), `subscription.paid` (built in S076, BUG-044: the paid plan and `periodEnd` become the store's plan and expiry unless an equal or later period is already recorded; consumer group `store.subscription-paid`), `review.aggregate.updated` |
| cart | `product.updated` |
| order | `payment.succeeded`, `payment.failed`, `payment.refunded` |
| payment | `order.placed`, `order.cancelled` (a slide payment is opened synchronously by promotion-service, not from `slide.approved`; see "Slide payment" below) |
| payout | `order.delivered`, `payment.refunded` |
| promotion | `payment.succeeded` (slide payments only; consumer group `promotion.payment-succeeded`) |
| analytics | as built in P12 (Q-117, Q-120): `order.placed`, `order.status.changed`, `order.cancelled`, `order.delivered`, `payment.succeeded`, `payment.failed`, `payment.refunded`, `store.created`, `store.updated`, `product.created`, `product.archived`, `stock.decremented`, `stock.restored`, `user.registered`, `user.suspended`, `pos.sale.completed`, `pos.refund.completed` (one queue and consumer group, `analytics.domain-events`); `review.*` and `product.updated` are not consumed |
| promotion | `payment.succeeded` |
| admin | `admin.action.performed` (P12-T13, Q-124; queue and consumer group `admin.audit`) |

cart-service's consumer is implemented in P4 behind `CART_PRODUCT_UPDATES_ENABLED=false`; the
catalog producer is not expected until P7. The `product.updated.v1` schema and cart receive operation
are already present in the AsyncAPI contract so the consumer is contract-tested before production
events exist.

---

## 6. The checkout saga (the highest-risk flow)

### 6.1 Sequence

```mermaid
sequenceDiagram
    autonumber
    participant B as Buyer
    participant G as Gateway
    participant O as order-service
    participant C as cart-service
    participant K as catalog-service
    participant P as payment-service

    B->>G: POST /api/orders (Idempotency-Key, items? or cart)
    G->>O: create order (idempotency guard)
    O->>O: validate, merge duplicate lines (BR-09), reject client totals (BR-05)
    alt items omitted
        O->>C: GET /internal/carts/{userId}
        C-->>O: lines
    end
    O->>K: POST /internal/stock/reserve {orderId, lines}
    K->>K: single transaction, conditional UPDATE per line (stock >= qty)
    alt reserved
        K-->>O: price/name/seller/store snapshots
        O->>O: persist order PENDING + items + delivery + history (local tx + outbox)
        O->>C: DELETE /internal/carts/{userId} (best effort, idempotent)
        alt COD
            O-->>B: 201 {order} (payment PENDING)
        else ABA_PAYWAY
            O->>P: POST /internal/payments (orderId, amount, idempotencyKey)
            P-->>O: tranId + qr payload
            O-->>B: 201 {order}; client polls status
        end
    else any line fails
        K-->>O: 409 INSUFFICIENT_STOCK {available, requested}
        O->>K: POST /internal/stock/release {orderId} (idempotent)
        O-->>B: 409 (no order persisted)
    end
```

### 6.2 Ordering decisions

- **Reserve before persist.** Stock is reserved first, so two buyers can never both buy the last unit (ORD-4). If persistence then fails, the release call compensates. If the process dies between reserve and persist, the release is re-driven by a recovery job keyed on `orderId` — which is why reserve/release are idempotent and keyed, not fire-and-forget.
- **Order is created once.** `Idempotency-Key` plus a saga/idempotency record makes a client retry return the same order, never a second one.
- **Cart clear is best effort.** A failed cart clear never fails the order (it is idempotent and retried).
- **Payment never advances fulfilment.** Paying sets `paymentStatus = PAID`; `orderStatus` moves only through the state machine (spec §20.5 note).

### 6.3 Compensation matrix

| Failure | Compensation | Verified by |
|---|---|---|
| A line cannot be reserved | release every previously reserved line; no order written | ORD-6 |
| Order persist fails after reserve | `POST /internal/stock/release` keyed by `orderId` | ORD-6 |
| Cart clear fails | log + retry; order stands | CART-8 path |
| Payment initiation fails | order stays `PENDING` with payment `FAILED`; retry or cancel allowed | PAY-1/PAY-2 |
| Webhook never arrives | polling settles via `check-transaction-2`; the expiry job asks PayWay too, settles what was paid, and only then cancels unpaid orders and releases stock (BUG-045) | PAY-3, plus the P6 expiry-job test |
| Order cancelled after payment | `payment-service` refunds; catalog releases stock; `refundStatus` becomes `PARTIAL`/`FULL` — **`orderStatus` is `CANCELLED`**, because there is no `REFUNDED` member in `OrderStatus` (§19.2) | ORD-9, PAY-4 |
| Duplicate webhook | unique `tran_id` + `processed_events` — settles once | PAY-4, PAY-5 |
| Saga worker killed mid-flight | recovery job reconciles reserve/persist/release by `orderId` | P5 chaos test |

**Rule:** every compensable action is idempotent and keyed by the aggregate id, so compensation can be retried any number of times with no double effect.

---

## 7. Payment settlement (money correctness)

```text
createIntent(order) → PayWay purchase (KHQR) → store attempt(tranId) → return QR + expiry
webhook OR browser poll  (trigger only, always answer 200)
        ↓
check-transaction-2 (authoritative)
        ↓ payment_status_code
        ├── 0 approved → settle(tranId) guarded by UNIQUE(tran_id) + status <> 'PAID'
        │                 → outbox payment.succeeded.v1 (once)
        │                 → order marks PAID; store extends plan; notification sends receipt
        ├── 2 pending  → keep PENDING (never cancel; expiry job handles timeouts)
        ├── 3/7        → FAILED
        └── 4          → REFUNDED
```

Non-negotiables:

- The **webhook is a trigger**, never a settlement (spec §19.7, §20.5). Settlement reads ABA's answer.
- Nothing expires before PayWay says it is unpaid. While PayWay cannot be asked, the payment stays `PENDING` (Q-137).
- A settlement that updates zero rows means "already settled" — not an error, and never a second event.
- `payment-service` is the source of truth for *money collected*; `order-service` for *fulfilment*. Neither infers the other.
- Refunds are separate records with their own provider reference, not edits of the original payment.
- Daily reconciliation compares settled transactions against the provider statement; a non-zero diff pages finance.

---

## 8. Payout accrual (event-driven ledger)

| Trigger | Effect |
|---|---|
| `order.delivered.v1` (consumer group `payout.order-delivered`) | Re-read the order from `GET /internal/orders/{id}` (settlement view: items with `sellerId`/`sellerUserId`, `paymentMethod`, `paymentStatus`, `channel`, `voided`, `refundStatus`, `refundedAmount`, `statusHistory`). If order-service fails, the handler throws: the platform retries and then dead-letters; nothing is accrued from a guess. If eligible (BR-22), write one `payable_ledger` row **per store**: `gross`, prorated `refunded`, `commission` (BR-19/20), signed `net` (BR-21), `available_at = deliveredAt + holdDays` (BR-23). `deliveredAt` is the latest `DELIVERED` history entry, else the event's `occurredAt`. |
| `payment.refunded.v1` (consumer group `payout.payment-refunded`) | Store the refund (`order_refunds`, one row per event; `amount` is that refund, not a total). Re-settle the order's unpaid lines with the summed refunds; a full refund sets them `REVERSED`. Lines already in a payout keep their figures; the refund applies if that payout is cancelled, and a refund after payment is logged, not clawed back (Q-80). |
| settings change | Unpaid lines (`PENDING`, `REVERSED`) are re-settled at the new rate and hold window, as legacy computed unpaid balances at the current settings. Lines in a payout never change (BR-28). |
| admin creates payout | Lock the store's ready `PENDING` lines `FOR UPDATE`; refuse if a payout is in progress; snapshot store name, rate, account and lines (BR-28); insert payout + lines (`ACTIVE`); lines → `IN_PAYOUT`; publish `payout.created.v1`. |
| payout paid | lines stay `ACTIVE`; ledger lines → `PAID`; publish `payout.paid.v1`. |
| payout cancelled | lines → `RELEASED`; ledger lines back to `PENDING` and re-settled (BR-25); publish `payout.cancelled.v1`. |

Guards: `UNIQUE (order_id, store_id)` on the ledger (Q-74); partial unique index `payout_lines(store_id, order_id) WHERE status='ACTIVE'` (Q-75); ready lines locked `FOR UPDATE` during creation. Together they make double payment structurally impossible even under a double click or a replayed event; two concurrent creates give one payout and one `409 PAYOUT_IN_PROGRESS` (`PayoutFlowIT`).

POS sales never produce ledger entries (BR-22). COD produces a **negative** net — the seller owes the commission. COD orders are `PAID` once delivered (order-service, BUG-040).

### Slide payment (P10, BR-47, Q-88)

| Step | Effect |
|---|---|
| seller calls `POST /api/promotions/slides/{id}/pay` | promotion-service checks the slide is `APPROVED` or `PAUSED` and still needs payment, then, **outside any transaction**, calls payment-service `POST /internal/payments/slides {slideId, sellerUserId, amount, title}`. payment-service keeps one intent per slide (`idempotencyKey = slide:<id>`, partial unique index on `payment_intents.promotion_slide_id`) and opens a PayWay purchase; the QR string and deeplink go back to the seller. promotion-service then stores `payment_id` on the slide. |
| PayWay callback / check settles the transaction | payment-service marks the intent `PAID` and publishes `payment.succeeded.v1` with `slideId` and **no** `orderId` (key `payment:<intentId>:succeeded`). order-service ignores events without `orderId`. |
| `payment.succeeded.v1` with `slideId` | promotion-service sets `isPaid=true` and `paidAt` once. An unknown slide, an already paid slide, or an amount below the slide's `totalPrice` changes nothing and is logged. |

`isPaid` is never set by the request itself in production. The legacy no-charge shortcut exists only as `SLIDE_PAYMENT_MODE=LEGACY_NO_CHARGE` for non-production use (Q-09, TD-017).

Slide events go through the outbox with aggregate `slide` and key `slide:<id>:<type>:<epochMillis>`. `slide.expired.v1` comes from the expiry job (every 5 minutes by default), which locks each due slide and re-checks it, so overlapping runs publish once.

### POS sale, KHQR and refund (P11, BR-22, Q-103, Q-104)

A POS sale is not a marketplace order: it never writes `orders`, never publishes `order.*` or `payment.*`, and no settlement consumer listens to `pos.*`, so it never reaches `payable_ledger` (BR-22).

| Step | Effect |
|---|---|
| cash sale | pos-service checks the products with catalog (`POST /internal/products/batch`), reserves the stock **outside any transaction** (`POST /internal/stock/reserve`, keyed by the new sale id), then in one transaction writes the sale, its lines, the drawer change and `pos.sale.completed.v1`. If the write fails, the reservation is released (compensation). |
| KHQR sale | the sale is written `PENDING` and **takes no stock** (POS-4). A Bakong KHQR is built by pos-service and recorded in payment-service; a PayWay one is opened by payment-service. |
| KHQR paid | on a status check that sees `PAID`, the dev-only simulation, or the cashier ringing up a Bakong KHQR, pos-service reserves the stock, then marks the sale `PAID`, adds it to the shift and publishes `pos.sale.completed.v1`. If the goods are gone the sale stays `PENDING` for a void. |
| void | the sale is voided and the drawer reversed in one transaction; a paid sale's stock is released after the commit (idempotent per sale id). |
| refund | one transaction writes the refund, its lines, the drawer change and `pos.refund.completed.v1`. catalog-service consumes it and puts the `returnToInventory` lines back in stock (stock up, sold count down, as legacy did). |
| shift close | the row is locked and its status re-checked; `pos.shift.closed.v1` is written with the counted cash. |

POS events use aggregate `pos-order` or `pos-shift` and keys `pos-order:<id>:completed`, `pos-refund:<id>:completed`, `pos-shift:<id>:closed`, so a retried write publishes once. analytics-service consumes `pos.sale.completed.v1` and `pos.refund.completed.v1` (P12); `pos.shift.closed.v1` has no consumer yet.

### Support cases (P12, Q-109, Q-110)

support-service looks the store up in store-service **before** its transaction (A-6); each write below is one transaction with its outbox row (A-14).

| Step | Effect |
|---|---|
| case opened (seller or buyer) | the case (number from `support_case_number_seq`) and its first message, the description; `support.case.opened.v1 {caseId, storeId, buyerId?, subject, priority}` |
| reply (seller, buyer or admin) | the case row is locked (`SELECT … FOR UPDATE`) and its status re-checked: a `CLOSED` case is `409 CASE_CLOSED`. The message is added, the status follows the writer's role, and `support.message.added.v1 {caseId, senderRole, preview}` is written. The opening message publishes no `message.added`. |
| admin status change | locked and checked against `SupportStatusPolicy`; the first move to `RESOLVED` or `CLOSED` writes `support.case.resolved.v1 {caseId, resolution?, resolvedBy}`. `RESOLVED → CLOSED` publishes nothing more; a reopen and a later settling publish again. |

Support events use aggregate `support-case` and keys `support-case:<id>:opened`, `support-message:<id>:added`, `support-case:<id>:resolved:<resolvedAt ms>`. notification-service consumes all three (below), reading the case's store and buyer from `support.case.opened.v1` (Q-110, Q-113). The dispute-to-refund saga waits for a specified dispute endpoint (Q-10, Q-111).

### Notifications (P12, Q-112, Q-113, Q-114)

notification-service binds one queue, `notification.domain-events` (with its DLQ), to the 20 event types of `NotificationRules.HANDLED`; `email.requested.v1` keeps its own queue. Each delivery is claimed in `processed_events` (group `notification.domain-events`) in the same transaction as its effects, so a redelivered event changes nothing (NOTIF-2).

| Step | Effect |
|---|---|
| consumer transaction | remembers the facts later events need (`order.placed` → buyer and number; `store.created`/`store.updated` → owner; `support.case.opened` → store and buyer); computes the intents; for a recipient known locally writes the `notifications` row (unique per event and user) and `notification.created.v1 {notificationId, userId, type, title}` (aggregate `notification`, key `notification:<id>:created`); queues a `notification_dispatches` row for each email and for each store owner not yet known. No remote call (A-6). |
| after commit | the new notification is pushed to the user's SSE streams on this instance. |
| dispatcher (every 5 s, `SKIP LOCKED`, 5-minute lease) | resolves an unknown owner through store-service and caches it; writes the held in-app row in its own transaction; fetches name and address from auth-service; renders and sends the template and writes `email_logs` (`sent` or `failed`); marks the row `DONE`. A failure retries after 30 s, doubling to 30 min; the fifth failure, or an unknown store, user, address or template, closes it `FAILED` with `last_error` (the dead letter). The in-app row is never undone by an email failure (NOTIF-4). |
| stream heartbeat (25 s) | each open stream first receives what was written since its last event (rows written by another instance), then a comment line (Q-114). |

A malformed event (a required field missing) is refused by the consumer and goes to the DLQ like any poison message (§4).

### Analytics (P12, Q-117, Q-118)

analytics-service binds one queue, `analytics.domain-events` (with its DLQ), to the 17 event types of `AnalyticsIntake.HANDLED`. Each delivery is claimed in `processed_events` (group `analytics.domain-events`) in the same transaction as its effects (ANA-2).

| Step | Effect |
|---|---|
| consumer transaction | an `order.*` or `payment.*` event with an `orderId` marks the order in `analytics_order_refresh` (version bumped, due now); store, product, stock and user events upsert `dim_store`, `dim_product` and `fact_users`; a POS sale writes its facts (channel `POS`, status `COMPLETED`) and a POS refund adds to the lines' `refunded`, and both rebuild the touched rollups. No remote call (A-6). |
| refresh worker (every 5 s, `SKIP LOCKED`, 2-minute lease) | reads `GET /internal/orders/{id}` with no transaction open, then in one transaction upserts one fact per line on `order_line_id` (status, refund share, delivery time), rebuilds `daily_rollups` for each touched store and market day, and drops the mark if no newer one arrived. A failure retries after 30 s, doubling to 30 min; a 404 drops the mark. |
| report worker (every 5 s, `SKIP LOCKED`) | builds one pending export, stores it in `report_files` and marks it `DONE` in one transaction, or marks it `FAILED` (Q-121). |

The facts are the order as order-service holds it at refresh time, so events arriving out of order or twice converge on the same rows (ANA-2, ANA-3). A malformed event goes to the DLQ (§4).

### Admin audit (P12-T13, Q-124)

§21.5 asks for the `admin_audit_log` row "in the same transaction" as the admin's change, but the change happens in the owning service's database. The owner therefore appends `admin.action.performed.v1 {actorUserId, action, entityType, entityId, before, after, reason, ip, userAgent}` to its outbox in the command's transaction: the change and its audit record commit or roll back together, and the row in admin-service follows at least once.

| Step | Effect |
|---|---|
| owner transaction | auth user status, catalog product status/unpublish, store application review, every `payout_audit` and `promotion_audit` row, payment plan prices: the change, the local audit row where one exists, and the event. A repeat that changes nothing publishes nothing. |
| admin listener, before any transaction | reads the actor's email from auth `GET /internal/users/{id}` (cached 10 min; unknown account → `(unknown)`); auth down throws, so the message is retried and then dead-lettered (§4). |
| admin consumer transaction | claim in `processed_events` (group `admin.audit`) and `INSERT … ON CONFLICT (id) DO NOTHING` with the event id as the row id and the event time as `created_at`; an IP that is not an address literal is stored as null. Malformed data is dead-lettered without retry. |

---

## 9. Consistency expectations by data type

| Data | Consistency | Staleness tolerated | Consequence for the UI |
|---|---|---|---|
| Price and stock at checkout | **strong** (synchronous read + conditional update) | 0 | correctness of money |
| Product detail stock | strong (read from catalog) | seconds | "in stock" can be momentarily optimistic |
| Product list ratings | eventual | seconds–minutes | documented; never fails the page |
| Search index | eventual | seconds | a new product may lag; detail page still resolves |
| Notifications, email | eventual | minutes | retry + DLQ |
| Seller analytics / admin dashboards | eventual | minutes–hours (rollups) | dashboards show `degraded: []` when a source is down |
| Payout balances | eventual after delivery | hold window by design | balances derive from the ledger, never a cached total |

Platform rule: **fail closed on money, fail open on enrichment** (P-5). A stale rating is acceptable; a stale price is not.

---

## 10. Testing the asynchronous paths

| Test | Asserts |
|---|---|
| Outbox relay | a state change and its event row commit atomically; relay publishes exactly once; killing the relay mid-batch produces no duplicates and no gaps |
| Consumer idempotency | the same message delivered twice changes state once (NOTIF-2, ANA-2, PAY-4) |
| Unknown type | consumer logs and skips, does not crash |
| DLQ | a poison message lands in `dlq.<queue>` with its reason and is replayable |
| Saga happy path | placed → reserved → intent → settled → cart cleared |
| Saga compensation | reservation failure releases previous lines; payment failure releases stock; cancel-after-pay refunds |
| Chaos | stopping `payment-service` / `catalog-service` opens the breaker, fails fast with `503`, leaves no partial state |
| Replay | replaying a day of events into a fresh read model matches the live model |

These are slow and inherently flaky; run them nightly and on any change to saga or consumer code (see [`../quality/TEST_STRATEGY.md`](../quality/TEST_STRATEGY.md) §6).

---

## 11. Anti-patterns (each has caused a real incident)

| Anti-pattern | Why it fails | Correct approach |
|---|---|---|
| Publishing to the broker inside the business transaction | rollback leaves a phantom event; crash loses a committed one | outbox in the same transaction |
| Consumer without dedupe | redelivery double-decrements stock or double-sends email | `processed_events` claim |
| "Exactly once delivery" assumptions | the broker guarantees at-least-once | at-least-once + idempotent consumer |
| Settling from the webhook body | spoofable, may be replayed, may be stale | verify, then `check-transaction-2` |
| Cross-service write from a consumer | boundary violation, split-brain ownership | call the owning service's internal API or emit a further event |
| Event carrying a full aggregate snapshot | consumers silently depend on stale copies | ids plus minimal facts |
| Relying on global ordering | parts arrive out of order between aggregates | per-aggregate ordering + fetch current state |
| Synchronous fan-out to build a page | latency and cascading failure | BFF composition with timeouts and `degraded[]` |
| Retrying a non-idempotent request automatically at the gateway | duplicate orders | retry only idempotent GETs |

---

## 12. Platform implementation (`platform-messaging`, P0-T6)

| Concern | Implementation |
|---|---|
| Tables | `outbox_events`, `idempotency_keys`, `processed_events(consumer_group, event_id)`, shipped as platform `V1` (`db/platform`); see DATA_MODEL §4 and Q-31 |
| Envelope | `EventEnvelope` record, Appendix A field order. `EventJson`: ISO-8601 UTC `time`, `BigDecimal` as string, unknown fields ignored. `version` must equal the `.vN` suffix |
| Row ↔ envelope | `event_type`/`event_version`/`payload`/`occurred_at` map directly; `subject` = `aggregate_type/aggregate_id`; `source`, `traceparent`, `idempotencyKey` live in `headers` |
| Append | `Outbox.append(OutboxMessage)`: JDBC insert in the caller's transaction (works with JPA). Refused outside a transaction (A-14). `source` = `spring.application.name` (required) |
| Relay | `OutboxRelay`: 100 rows per transaction, `FOR UPDATE SKIP LOCKED`, oldest first. Sent on one channel with **correlated publisher confirms** (5 s), persistent, routing key = type, AMQP `traceparent` header. Confirmed → `published_at`; failed → `attempts++`, `last_error` (payload-free). Scheduler: 500 ms idle, immediate while draining, exponential backoff to 30 s on failure, hourly retention (7 d published outbox, 30 d `processed_events`). Requires `spring.rabbitmq.publisher-confirm-type=correlated` (startup fails otherwise) |
| Delivery | at-least-once: a crash after send but before commit republishes the batch with the **same** event ids, absorbed by consumer dedupe (proven by `OutboxRelayIT`). Concurrent relays never publish the same row; per-aggregate order is best-effort across instances (consumers never assume order, §4) |
| Consumer | `IdempotentEventConsumer.consume(Message)`: unreadable → `MalformedEventException`; unknown type → INFO + ack; else claim + `handle` in one local transaction |
| Ack / retry / DLQ | Platform `rabbitListenerContainerFactory`: container acks only after the listener returns, i.e. after commit (Q-32). 5 attempts, backoff 0.5→4 s; malformed messages skip retry. Then republished to `kc.dlx` → `dlq.<queue>` with `x-exception-type`, `x-original-queue`, `x-failed-at` (exception type only, A-16). The queue's own DLX args are the fallback |
| Topology | `kc.events` and `kc.dlx` declared by the platform; `EventTopology.consumerQueue("<service>.<purpose>", keys…)` declares queue + `dlq.<queue>` + bindings |
| Tracing | `traceparent` captured at append from Micrometer Tracing when present (`platform-observability`), else omitted |
| Metrics | `OutboxBacklogMetrics` binds `OutboxRelay.pendingCount()` to `outbox_unpublished_total{service}` for Micrometer; alert definition remains in P0-T15. The contract checks are in §13 |

---

## 13. Event contract tests

`contracts/asyncapi/khmercraft-events.yaml` holds the envelope, one payload schema per event, examples, and which service sends or receives each event (`x-service`). `EventContract` in `platform-test` reads it.

| Side | What the test proves |
|---|---|
| Producer | Run every flow that publishes, read the messages back from RabbitMQ, and expect no `violations(...)`. `typesNamedIn(src/main/java)` must equal `typesSentBy("<service>")`, so a new event type fails the build until it is documented. Example: `EventContractIT` in auth-service |
| Consumer | Handle every documented example of each event it receives. Example: `EmailRequestedConsumerIT.everyDocumentedExampleIsDelivered` |
| Document | `EventContractTest`: every event has an example that matches its schema; wrong events are rejected. CI also runs the AsyncAPI validator (`scripts/ci/verify-contracts.sh`) |

The published schemas are open: consumers ignore unknown fields, so adding an optional field is not a breaking change. The producer check is stricter and rejects a field the document does not list, so the field and its documentation land together.

**To add an event:** add the payload schema, the message with an example, and the `send`/`receive` entries; then extend the producer and consumer tests. An optional value that the producer writes as `null` must be typed `[string, 'null']`.

**Not covered:** CI does not compare the document with its previous version, so a breaking edit made to the code and the document together is caught only in review. Events of phases P2–P12 are added when their producer is built (A-4).

---

*Event names, payload keys and envelope are the contract (spec §19.8 + Appendix A). A change here requires an ADR, an AsyncAPI update and a phase note.*
