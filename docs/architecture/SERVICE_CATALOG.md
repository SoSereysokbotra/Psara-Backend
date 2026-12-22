# Service Catalog

> **Status:** ACTIVE · **Owner:** Architecture · **Last reviewed:** P0 planning
> **Source:** spec §3.3, §5, §20.15, §22.1 · Normative on conflict: spec §19–§23
> **Rule:** this table is the authority on *who owns what*. If code contradicts it, the code is wrong until an ADR says otherwise.

---

## 1. How to use this document

Find your service row, read its section. Each section states responsibility, owned tables, endpoints, internal contracts, events, invariants and the delivering phase. A service must not implement an endpoint owned by another service — the gateway routes by prefix, so a wrong implementation is invisible until cutover and then becomes a routing bug.

---

## 2. Master table

| # | Service | Bounded context | Owns (tables) | Public prefix | Phase |
|---:|---|---|---|---|---|
| 1 | `api-gateway` | Edge | — (route config, Redis keys) | all | P0 |
| 2 | `discovery-server` | Platform | — | — | P0 |
| 3 | `config-server` | Platform | — | — | P0 |
| 4 | `auth-service` | Identity & access | `users`, `refresh_tokens`, `password_reset_tokens`, `email_verification_codes`, `oauth_accounts`, `user_addresses`, `wishlist_items` | `/auth`, `/api/auth`, `/api/addresses`, `/api/wishlist` | P1 |
| 5 | `catalog-service` | Catalog & inventory | `products`, `product_images`, `product_variants`, `categories`, `inventory_reservations`* | `/api/products`, `/api/categories`, `/api/admin/products`, `/api/admin/categories` | P2 read · P7 write |
| 6 | `store-service` | Seller & storefront | `stores`, `seller_applications`, `store_categories`, `store_subcategories`, `store_collections`, `store_collection_products`, `warehouses`, `store_settings`, `store_hours` (`store_followers`▲ — not created in v1, Q-07) | `/api/sellers/stores`, `/api/sellers/my-stores`, `/api/sellers/apply`, `/api/store-categories`, `/api/store-collections`, `/api/warehouses` | P3 read · P7 write |
| 7 | `cart-service` | Cart | `carts`, `cart_items` | `/api/cart` | P4 |
| 8 | `order-service` | Ordering | `orders`, `order_items`, `delivery_info`, `order_status_history`, `order_sagas`*, `processed_events` | `/api/orders`, `/api/sellers/my-stores/*/orders`, `/api/sellers/my-stores/*/customers`, `/api/admin/orders` | P5 |
| 9 | `payment-service` | Payments & billing | `payment_intents`, `payment_attempts`, `payway_transactions`, `refunds`, `subscription_payments`, `plan_prices`, `pos_khqr_transactions` | `/api/payments`, `/api/subscriptions` | P6 |
| 10 | `media-service` | Media | `media_assets`, `media_variants`, `upload_sessions` | `/api/media` | P7 |
| 11 | `review-service` | Reviews | `reviews`, `review_images`, `review_replies`▲, `review_flags`▲ | `/api/reviews`, `/api/products/*/reviews`, `/api/sellers/my-stores/*/reviews` | P8 |
| 12 | `payout-service` | Settlement | `payout_accounts`, `platform_settings`, `payable_ledger`, `seller_payouts`, `payout_lines` | `/api/payouts` | P9 |
| 13 | `promotion-service` | Advertising & discounts | `promotion_campaigns`, `promotion_slides`, `discounts` | `/api/promotions`, `/api/sellers/my-stores/*/promotions` | P10 |
| 14 | `pos-service` | In-store POS | `pos_registers`, `pos_shifts`, `pos_cash_movements`, `pos_orders`, `pos_order_lines`, `pos_refunds`, `pos_refund_lines`, `pos_khqr_settings` | `/api/sellers/my-stores/*/pos` | P11 |
| 15 | `support-service` | Support & disputes | `support_cases`, `support_messages`, `disputes`▲, `dispute_notes`▲ | `/api/sellers/my-stores/*/support-cases`, `/api/support-cases`, `/api/admin/support-cases` | P12 |
| 16 | `notification-service` | Notifications | `notifications`, `email_templates`, `email_logs`, `notification_preferences`▲ | `/api/notifications` | P1 templates · P12 in-app |
| 17 | `analytics-service` | Reporting read models | `fact_sales`, `fact_users`▲, `dim_store`, `dim_product`, `daily_rollups`, `report_jobs` | `/api/seller/dashboard`, `/api/sellers/my-stores/*/analytics`, `/api/v1/admin/analytics`, `/api/admin/reports` | P12 |
| 18 | `admin-service` | Back-office BFF + audit | `admin_audit_log`, `admin_read_models`▲, `platform_content`▲ | `/api/admin/*` | P12 |
| 19 | `share-service` | Public previews | — (read-only) | `/api/share` | P12 |

`*` optional in v1 (spec §21.9). `▲` guided in the spec — confirm exact columns in the phase before writing DDL.
Every service also owns `outbox_events`, `idempotency_keys` (where it accepts keys) and `processed_events` (where it consumes) — spec §21.2.

---

## 3. Service specifications

### 3.1 `api-gateway` — edge

**Responsibility:** single public entry; routing and rewriting; CORS; Redis rate limits; JWT pre-validation and trusted-header injection; correlation id; request size limits; aggregated OpenAPI (non-production).

**Must:** route by longest prefix with the explicit sub-path rewrites of spec §20.15 (`/api/sellers/my-stores/{id}/orders|customers|reviews|pos|support-cases|finance|analytics` go to their owning service, not `store-service`); reject `/internal/**`; retry only idempotent GETs; degrade non-critical reads through per-route circuit breakers; strip client-supplied `X-User-*` headers before injecting its own.

**Must not:** contain business logic, touch a database, or cache money/stock.

**Phase:** P0 skeleton, P13 final rewrite table + contract tests.

---

### 3.2 `auth-service` — identity and access

**Responsibility:** registration (buyer/seller), login with `expectedRole`, refresh rotation with reuse detection, logout, email verification, password reset/change, `/me`, profile, address book, wishlist, Google/Telegram OAuth, admin user status.

**Registration split (Q-26):** `POST /auth/register-seller` creates the `SELLER` user and starts the session in auth-service, then emits `user.registered.v1` with a seller intent. `store-service` consumes it and creates the draft store from P3 onward. auth-service never writes store rows (A-5); in P1 the response carries the store intent (id assigned by auth-service, slug provisional, Q-58), and `AUTH-12`'s store assertion is re-verified once store-service exists.

**Owns:** `users`, `refresh_tokens`, `password_reset_tokens`, `email_verification_codes`, `oauth_accounts`, `user_addresses`, `wishlist_items`.

**Endpoints:** spec §20.1 (15, on both `/auth` and `/api/auth`), §20.16 (profile PATCH, addresses, wishlist), §20.13 (`GET /api/admin/users`, `PATCH /api/admin/users/{id}/status`).
**Internal:** `GET /internal/users/{id}` (built S074: `{id,name,email,phone,role,status}`, service token only; used by notification-service), `POST /internal/users/batch` (built S077), and `POST /internal/users/{id}/seller-onboarding` (S080, BUG-043, Q-126: store-service only; checks the account is active and verified, promotes a BUYER to SELLER when asked and answers `{roleChanged, setCookies}` with a new session).

**Publishes:** `user.registered.v1`, `user.verified.v1`, `user.password.changed.v1`, `user.suspended.v1`, `user.profile.updated.v1`. **Consumes:** none required.

**Invariants:** BR-50…BR-56 — email normalised/unique, password policy, lockout 5/15, `token_version` bump on password change/reset/suspension, hashed 6-digit codes (10 min, 5 attempts), single-use reset tokens, 404 for foreign resources.

**Phase:** P1.

---

### 3.3 `catalog-service` — catalog and inventory

**Responsibility:** products, images metadata, variants, marketplace taxonomy, search/filter/sort, seller product CRUD, stock reserve/release, admin product moderation and category management.

**Owns:** `products`, `product_images`, `product_variants`, `categories`, optional `inventory_reservations`.

**Endpoints:** spec §20.2 (list, mine, detail, image, create, patch, delete, categories; the sellers directory belongs to store-service, Q-15), §20.16 admin categories.
**Internal:** `POST /internal/products/batch` and `GET /internal/sellers` (products and units sold per store, for the seller directory; both since P3), `POST /internal/stock/reserve`, `POST /internal/stock/release`, `GET /internal/products/{id}`.

**Publishes:** `product.created.v1`, `product.updated.v1`, `product.archived.v1`, `stock.decremented.v1`, `stock.restored.v1`.
**Consumes:** `review.aggregate.updated.v1`, `store.updated.v1`, `media.ready.v1`, `pos.refund.completed.v1` (puts `returnToInventory` lines back in stock, P11, Q-104).

**Invariants:** BR-08…BR-12 (single conditional stock update), BR-38…BR-45 (paging caps 12/60, closed sort whitelist, escaped regex search, slug rules, server-derived seller fields), BR-57 (archive blocked by open orders).

**Watch:** CAT-4 (search input treated literally) and CAT-10 (no base64, `image` is URL or null) are the two most common failures.

**Phase:** P2 read, P7 write + stock + media integration.

---

### 3.4 `store-service` — seller and storefront

**Responsibility:** seller applications, stores, storefront profile and appearance, store categories/subcategories, collections, warehouses, store hours, public directory, plan display (not payment).

**Owns:** `stores`, `seller_applications`, `store_categories`, `store_subcategories`, `store_collections`, `store_collection_products`, `warehouses`, `store_settings`, `store_hours`. `store_followers` is not created in v1 (Q-07).

**Endpoints:** spec §20.7 (directory, detail, my-stores, create, profile, apply/queue), §20.8 (categories, collections, warehouses).
**Internal:** `GET /internal/stores/{id}`, `GET /internal/stores/by-owner/{userId}`. **Calls:** auth-service `POST /internal/users/{id}/seller-onboarding` when a store is created, before its transaction (A-6, BUG-043, Q-126); catalog-service, for the products of a collection and the sales numbers of `GET /api/sellers` (ISS-020).

**Publishes:** `store.created.v1`, `store.updated.v1`, `store.approved.v1`, `store.rejected.v1`.
**Consumes:** `user.registered.v1` (seller intent → create the draft store; this is how `POST /auth/register-seller` produces a store without auth-service writing store data — Q-26; a person who has a store keeps it), `subscription.paid.v1`, `review.aggregate.updated.v1`.

**Invariants:** one store per user; slug collision suffixing; `effectivePlan` computed at read time (BR-31); ownership → 404; creating a store never grants a paid plan (`subscriptionPlan` persisted `STARTER`, requested plan echoed as `pendingPlan`); exactly one default warehouse (partial unique index).

**Phase:** P3 read, P7 write.

---

### 3.5 `cart-service` — cart

**Responsibility:** one server cart per user, add/update/remove/clear, totals computed server-side on every read.

**Owns:** `carts`, `cart_items` — **no price column** (BR-02).

**Endpoints:** spec §20.3 (5). **Internal:** `GET /internal/carts/{userId}`, `DELETE /internal/carts/{userId}` (idempotent).

**Publishes:** none required. **Consumes:** `product.updated.v1` (stale line invalidation).

**Invariants:** BR-02…BR-04, BR-13 — price always from catalog, deleted products silently dropped, stock validated on the merged quantity, flat delivery fee 3.50 / free ≥ 50.

**Phase:** P4.

---

### 3.6 `order-service` — ordering

**Responsibility:** order aggregate, checkout orchestration, lifecycle state machine, buyer/seller/admin views, customer aggregation, delivery snapshot, status history, stock compensation.

**Owns:** `orders`, `order_items`, `delivery_info`, `order_status_history`, `order_sagas` (optional), `processed_events`.

**Endpoints:** spec §20.4 (5), §20.7 seller orders/customers, §20.13 admin orders.
**Internal:** `GET /internal/orders/{id}` (also carries `lines[]` with line id, product, name, store, unit price, quantity and subtotal for analytics, S075), `POST /internal/orders/{id}/mark-paid`, `POST /internal/orders/{id}/refund` (`{amount?}` is that refund's own amount, added to `refundedAmount` up to the order total; no amount refunds the rest, BUG-041; no caller yet, and unlike the `payment.refunded.v1` consumer it has no de-duplication), `GET /internal/orders/open-for-product/{productId}`.

**Publishes:** `order.placed.v1`, `order.status.changed.v1`, `order.cancelled.v1`, `order.delivered.v1`.
**Consumes:** `payment.succeeded.v1`, `payment.failed.v1`, `payment.refunded.v1`.

**Invariants:** BR-05…BR-18, BR-57; state machine §19.4; totals recomputed from the database (BR-05 rejects client totals); order number `KC-YYMMDD-XXXXXX` (BR-07); cross-tenant read → 404 (BR-17); cancel restores stock exactly once (BR-11).

**Risk:** highest-risk service. Its saga and compensation matrix live in [`EVENT_AND_SAGA_DESIGN.md`](EVENT_AND_SAGA_DESIGN.md) §6.

**Phase:** P5.

---

### 3.7 `payment-service` — payments and billing

**Responsibility:** ABA PayWay (KHQR) integration, intents/attempts, status polling, webhook, settlement, refunds, subscription payments, plan catalogue, POS KHQR.

**Owns:** `payment_intents`, `payment_attempts`, `payway_transactions`, `refunds`, `subscription_payments`, `plan_prices`, `pos_khqr_transactions`.

**Endpoints:** spec §20.5 (8), §20.16 `GET /api/subscriptions/plans`, §20.13 subscription-payments admin view.
**Internal:** `POST /internal/payments`, `POST /internal/payments/slides` (P10), and for pos-service `POST /internal/payments/pos-khqr`, `GET /internal/payments/pos-khqr/{tranId}?storeId=`, `POST /internal/payments/pos-khqr/{tranId}/confirm` (P11, Q-103). A POS KHQR publishes no event: pos-service owns the sale.

**Publishes:** `payment.succeeded.v1`, `payment.failed.v1`, `payment.refunded.v1`, `subscription.paid.v1`.
**Consumes:** `order.placed.v1`, `order.cancelled.v1`, `slide.approved.v1`.

**Invariants:** BR-29…BR-33 (server-side prices, read-time entitlement, renewal from `max(now, expiresAt)`), spec §19.7 (KHQR-only, exact hash field order, `tran_id` ≤ 20 chars, USD only, 30-minute lifetime, settle **only** from `check-transaction-2`, idempotent by `tran_id`).

**Hard rule:** the webhook is a trigger, never a settlement, and always answers `200`.

**Phase:** P6.

---

### 3.8 `media-service` — media

**Responsibility:** presigned uploads, validation, variant generation (`thumb`, `card`, `full`), CDN URLs, guarded deletion, legacy data-URI import during migration.

**Owns:** `media_assets`, `media_variants`, `upload_sessions`.

**Endpoints:** spec §20.16 (presign, complete, get, delete).
**Internal:** `GET /internal/media/{id}`, `POST /internal/media/from-data-uri` `{ownerUserId, dataUri, kind?}` (legacy migrations, and payout and promotion files sent as data URLs; `kind` `IMAGE` by default takes JPEG, PNG and WebP, `DOCUMENT` also takes PDF and is sent by payout-service for receipts only, BUG-042; another kind is `422`).

**Publishes:** `media.ready.v1`. **Consumes:** none.

**Invariants:** images ≤ 5 MB, JPEG/PNG/WebP only, SVG rejected, EXIF stripped, max width 640 / thumb 220 / quality ~70; a product may reference a media id only when `status = READY`; no base64 is ever stored or returned.

**Phase:** P7.

---

### 3.9 `review-service` — reviews

**Responsibility:** verified-purchase reviews, product review lists with rating breakdown, seller replies and flags, moderation, aggregate recomputation.

**Owns:** `reviews`, `review_images`. The `review_replies` and `review_flags` tables are **not created in v1**; a single `seller_response` column carries the seller reply and `is_flagged` carries the flag (Q-06).

**Endpoints:** spec §20.6 (create, product list, seller list, reply, flag).

**Publishes:** `review.created.v1`, `review.replied.v1`, `review.flagged.v1`, `review.aggregate.updated.v1`. **Consumes:** `order.delivered.v1`.

**Invariants:** BR-34…BR-37 — eligibility (owned order, delivered, product present), unique `(buyer_id, order_id, product_id)`, `verifiedPurchase` server-derived, aggregates recomputed from approved reviews rounded to 1 decimal, public lists expose approved only plus `ratingBreakdown`.

**Phase:** P8.

---

### 3.10 `payout-service` — settlement

**Responsibility:** payout accounts, commission settings, payable ledger, payout create/approve/mark-paid/cancel, balances, run-due batch.

**Owns:** `payout_accounts`, `platform_settings`, `payable_ledger`, `seller_payouts`, `payout_lines`.

**Endpoints:** spec §20.12 (13), seller finance view.

**Publishes:** `payout.created.v1`, `payout.paid.v1`, `payout.cancelled.v1`.
**Consumes:** `order.delivered.v1` (accrual), `payment.refunded.v1` (reversal).

**Invariants:** BR-19…BR-28 — signed net (COD is negative), hold window (`delivered_at + holdDays`), POS excluded, no order in two active payouts (partial unique index on `payout_lines(order_id) WHERE status='ACTIVE'`), cancel releases lines, commission snapshot per line, masked account numbers.

**Phase:** P9.

---

### 3.11 `promotion-service` — advertising and discounts

**Responsibility:** homepage campaigns, hero/brand-ad slides, seller slide applications, admin review/reorder/status, slide payment settlement, seller discount codes.

**Owns:** `promotion_campaigns`, `promotion_slides`, `discounts`.

**Endpoints:** spec §20.9 (17 endpoints incl. seller discounts).

**Publishes:** `slide.submitted.v1`, `slide.approved.v1`, `slide.rejected.v1`, `slide.expired.v1` (Q-93). **Consumes:** `payment.succeeded.v1` (events with `slideId`).

**Calls:** store-service `GET /internal/stores/{id}` (ownership, name/slug snapshot), payment-service `POST /internal/payments/slides` (slide payment intent, outside any transaction), media-service `POST /internal/media/from-data-uri` (uploaded images). Port 8091 locally.

**Invariants:** BR-46…BR-49 — pricing formula, live-selection rule, approved/rejected slides not editable, `HERO` has no fallback while `BRAND_ADS` falls back to curated defaults, `targetUrl` must be a same-site path.

**Trap:** legacy `isPaid` means *no payment required*, not *has been paid* — do not invert it (BR-47).

**Phase:** P10.

---

### 3.12 `pos-service` — in-store POS

**Responsibility:** registers, shifts, cash drawer movements, POS sales, refunds, voids, shift reports, KHQR generation and polling.

**Owns:** `pos_registers`, `pos_shifts`, `pos_cash_movements`, `pos_orders`, `pos_order_lines`, `pos_refunds`, `pos_refund_lines`, `pos_khqr_settings` (the store's Bakong account, moved from the legacy store document, Q-103).

**Endpoints:** spec §20.10 (17 endpoints, all store-scoped), each also under `/api/v1/sellers/my-stores/{storeId}/pos` (C-1). `POST /pos/khqr/simulate/{tranId}` exists only in the `dev` profile (POS-12).

**Publishes:** `pos.sale.completed.v1`, `pos.refund.completed.v1`, `pos.shift.closed.v1`. **Consumes:** none required.

**Calls:** store-service `GET /internal/stores/{id}` (ownership, store name), catalog-service `POST /internal/products/batch` (price, status, stock), `POST /internal/stock/reserve` and `/release` (keyed by the sale id, outside any transaction, compensated on failure), payment-service `/internal/payments/pos-khqr` (KHQR transactions, Q-103). Port 8092 locally.

**Invariants:** one open shift per register (partial unique index), `expectedCash = startingCash + cashSales + cashIn − cashOut − refundsTotal`, void restores stock, refund unique per order, POS sales numbered `KC-POS-…` and **excluded from marketplace settlement** (BR-22), online-only (D15). A KHQR sale takes stock only when paid (POS-4).

**Phase:** P11.

---

### 3.13 `support-service` — support and disputes

**Responsibility:** seller/buyer cases, threaded messages, admin queue, status machine, dispute workflow with optional refund linkage.

**Owns:** `support_cases`, `support_messages`; `disputes` and `dispute_notes` when a dispute endpoint is specified (not created in P12, Q-10).

**Endpoints:** spec §20.11 (3 seller paths) plus the new buyer/admin endpoints (feature 67): `GET|POST /api/sellers/my-stores/{storeId}/support-cases`, `POST …/{caseId}/reply`, `POST /api/support-cases` (buyer), `GET /api/admin/support-cases`, `PATCH /api/admin/support-cases/{id}`, and `POST /api/admin/support-cases/{id}/reply` (§5.11, Q-109); each also under `/api/v1` (C-1). The legacy seller list stays a bare array and the legacy reply answers `200`; v1 lists are pages and the v1 reply answers `201` (Q-107).

**Publishes:** `support.case.opened.v1`, `support.message.added.v1`, `support.case.resolved.v1`. **Consumes:** none yet.

**Calls:** store-service `GET /internal/stores/{id}` (ownership of the seller routes; the owner of a buyer's case), before any transaction (A-6). Port 8093 locally.

**Invariants:** case numbers `CASE-YYYY-NNNN` from one sequence (Q-111); `OPEN → IN_PROGRESS → WAITING_FOR_SELLER → RESOLVED/CLOSED` with the side moves of Q-109 (nothing leaves `CLOSED`; a reply to it is `409 CASE_CLOSED`); replies append with the author's role; a foreign store `404 STORE_NOT_FOUND`, a foreign or unknown case `404 NOT_FOUND`; a resolution may trigger a refund **through a saga**, never a direct write (not built: no dispute endpoint yet, Q-10).

**Phase:** P12.

---

### 3.14 `notification-service` — notifications

**Responsibility:** transactional email (Thymeleaf, 14 template codes, spec §21.7), in-app notifications, SSE stream, delivery logs, and per-category preferences that skip email or in-app (Q-115); verification and password-reset email ignore them.

**Owns:** `notifications`, `email_templates`, `email_logs`, `notification_dispatches` (the email and recipient-lookup queue, Q-112) and three local lookups filled from events: `notification_store_owners`, `notification_orders`, `notification_support_cases`; and `notification_preferences` (Q-115).

**Endpoints:** spec §20.16, each on `/api/notifications` and `/api/v1/notifications` with the same shape (Q-116): `GET` (paged list, `unreadOnly`), `PATCH /{id}/read`, `POST /read-all`, `GET /stream` (SSE, Q-114), `GET|PUT /preferences` (not in §20.16, Q-115); and the legacy seller feed `GET /api/sellers/my-stores/{storeId}/notifications` (+ `/api/v1`). Every route needs a signed-in caller and shows only their own notifications (A-7).
**Internal:** none built (`POST /internal/emails` and `POST /internal/notifications` have no caller yet; email is requested by events).

**Publishes:** `notification.created.v1`. **Consumes:** `email.requested.v1` (queue `notification.email-requested`) and 20 domain event types (queue `notification.domain-events`, rules in Q-113): `order.*`, `payment.*`, `review.replied`, `store.created/updated/approved/rejected`, `payout.created/paid`, `subscription.paid`, `slide.approved/rejected`, `support.*`.

**Calls:** auth-service `GET /internal/users/{id}` (name and address for an email) and store-service `GET /internal/stores/{id}` (an owner not yet known), only from the dispatcher, never in the consumer transaction (A-6). Port 8083 locally.

**Invariants:** one notification per event and user (unique `(source_event_id, user_id)`, NOTIF-2); one email per event and recipient; read marks are idempotent and keep the first `readAt` (NOTIF-3); an email failure never blocks or undoes the in-app row, is logged in `email_logs`, retried with back-off and closed `FAILED` after 5 attempts (NOTIF-4, Q-112); the producing transaction is never blocked.

**Phase:** P1 (verification/reset templates), P12 (in-app, SSE and the other 12 templates).

---

### 3.15 `analytics-service` — reporting

**Responsibility:** event-fed facts, seller analytics, the seller dashboard, the admin overview, daily rollups, async report exports.

**Owns:** `fact_sales`, `fact_users`, `dim_store`, `dim_product`, `daily_rollups`, `report_jobs`, and two local tables: `report_files` (finished exports, Q-121) and `analytics_order_refresh` (orders whose facts must be read again, Q-117). `fact_payments` is not created (Q-10).

**Endpoints:** `GET /api/sellers/my-stores/{storeId}/analytics` (legacy `period`, legacy shape) and `GET /api/v1/sellers/my-stores/{storeId}/analytics` (`from`/`to`, Q-119); `GET /api/seller/dashboard` and `/api/v1/seller/dashboard` (seller, Q-120); `GET /api/v1/admin/analytics`; `GET /api/admin/reports` (+ `/api/v1`; JSON at once, CSV as a `202` job), `POST /api/v1/admin/reports`, `GET /api/admin/reports/{jobId}` (+ `/api/v1`), and `GET .../{jobId}/download` behind a signed link instead of a token (Q-121). Admin routes need `ADMIN`; the dashboard needs `SELLER`. **Internal:** none.

**Consumes** (queue `analytics.domain-events`): `order.placed/status.changed/cancelled/delivered`, `payment.succeeded/failed/refunded`, `store.created/updated`, `product.created/archived`, `stock.decremented/restored`, `user.registered/suspended`, `pos.sale.completed`, `pos.refund.completed`. **Publishes:** nothing (`report.generated.v1` is not built).

**Calls:** order-service `GET /internal/orders/{id}` (the order with its lines, from the refresh worker only, never in the consumer transaction, A-6) and store-service `GET /internal/stores/{id}` and `GET /internal/stores/by-owner/{userId}` (a store not yet seen). Port 8094 locally; `REPORT_URL_SECRET` is required.

**Invariants:** one fact per order line, upserted on `order_line_id`, so replays and status changes never add rows (ANA-1, ANA-2); a refund or status change rewrites the facts and rebuilds the rollups of the touched store days (ANA-3); a seller query only ever reads that store's rows (ANA-4); exports are async jobs with 15-minute signed links; a reversed range is `422` (ANA-6).

**Phase:** P12.

---

### 3.16 `admin-service` — back office BFF

**Responsibility:** dashboards, cross-domain read models, settings not owned by a domain service, admin command fan-out, audit log.

**Owns:** `admin_audit_log`, `admin_read_models`, `platform_content`.

**Endpoints:** spec §20.13 (overview, sellers, settings, reports) delegating to owning services for mutations. Built (P12-T12, Q-123, Q-125): `GET /api/admin/overview`, `GET /api/admin/sellers` and `GET|PUT /api/admin/settings`, each with its `/api/v1` alias. Settings are payout's settings plus `planPrices`; a change is delegated to payout, then payment, and each audits its own half.

**Calls (built):** auth `GET /internal/admin/user-stats`, `GET /internal/users/ids`, `POST /internal/users/batch`, `GET /internal/users/{id}` (actor email); store `GET /internal/admin/store-stats`, `POST /internal/admin/stores/search`; payment `GET /internal/admin/subscription-stats`, `POST /internal/admin/subscription-stats/by-store`, `GET|PUT /internal/admin/plan-prices`; payout `GET|PUT /internal/admin/payout-settings`; promotion `GET /internal/admin/slide-stats`; catalog `POST /internal/admin/product-counts`. Service token, 2-second timeouts (payout 10 s), port 8096. Writes carry the admin's id in the body and the admin's address and user agent as `X-Forwarded-For` / `User-Agent`.

**Publishes:** nothing. **Consumes:** `admin.action.performed.v1` (queue `admin.audit`) from auth, catalog, store, payout, promotion and payment, into `admin_audit_log` (P12-T13, Q-124). The owner appends the event in its command's transaction, so "audit row in the same transaction" holds at the source; the row itself follows at least once.

**Invariants:** admin actions are **commands to the owning service** — no direct writes to another schema; every action writes an audit row in the same transaction as the command; dashboards degrade gracefully with `degraded: []`.

**Phase:** P12.

---

### 3.17 `share-service` — public previews

**Responsibility:** server-rendered Open Graph pages for products and stores (legacy `share` module, Q-122).

**Owns:** nothing; no database, no events.

**Endpoints:** `GET /api/share/product/{id}` and `GET /api/share/store/{idOrSlug}?category=&sub=`, each with its `/api/v1` alias; public, `GET` only, HTML.

**Calls:** catalog-service `GET /api/products/{id}` and `GET /api/products?storeId=&category=&subcategory=` (published products only), store-service `GET /api/sellers/stores/{idOrSlug}` (open stores only); public routes, 2-second timeouts. Port 8095 locally; `WEB_URL` and `API_PUBLIC_URL` are required.

**Invariants:** `X-Robots-Tag: noindex`, `Referrer-Policy: no-referrer`, `Cache-Control: public, max-age=300`; missing, archived, draft, unfinished or malformed returns one generic `404` page (cached 60 s) that names nothing; preview text comes only from catalog and store, never from the request; a failure of catalog or store is `503` with `no-store`; HTML stays out of catalog/store.

**Phase:** P12.

---

### 3.18 `discovery-server`, `config-server` — platform

**Discovery:** Eureka for Compose/VM deployments; Kubernetes DNS replaces it on K8s without code change.
**Config:** Spring Cloud Config with a Git backend for shared, non-secret configuration; secrets stay in the secret manager and arrive as environment variables.

**Phase:** P0.

---

## 4. Boundary decisions worth restating

| Question | Answer | Why |
|---|---|---|
| Why is `store` separate from `catalog`? | Storefront profile, onboarding, categories and warehouses change at a different rate than listings and search | `Product.store_id` is a cross-service reference, not a foreign key |
| Why is `cart` its own service? | High-write, user-scoped, disposable | It calls catalog for price/stock but never owns product data |
| Why is `pos` separate from `order`? | Registers, shifts, cash drawers and reporting are a different operational domain | POS orders still flow through order/catalog for stock, but are excluded from settlement |
| Why is `admin` a BFF and not a source of truth? | It must never become a second writer of domain data | It issues commands to owning services and keeps read models plus the audit log |
| Why is `share` not inside catalog? | HTML rendering must not be coupled to a domain API | It reads summaries and owns no data |
| Why isn't `Discount` merged into `Promotion`? | Discounts are checkout price rules; promotions are homepage advertising | They have different lifecycles and different owners (spec §2.4 note) |

---

## 5. Adding or splitting a service

A new service requires: an ADR, an entry in this catalog, a `DATA_MODEL.md` section, an event-catalog update, a phase amendment, and a gateway route with a contract test. Splitting an existing service requires the same plus a data-migration plan and a dual-run period. Neither is a refactoring task — both are architecture changes and are out of scope for any current phase.

---

*Confirmed against spec §3.3 and §22.1. Discrepancy report: [`../agent/ISSUES.md`](../agent/ISSUES.md).*
