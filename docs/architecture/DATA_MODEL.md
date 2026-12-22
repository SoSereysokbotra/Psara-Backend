# Data Model and Data Ownership

> **Status:** ACTIVE · **Owner:** Architecture · **Last reviewed:** P0 planning
> **Source DDL:** spec §6.2 (core), §21 (addendum, corrections, shared tables) · Normative on conflict: spec §19–§23
> **Rule:** this document records **ownership, conventions and constraint intent**. The physical DDL lives in spec §6.2 + §21 and is materialised per service in Flyway migrations. It is never duplicated here, because duplicated DDL drifts.

---

## 1. Data ownership: the one rule that matters

**A service owns its data and is the only writer of it.** No cross-schema query, no shared entities, no cross-service foreign keys, no shared database user (AR-1, spec §3.6).

When a service needs another's data it has exactly three options:

| Option | When | Example |
|---|---|---|
| **Internal API** | a user is waiting and the value must be current | order-service reads cart lines at checkout; catalog price/stock authority |
| **Event + read model** | eventual consistency is acceptable | catalog keeps `store_name` in sync from `store.updated.v1` |
| **Immutable snapshot** | history must not change | order lines copy name/price/image at purchase; payout lines copy store name, commission rate and account |

Anything else is a boundary violation, even if it is "just a join for a report".

---

## 2. Ownership matrix

| Data | Owner (writer) | Readers | Access path |
|---|---|---|---|
| Identity, credentials, roles, `token_version` | auth | all | JWT claims + `/internal/users/{id}` |
| Addresses, wishlist | auth | order (read at checkout, optional) | internal API |
| Store profile, appearance, categories, collections, warehouses, hours | store | catalog, order, payout, promotion, admin | `/internal/stores/{id}` + `store.*` events |
| Product, price, stock, `sold_count`, taxonomy | catalog | cart, order, payment, promotion, admin, search | `/internal/products/batch`, `/internal/stock/*` + `product.*`, `stock.*` |
| Cart | cart | order | `/internal/carts/{userId}` |
| Order, order lines, delivery snapshot, history | order | payment, payout, review, admin, analytics, notification | `/internal/orders/{id}` + `order.*` |
| Payment intent, attempt, transaction, refund | payment | order, payout, promotion, admin | `payment.*` events + `/internal/payments/{id}` |
| Rating aggregates (product, store) | review (computes) | catalog, store, search | `review.aggregate.updated.v1` |
| Payout account, ledger, payout | payout | admin, store, notification | admin API + `payout.*` events |
| Slide, campaign, discount | promotion | gateway/home, admin | public API + `slide.*` |
| Notification, email log | notification | seller/admin UI | API |
| Support case, message, dispute | support | admin, seller/buyer UI | API + `support.*` |
| Media asset, variants | media | catalog, store, review | `/internal/media/{id}` + `media.ready.v1` |
| Analytics facts and rollups | analytics | admin/seller dashboards | read-only API |
| Audit log, settings | admin | admin UI | API |

**Snapshots are intentional and immutable.** Re-pricing an order line from today's catalog, or relabelling a historical payout with a new commission rate, is a data-integrity defect, not a feature.

---

## 3. Conventions (apply to every table)

| Concern | Rule |
|---|---|
| Primary key | `UUID` (UUIDv7, generated in the application via `platform-common IdGenerator`) |
| Legacy traceability | `legacy_id VARCHAR(24) UNIQUE NULL` on migrated tables; dropped after cutover |
| Audit columns | `created_at`, `updated_at` (`TIMESTAMPTZ NOT NULL DEFAULT now()`); `created_by`/`updated_by` where the actor matters |
| Optimistic locking | `version BIGINT NOT NULL DEFAULT 0` on mutable aggregates (order, store, product, shift, payout) |
| Soft delete | status columns (`ARCHIVED`, `SUSPENDED`, `CANCELLED`) rather than `deleted_at`, except `media_assets.deleted_at` |
| Money | `NUMERIC(14,2)`; `BigDecimal`; `HALF_UP` at the boundaries BR-01 defines; optional `*_minor BIGINT` on payment/payout records |
| Enums | `VARCHAR` + `CHECK` constraint using the exact spec §19.2 values (renaming a value is a breaking change) |
| JSON | `JSONB` for provider payloads, appearance, settings — always mapped to a validated DTO, never parsed ad hoc |
| Time | `TIMESTAMPTZ`, UTC; rendered `Asia/Phnom_Penh` |
| Naming | plural `snake_case` tables; `ix_`/`uq_`/`ck_`/`fk_` constraint prefixes |
| Tenancy | every tenant-scoped table carries `store_id` or `buyer_id` with an index that supports the ownership check |
| Money-bearing tables | never deleted; reversed with a status and a compensating row |

---

## 4. Tables by service (index into the spec)

The physical schema is defined once, in the specification. Use this map to find it.

| Service | Tables | Spec location |
|---|---|---|
| auth | `users`, `refresh_tokens`, `password_reset_tokens`, `email_verification_codes`, `user_addresses`, `wishlist_items`, `oauth_accounts` | §6.2 auth-service |
| auth | `password_history` (`id`, `user_id` → `users` cascade, `password_hash` BCrypt, `created_at`; index `(user_id, created_at DESC)`) — **addition not in §6.2**, owner-approved 2026-12-10 for the §9 row 38 reuse rule; keeps the 3 newest previous hashes per user (Q-47) | `V3__password_history.sql` |
| auth | `users.locale` (`VARCHAR(10) NOT NULL DEFAULT 'en'`) and `users.avatar_media_id`; `user_addresses.label` (`VARCHAR(60)`) and `user_addresses.deleted_at` (`TIMESTAMPTZ`) with `ix_address_user_active (user_id) WHERE deleted_at IS NULL` — **additions not in §6.2** required by §20.16's profile/address contracts and §9 row 37's soft delete (Q-52) | `V4__profile_and_address_book.sql` |
| store | `stores`, `seller_applications`, `store_categories`, `store_subcategories`, `store_collections`, `store_collection_products`, `warehouses` | §6.2 store-service; `V2__store_schema.sql` (P3) |
| store | `stores.featured_product_ids` (`JSONB NOT NULL DEFAULT '[]'`) — **addition not in §6.2**, carried by the store shape and settable in §20.7 (Q-67); index `ix_stores_directory (onboarding_status, created_at DESC, id)` serves the public directory | `V2__store_schema.sql` |
| store | `store_settings` without `operating_hours`, which `store_hours` replaces (Q-67) | §5.2 |
| store | `store_hours` | §21.8 |
| store | `store_followers` — **not created in v1**, no follow feature exists (Q-07) | §21.8 |
| catalog | `categories`, `products`, `product_images`, `product_variants`, `inventory_reservations` (optional) | §6.2 catalog-service |
| cart | `carts`, `cart_items` | §6.2 cart-service |
| order | `orders`, `order_items`, `delivery_info`, `order_status_history`, `order_sagas` (optional), `processed_events` | §6.2 order-service |
| payment | `payment_intents`, `payment_attempts`, `payway_transactions`, `refunds`, `subscription_payments`, `plan_prices`, `pos_khqr_transactions` | §6.2 payment-service |
| payout | `payout_accounts`, `platform_settings`, `payable_ledger`, `seller_payouts`, `payout_lines` (§21.1 `status` column applied), plus local support tables `payout_stores`, `order_refunds` (Q-76) and `payout_audit` (Q-77). Implemented in P9 `V2__payout_schema.sql`; see "Payout schema as built" below | §6.2 payout-service + §21.1 correction |
| review | `reviews`, `review_images` (v1). `review_replies` / `review_flags` are **not created** in v1 — see Q-06; a single `seller_response` column carries replies | §6.2 review-service |
| promotion | `promotion_campaigns`, `promotion_slides`, `discounts` (§21.8, with the partial unique code index), plus the local support table `promotion_audit` (Q-91). Implemented in P10 `V2__promotion_schema.sql`; see "Promotion schema as built" below | §6.2 + §21.8 |
| pos | `pos_registers`, `pos_shifts` | §6.2 |
| pos | `pos_orders`, `pos_order_lines`, `pos_cash_movements`, `pos_refunds`, `pos_refund_lines`, plus the local table `pos_khqr_settings` (Q-103). Implemented in P11 `V2__pos_schema.sql`; see "POS schema as built" below | §21.4 |
| support | `support_cases`, `support_messages` + the §21.1 columns (`buyer_user_id`, `order_id`, `resolution`, `resolved_at`, `resolved_by`) and indexes. Implemented in P12 `V2__support_schema.sql`; see "Support schema as built" below. No `disputes`/`dispute_notes` (Q-10, Q-111) | §6.2 + §21.1 |
| notification | `notifications`, `email_logs`, `email_templates`, plus the dispatch queue `notification_dispatches` (Q-112) and the local lookups `notification_store_owners`, `notification_orders`, `notification_support_cases`. P12 in `V4__notification_inbox.sql`; see "Notification schema as built" below. `notification_preferences` (§5.10 columns + `updated_at`, key `(user_id, type)`, `type` a notification category) in `V5__notification_preferences.sql` (Q-115) | §6.2 + §21.7 |
| media | `media_assets`, `media_variants`, `upload_sessions` | §21.3 |
| admin | `admin_audit_log` | §21.5 |
| analytics | `dim_store`, `dim_product`, `fact_sales`, `daily_rollups`, `report_jobs`, plus `fact_users` (§5.15), `report_files` (Q-121) and the refresh queue `analytics_order_refresh` (Q-117). P12 in `V2__analytics_schema.sql`; see "Analytics schema as built" below. No `fact_payments` (Q-10) | §21.6 |
| all | `outbox_events`, `idempotency_keys`, `processed_events` | §21.2 — shipped once as platform-owned Flyway `V1` in `platform-messaging` (`classpath:db/platform/V1__platform_outbox_idempotency.sql`). Services set `spring.flyway.locations: classpath:db/platform,classpath:db/migration` and number their own migrations from `V2`. `processed_events` is keyed `(consumer_group, event_id)` per §21.2's text, not the `event_id`-only §6.2 sketch (Q-31). |

### Payout schema as built (P9, `services/payout-service` `V2__payout_schema.sql`)

The §6.2 DDL is followed column for column (including `seller_payouts.currency CHAR(3)` and the §21.1 `payout_lines.status VARCHAR(10)` with `ACTIVE`/`RELEASED`). The differences, each with an open question:

| Table | Difference from §6.2 | Why |
|---|---|---|
| `payable_ledger` | `UNIQUE (order_id, store_id)` instead of `(order_id, seller_user_id)` | An order is settled per store, as legacy `linesForOrder` does; one seller may own several stores (Q-74) |
| `payable_ledger` | extra order snapshot columns: `order_number`, `payment_method`, `collected_by`, `delivered_at`, `order_subtotal`, `order_total`, `order_refunded`, `refunded`, `updated_at` | Lines are shown and paid without calling order-service per row (PHASE-P9 §2.5); `order_refunded` keeps the order's refunds so a settings change can re-settle unpaid lines (Q-76) |
| `payout_lines` | extra `store_id`; the active guard is `UNIQUE (store_id, order_id) WHERE status = 'ACTIVE'` | A multi-store order is paid once per store (Q-75) |
| `payout_stores` | new: `store_id`, `name`, `slug`, `owner_user_id` | Store names and owners for balances and ownership checks without store-service calls (Q-76) |
| `order_refunds` | new: one row per `payment.refunded.v1` (`event_id` unique) | Refund events carry that refund's amount, so the order total is their sum, whatever the arrival order (Q-76, BUG-041) |
| `payout_audit` | new: admin money decisions with a `jsonb` detail | P9-T11 audit hook (Q-77) |
| `payout_accounts.khqr_image_url`, `seller_payouts.proof_url` | `CHECK` that the value is not a `data:` URI | Files go through media-service; only URLs are stored (A-15, Q-79) |

No table stores a balance or running total: available and on-hold balances are summed from `payable_ledger` rows on every read (P9-T6).

### Promotion schema as built (P10, `services/promotion-service` `V2__promotion_schema.sql`)

`discounts` is §21.8 verbatim, including `ux_discounts_code ON discounts (store_id, upper(code)) WHERE code IS NOT NULL`. `promotion_campaigns` and `promotion_slides` follow the §6.2 columns and the legacy Mongo fields. The differences:

| Table | Difference | Why |
|---|---|---|
| all three | `legacy_id VARCHAR(24) UNIQUE` | ETL traceability (P10-T13) |
| `promotion_campaigns.theme` | `CHECK` on the legacy lower-case values (`pchum-ben`…`general`), default `pchum-ben` | §19.2 CampaignTheme keeps the legacy values |
| `promotion_slides` | `CHECK`s on placement, target type and status; `days >= 1`; `end_date > start_date`; a seller slide needs `store_id` and `seller_user_id` | BR-46, §19.2 |
| `promotion_slides.payment_id` | new: the payment-service intent of a slide payment | P10-T9, Q-88 |
| `promotion_slides.reviewed_by` | new: admin who reviewed | audit |
| `promotion_slides.campaign_id` | FK to `promotion_campaigns` `ON DELETE SET NULL` | same service, same schema |
| `image_url`, `banner_image_url` | `CHECK` that the value is not a `data:` URI | uploads go through media-service (A-15, Q-97) |
| `promotion_audit` | new: admin promotion decisions with a `jsonb` detail | §21.5 audit rule until P12 (Q-91) |

Indexes: `ix_promotion_slides_live (placement, status, sort_order)` for the homepage query, `ix_promotion_slides_seller`, and a partial `ix_promotion_slides_expiry (end_date) WHERE status IN ('APPROVED','PAUSED')` for the expiry job.

**payment-service `V3__slide_payments.sql` (P10).** `payway_transactions.promotion_slide_id UUID` (nullable) and a partial unique index `ux_payment_intents_slide ON payment_intents (promotion_slide_id) WHERE promotion_slide_id IS NOT NULL`, so a slide has at most one payment intent. The `payment_intents.promotion_slide_id` column already existed (§6.2).

### POS schema as built (P11, `services/pos-service` `V2__pos_schema.sql`)

`pos_registers` and `pos_shifts` follow §6.2 and the legacy Mongo fields; the sale, line, movement and refund tables follow §21.4. The differences:

| Table | Difference | Why |
|---|---|---|
| `pos_registers`, `pos_shifts` | `legacy_id VARCHAR(24)` with a partial unique index | ETL traceability (P11-T12) |
| `pos_registers` | `UNIQUE (store_id, register_number)`; `CHECK` on status | POS-10 |
| `pos_shifts` | `register_name`, `cashier_name`, `version BIGINT` (`@Version`), and `ux_open_shift_register (register_id) WHERE status = 'OPEN'` | legacy shows the names; P11-T11; POS-1 |
| `pos_cash_movements` | `cashier_name` | legacy shows it |
| `pos_orders` | `register_name`, `payment_status` (`PENDING`/`PAID`, default `PAID`), `paid_at`, `discount_code`, `tax_amount`, `customer_name`, `customer_phone`, `customer_id`, partial unique `ux_pos_orders_khqr_tran (khqr_tran_id)` | a KHQR sale waits for payment (POS-4, Q-103); legacy receipt fields (Q-102); one sale per KHQR |
| `pos_refunds` | `refund_number UNIQUE` (`KC-RF-…`), `cashier_name`, `ux_pos_refund_completed (order_id) WHERE status = 'COMPLETED'` | legacy refund number; POS-5 |
| `pos_refund_lines` | `product_name`, `return_to_inventory` | legacy fields; catalog restocks from the event (Q-104) |
| `pos_khqr_settings` | new: `store_id` PK, `bakong_account_id`, `merchant_name` (25), `city` (15), `updated_by`, `updated_at` | the store's own Bakong account, moved from the legacy store document (Q-103) |

POS money columns are `NUMERIC(14,2)`. No POS table is read by payout-service: POS sales never enter `payable_ledger` (BR-22).

**payment-service `V4__pos_khqr.sql` (P11).** `pos_khqr_transactions` gains `mode` (`BAKONG`/`PAYWAY`, default `BAKONG`), `deeplink`, `expires_at`, `confirmed_by` (`GATEWAY`/`MANUAL`/`SIMULATED`), a `CHECK` on status (`PENDING`/`PAID`/`EXPIRED`) and `ix_pos_khqr_store`. pos-service reaches it only through `/internal/payments/pos-khqr` (Q-103).

### Support schema as built (P12, `services/support-service` `V2__support_schema.sql`)

`support_cases` and `support_messages` follow §6.2 with the §21.1 `ALTER` applied verbatim (columns and both indexes). The differences:

| Table | Difference | Why |
|---|---|---|
| `support_cases` | `CHECK` on `category`, `priority` and `status` (the §19.3 enums) | invariants in the database |
| `support_cases` | `ix_support_cases_updated (updated_at DESC, id DESC)` | the admin queue and the legacy list are ordered by activity (Q-107) |
| `support_messages` | `CHECK` on `sender_role` (`SELLER`, `ADMIN`, `SUPPORT`, `BUYER`); `ix_support_messages_case (case_id, created_at, id)` | `BUYER` is new with buyer cases (Q-108); the thread is read per case, oldest first |
| (sequence) | `support_case_number_seq` | `CASE-YYYY-NNNN` without the legacy count race; the ETL moves it past the legacy numbers (Q-111) |

A buyer's case keeps `store_id` and `seller_user_id` NOT NULL: it names a store, and its seller is the store's owner (Q-108). `disputes` and `dispute_notes` are not created: no endpoint reads or writes them (Q-10).

### Notification schema as built (P12, `services/notification-service` `V4__notification_inbox.sql`, `V5__notification_preferences.sql`)

`notifications` follows §6.2 column for column. `email_templates` and `email_logs` are the P1 tables (`V2`, `V3`); `V4` seeds the 12 §21.7 codes P1 did not (`order-placed` … `support-reply`, locale `en`). The additions:

| Table | Difference | Why |
|---|---|---|
| `notifications` | `source_event_id UUID NOT NULL` with `UNIQUE (source_event_id, user_id)`; `ix_notifications_user (user_id, created_at DESC, id DESC)`; partial `ix_notifications_unread` | one notification per event and recipient (NOTIF-2); the list and the stream read newest first; the unread count |
| `notification_dispatches` (new) | one row per email or recipient still to look up: recipient (`USER`/`STORE_OWNER` + ref), the in-app content while the owner is unknown (`in_app_pending`), template and variables, `status` `PENDING`/`DONE`/`FAILED`, `attempts`, `next_attempt_at`, `claimed_until`, `last_error`; `UNIQUE (source_event_id, recipient_kind, recipient_ref)` | email and lookups leave the consumer transaction (A-6); retries, back-off and the dead letter (Q-112) |
| `notification_store_owners`, `notification_orders`, `notification_support_cases` (new) | store → owner; order → buyer and number; case → store, buyer and subject | later events do not name the recipient; facts are copied from events, never read from another schema (A-5, Q-113) |
| `notification_preferences` (`V5`, S079) | §5.10 columns plus `updated_at`; key `(user_id, type)`; `type` limited by `CHECK` to `ORDER`, `ADVERTISEMENT`, `FINANCE`, `SUPPORT`, `REVIEW`, `STORE`; flags default `TRUE` | §5.10 names no key or `type` values; the categories are the seller feed's event families, and a missing row means both channels on (Q-115) |

### Analytics schema as built (P12, `services/analytics-service` `V2__analytics_schema.sql`)

`dim_store`, `dim_product`, `fact_sales`, `daily_rollups` and `report_jobs` follow §21.6 column for column. The additions:

| Table | Difference | Why |
|---|---|---|
| `dim_product` | `stock INT` (nullable) | the dashboard's low-stock list, kept from `product.*` and `stock.*` events (Q-120) |
| `fact_sales` | `product_name VARCHAR(200)`; `ix_fact_sales_order (order_id)`, `ix_fact_sales_time (ordered_at)` | product names in analytics and reports (Q-118); refresh and POS refunds by order; platform-wide reports |
| `dim_store`, `dim_product`, `daily_rollups`, `report_jobs` | `ix_dim_store_owner`, `ix_dim_product_store`, `ix_daily_rollups_day`, partial `ix_report_jobs_pending` | the caller's store; a store's products; platform reports by day; the job worker |
| `fact_users` (new) | `user_id` PK, `role`, `registered_at`, `status`, as §5.15 names them | the admin overview and the growth report (Q-120) |
| `report_files` (new) | `job_id` PK → `report_jobs` (cascade), `file_name`, `content_type`, `content BYTEA`, `created_at` | finished exports until an object store exists (Q-121) |
| `analytics_order_refresh` (new) | `order_id` PK, `version`, `due_at`, `attempts`, `last_error`, `updated_at` | orders whose facts are re-read from order-service outside the consumer transaction; `version` keeps a newer mark from being lost (Q-117) |

**Three spec entries are explicitly invalid and are corrected in §21.1 — implement the corrections, not the originals:**
1. The payout double-payment partial index cannot reference another table; use `payout_lines.status` (`ACTIVE`/`RELEASED`) with `UNIQUE (order_id) WHERE status='ACTIVE'`.
2. `products` needs explicit `CHECK` constraints (`stock >= 0`, `price > 0`, `sold_count >= 0`) — never rely on application code alone.
3. `cart_items` must have **no** `unit_price` column.

---

## 5. Constraints that carry business invariants

These are the invariants that must survive a buggy service, a concurrent request or a replay. Each is enforced in the database, not only in code.

| Invariant | Mechanism | BR |
|---|---|---|
| One user per email (case-insensitive) | `UNIQUE INDEX ON users (lower(email))` | BR-50 |
| One cart per user | `UNIQUE (carts.user_id)` | — |
| One store per user | `UNIQUE (stores.user_id)` | — |
| Unique slugs | `UNIQUE` on `stores.slug`, `products.slug` | BR-45 |
| One review per buyer/order/product | `UNIQUE (buyer_id, order_id, product_id)` | BR-34 |
| One open shift per register | partial unique on `pos_shifts(register_id) WHERE status='OPEN'` | POS-1 |
| One payout account per store | `UNIQUE (payout_accounts.store_id)` | — |
| No order paid twice | partial unique on `payout_lines(store_id, order_id) WHERE status='ACTIVE'` (per store, Q-75) | BR-24 |
| One payout accrual per order per store | `UNIQUE (payable_ledger.order_id, store_id)` (Q-74) | BR-24 |
| No negative stock | `CHECK (stock >= 0)` + conditional `UPDATE … WHERE stock >= :qty` | BR-08, BR-12 |
| No duplicate settlement | `UNIQUE (tran_id)` + status guard | PAY-4 |
| No duplicate event handling | `PRIMARY KEY (consumer_group, event_id)` in `processed_events` (spec §21.2) — event_id alone would block a service that consumes the same event in two groups | A-14 |
| No duplicate idempotent command | `PRIMARY KEY (idempotency_keys.key)` | A-8 |
| One default warehouse | partial unique on `warehouses(store_id) WHERE is_default AND is_active` | — |
| One default address | partial unique on `user_addresses(user_id) WHERE is_default` | — |
| One completed POS refund per order | partial unique on `pos_refunds(order_id) WHERE status='COMPLETED'` | POS-5 |

---

## 6. Cross-boundary data: what is copied, and where

Deliberate denormalisation — each copy has an owner and a refresh path, and none of them is authoritative.

| Copy | Stored in | Source of truth | Refresh path | Never |
|---|---|---|---|---|
| `seller_name`, `store_name`, `seller_user_id` on product | catalog | store | `store.updated.v1` | used for auth or billing |
| product name/price/image on order line | order | catalog | **never refreshed** (snapshot) | re-priced after creation |
| `store_name`, `commission_rate`, `account_snapshot` on payout | payout | store / platform settings | snapshot at creation | rewritten after marking paid |
| `store_id`, `buyer_id`, amounts in `fact_sales` | analytics | order/payment | events | written to |
| rating/reviewCount on product and store | catalog, store | review | `review.aggregate.updated.v1` | incremented in place |
| buyer name/phone on order | order | checkout payload | snapshot | re-read from auth |

---

## 7. Data migration (Mongo → PostgreSQL)

Per-service, reversible, verified (spec §6.5). Non-negotiables:

1. **Snapshot and freeze** the source; record per-collection counts before any load.
2. **Computed ids** instead of a `legacy_id_map` table (Q-64): the UUIDv7 of a migrated row is calculated from its ObjectId and kind, so every service gets the same id without reading another schema. `legacy_id` is stored as well and is the join key for support and rollback.
3. **Load order:** auth → store → catalog → cart → order → payment → payout → review → promotion → pos → support → notification/analytics.
4. **Base64 images** are decoded, uploaded to media-service, and replaced by URLs. A `legacy_data_uri` column may exist **only** during the load window and is dropped.
5. **Money reconciliation** is exact (zero tolerance) for order, payment and payout totals; row counts and sampled field diffs for everything else.
6. **Idempotent jobs**: running an ETL twice must change nothing. Upserts keyed by `legacy_id`.
7. **Passwords** migrate verbatim: BCrypt hashes are portable; never silently re-hash, and never force a reset.

**catalog-service (P2-T4).** The `migration` profile loads `products` and the category tree. Photos kept as data URIs become files and URLs; a `CHECK` on every image column refuses a `data:` value. The job compares counts, counts per status and the sums of price, stock, sales and reviews on both sides, and fails unless all are equal, nothing was rejected and no photo was lost. Procedure: [`../ops/catalog-migration.md`](../ops/catalog-migration.md).

**store-service (P3-T2).** The `migration` profile loads `sellers` into `stores`, and `sellerapplications`, `storecategories` with their subcategories, `storecollections` and `warehouses`. It works and fails in the same way as the catalog job. A second store of one person is refused (Q-66). Procedure: [`../ops/store-migration.md`](../ops/store-migration.md).

**pos-service (P11-T12).** The `migration` profile loads `posregisters`, `posshifts` with their embedded `cashMovements` (written only with a newly inserted shift), and each store's `posKhqr` from `sellers` into `pos_khqr_settings` (a re-run never overwrites a changed account). Legacy POS sales and refunds stay in the migrated order history (Q-05). The report reconciles every source record (migrated, already present or rejected) and gives each store an explicit **opening balance**: the counted cash of its last closed shift, or the expected cash of a shift still open. A second open shift on one register is rejected and counted, not guessed at.

**support-service (P12).** The `migration` profile loads `supportcases` with their embedded `messages` (written only with a newly inserted case). Store and seller ids are the computed ids every service derives; a case keeps its legacy number, and a second case with the same number (the legacy count race) gets the end of its ObjectId appended. A message with an unknown role or no text is counted and skipped; unknown category, priority or status fall back to the legacy defaults (`OTHER`, `MEDIUM`, `OPEN`). Afterwards `support_case_number_seq` is moved past the highest legacy number, so a new case never reuses one (Q-111).

**cart-service (P4-T11).** Rehearse the legacy `userId` plus `items[{productId, quantity}]` mapping with fabricated Mongo documents; map user/product ObjectIds with `LegacyIds` and make re-import idempotent by the cart's unique `user_id` and each `(cart_id, product_id)`. Do not use real customer data in P4; the production snapshot, migration and reconciliation remain a P13 cutover task.

Migration-specific tests are listed in [`../quality/TEST_STRATEGY.md`](../quality/TEST_STRATEGY.md) §8.

---

## 8. Retention, deletion and privacy

| Data | Retention | Mechanism |
|---|---|---|
| Refresh tokens | purged 30 days after expiry/revocation | scheduled job |
| Email verification codes / reset tokens | purged after expiry | scheduled job |
| `processed_events` | 30 days | scheduled job (longer than the DLQ replay window) |
| `outbox_events` | 7 days after publish (≥ the reconciliation window) | scheduled job |
| Email logs | 90 days | scheduled job |
| Audit log | 1 year (configurable) | partition or archive |
| Orders, payments, payouts | retained (financial record) | reversal, never deletion |
| Analytics facts | retained; rebuildable from events where possible | rollup rebuild |

Deletion of a user account is a **soft suspension** with PII minimisation; financial records are never deleted. Any change to this table is an ADR.

---

## 9. Working agreements for schema change

- Every migration is a Flyway file in the owning service, reviewed against §3 conventions and this document.
- A migration that adds a `CHECK` or partial unique index must ship with the test that proves the constraint fires (see `@DataJpaTest` standards).
- Destructive change follows expand → migrate → contract, with the contract step in a later release.
- A new table or column requires: an entry here, a `SERVICE_CATALOG.md` update if ownership changed, and a note in the phase file.
- Indexes are added with the query they serve, and the PR states the access pattern. An index with no documented query is removed in review.

---

## 10. Service schemas, roles and extensions

The local PostgreSQL bootstrap creates one schema and one login role for each catalog service. Schema identifiers normalize hyphens to underscores; roles use the `svc_` prefix (Q-34). Each role owns only its matching schema, has no membership in another service role, and receives no cross-schema grants. The service-specific passwords are distinct local values in ignored `deploy/compose/.env`; non-local deployments must source each value from the secret manager.

| Service | Schema | Login role |
|---|---|---|
| `api-gateway` | `api_gateway` | `svc_api_gateway` |
| `discovery-server` | `discovery_server` | `svc_discovery_server` |
| `config-server` | `config_server` | `svc_config_server` |
| `auth-service` | `auth` | `svc_auth` |
| `catalog-service` | `catalog` | `svc_catalog` |
| `store-service` | `store` | `svc_store` |
| `cart-service` | `cart` | `svc_cart` |
| `order-service` | `order` | `svc_order` |
| `payment-service` | `payment` | `svc_payment` |
| `media-service` | `media` | `svc_media` |
| `review-service` | `review` | `svc_review` |
| `payout-service` | `payout` | `svc_payout` |
| `promotion-service` | `promotion` | `svc_promotion` |
| `pos-service` | `pos` | `svc_pos` |
| `support-service` | `support` | `svc_support` |
| `notification-service` | `notification` | `svc_notification` |
| `analytics-service` | `analytics` | `svc_analytics` |
| `admin-service` | `admin` | `svc_admin` |
| `share-service` | `share` | `svc_share` |

share-service has no tables (P12, Q-122): it reads catalog and store through their public routes. Its schema and role from the bootstrap stay empty and unused.

admin-service owns `admin_audit_log` (§21.5 DDL as written, migration `V2__admin_audit_log.sql`, after the shared `outbox_events`/`processed_events` of `db/platform`). One row per `admin.action.performed.v1` (Q-124): the row id is the event id, `created_at` the event time, `actor_email` read from auth-service (`(unknown)` for an account auth does not know), `ip` null when the text is not an address literal. The overview, sellers list and settings are still composed live from the owning services (Q-123, Q-125); `admin_read_models` and `platform_content` are not created (Q-10). The owners keep their local `payout_audit` (Q-77) and `promotion_audit` (Q-91) tables; every row they write is also sent to `admin_audit_log`.

The bootstrap enables only `pg_trgm` in the shared `public` schema, used by the D10 PostgreSQL trigram search path. UUIDv7 is generated by the application, so no UUID extension is enabled. `SchemaIsolationIT` applies the same bootstrap script and proves a role cannot read a different service schema.

P0-T13 adds a **verification-only** `reference_service` schema and `svc_reference_service` login for the temporary ping harness. Its `reference_pings` table is demo state, not a product aggregate or catalog service; the login has the standard four-connection cap. The harness is isolated behind Compose's `reference` profile and must not be added to the product service count or event catalog. Remove the schema, role, and harness migration when the P0 reference proof is retired.

---

## 11. catalog-service schema as built (P2)

| Migration | Content |
|---|---|
| `V2__catalog_schema.sql` | `categories`, `products`, `product_images`, `product_variants`, with the §21.1 checks |
| `V3__media_urls_and_read_indexes.sql` | No `data:` value in any image column; the indexes below |

| Index | Query it serves |
|---|---|
| `ix_products_search_trgm` (trigram GIN on lower-case name, description, category, seller name) | BR-40 substring search. Replaces `ix_products_name_trgm`, which the query could not use. 5 ms over 50,000 rows |
| `ix_products_price`, `ix_products_popular`, `ix_products_rating` | BR-39 sorts and BR-42 collections |
| `ix_product_images_product`, `ix_product_variants_product` | Photos and variants of one product page |

---

*If code and this document disagree, one of them is a defect. Report it in [`../agent/ISSUES.md`](../agent/ISSUES.md) and fix it in the same change.*
