# Phase P12 — Support, Notifications, Analytics, Share and Admin

> **Status:** IN_PROGRESS (started under exception `ISS-023`; P6 and P8–P11 gates still open) · **Milestone:** M5 · **Gate:** G5 (+ G6 start) · **Depends on:** P6, P8, P9, P10, P11 · **Effort:** ~20 person-weeks
> **Spec:** §5.11, §5.10, §5.15, §5.16, §5.13, §19.8, §20.11, §20.13, §20.16, §21.5, §21.6, §21.7, §22.1 (P12), §22.2 (SUPPORT, NOTIF, ANA, ADMIN)
> **Services:** `support-service`, `notification-service` (in-app + SSE), `analytics-service`, `share-service`, `admin-service`

---

## 1. Objective

Close the loop: sellers and buyers can get help, everyone gets notified, admins can operate the platform without the legacy app, dashboards exist, and links preview correctly. This is the widest phase — five services — and the one where "admin writes directly to a domain database" most often sneaks in.

---

## 2. Scope

### 2.1 Support (`support-service`)
`GET|POST /api/sellers/my-stores/{storeId}/support-cases`, `POST .../support-cases/{caseId}/reply`; **new**: buyer `POST /api/support-cases`, `GET /api/admin/support-cases`, `PATCH /api/admin/support-cases/{id}` (`{status, resolution?}`).
Status machine: `OPEN → IN_PROGRESS → WAITING_FOR_SELLER → RESOLVED/CLOSED`; reverse from `CLOSED` rejected (`409 CASE_CLOSED` on reply). Case numbering, threaded messages with author role. Resolution may trigger a refund **through a saga** (payment-service), never a direct write.

### 2.2 Notifications (`notification-service`)
`GET /api/notifications?page&limit&unreadOnly`, `PATCH /api/notifications/{id}/read`, `POST /api/notifications/read-all`, `GET /api/notifications/stream` (SSE, 25 s heartbeat, 60 s polling fallback).
14 template codes (§21.7): `verify-email`, `password-reset`, `order-placed`, `order-confirmed`, `order-shipped`, `order-delivered`, `order-cancelled`, `review-reply`, `seller-welcome`, `seller-approved`, `seller-rejected`, `payout-paid`, `subscription-activated`, `support-reply`. Idempotent by `(eventId, templateCode)`; retries then DLQ; critical email bypasses preferences.

### 2.3 Analytics (`analytics-service`)
`GET /api/seller/dashboard` (composed, 30 s cache, `degraded[]` on partial failure), `GET /api/sellers/my-stores/{storeId}/analytics?period=`, `GET /api/admin/analytics`, `GET|POST /api/admin/reports`, `GET /api/admin/reports/{jobId}`.
`fact_sales` append-only and idempotent on `order_line_id`; status changes update in place; rollups rebuilt per affected day; exports are async jobs with signed URLs.

### 2.4 Share (`share-service`)
`GET /api/share/product/{id}`, `GET /api/share/store/{idOrSlug}` — server-rendered OG pages with `X-Robots-Tag: noindex`, `Referrer-Policy: no-referrer`, `Cache-Control: public, max-age=300`; missing/archived → generic `404` page revealing nothing.

### 2.5 Admin (`admin-service`)
`GET /api/admin/overview`, `GET /api/admin/sellers`, `GET /api/admin/settings`, `PUT /api/admin/settings`, `GET /api/admin/reports` (delegates to analytics), plus BFF composition for the admin screens. **Mutations delegate to the owning service** (user status → auth, product status → catalog, seller approval → store, payout settings → payout). Every mutation writes `admin_audit_log` **in the same transaction** as the command.

### 2.6 Schema
`support_cases` (+`buyer_user_id`, `order_id`, `resolution`, `resolved_at`, `resolved_by` per §21.1), `support_messages`, `disputes`▲, `dispute_notes`▲; `notifications`, `email_templates`, `email_logs`, `notification_preferences`▲; `dim_store`, `dim_product`, `fact_sales`, `daily_rollups`, `report_jobs`, `fact_payments`▲, `fact_users`▲; `admin_audit_log`, `admin_read_models`▲, `platform_content`▲. `▲` = create only what an endpoint needs (Q-10).

### 2.7 Events
**Publish:** `support.case.opened.v1`, `support.message.added.v1`, `support.case.resolved.v1`, `notification.created.v1`, `report.generated.v1` (optional), `admin.action.performed.v1` (optional).
**Consume:** notification consumes most domain events; analytics consumes `order.*`, `payment.*`, `review.*`, `product.*`, `user.*`, `pos.*`; admin consumes for read models.

---

## 3. Tasks

| ID | Task | Status (S073–S076) |
|---|---|---|
| P12-T1 | `support-service`: migrations, case/message model, numbering, status machine, ownership `404` | DONE (S073) — `V2__support_schema.sql` (§6.2 + §21.1, case-number sequence); `SupportStatusPolicy` (100% branch rule), `CaseNumbers`; store ownership `404` (A-7) |
| P12-T2 | Buyer and admin case endpoints; reply notifications both directions; dispute resolution saga to refund | PARTIAL (S073) — buyer `POST /api/support-cases`, admin queue, `PATCH` and reply (§5.11); events for both reply directions (notification consumes them in P12-T3). **Not done:** dispute saga to refund: no dispute endpoint is specified, so no `disputes` tables (Q-10, Q-111) |
| P12-T3 | `notification-service`: consume events → in-app rows + email; templates for all 14 codes; `email_logs` | DONE (S074) — `V4__notification_inbox.sql` (12 templates, dispatch queue, local lookups); 20 event types → `NotificationRules` (Q-113); email through `NotificationDispatcher` with retries and a `FAILED` dead letter (Q-112); `notification.created.v1`; auth `GET /internal/users/{id}` |
| P12-T4 | SSE stream with heartbeat + polling fallback; read/read-all idempotent | DONE (S074) — list, read, read-all (§20.16), SSE with `Last-Event-ID` resume and heartbeat catch-up (Q-114), legacy seller feed (Q-116) |
| P12-T5 | Preferences respected; critical email bypasses them | DONE WITH DEFAULT (S079): `notification_preferences` per category, `GET|PUT /api/notifications/preferences` (+ `/api/v1`), checked at intake and on every dispatch attempt; `email.requested.v1` bypasses them (Q-115). Green: `NotificationFlowIT.turnedOffChannelsAreSkipped`, `.anEmailTurnedOffBeforeItsRetryIsNotSent`, `.criticalEmailIgnoresPreferences` |
| P12-T6 | `analytics-service`: dims + `fact_sales`, idempotent on `order_line_id` | DONE (S075) — `V2__analytics_schema.sql` (§21.6 + `fact_users`, `report_files`, `analytics_order_refresh`, `dim_product.stock`, `fact_sales.product_name`); facts upserted on `order_line_id` from order-service's internal order (now with `lines`), refunds spread by `RefundAllocation` (100% branch rule, Q-118) |
| P12-T7 | Event consumers for order/payment/review/product/user/pos with replay safety | DONE (S075) — 17 types on `analytics.domain-events` (`AnalyticsIntake.HANDLED`), claimed in `processed_events`; order and payment events mark a refresh read outside the transaction (Q-117). `review.*` and `product.updated` not consumed (no figure uses them, Q-120) |
| P12-T8 | Daily rollups rebuild per affected day; late refund corrects history | DONE (S075) — `Rollups.rebuild` per touched store and market day, after every order refresh and POS sale or refund (ANA-3) |
| P12-T9 | Seller dashboard composition with per-call timeouts, 30 s cache, `degraded[]` | DONE with one gap (S075) — seller analytics (legacy `period` + v1 range, Q-119), dashboard from the local read model with a 30 s cache, admin overview (Q-120). `balance` is `degraded` until payout-service offers an internal balance route |
| P12-T10 | Admin analytics + async report jobs (CSV/XLSX → object storage → signed URL) | DONE with defaults (S075) — JSON at once, CSV as jobs; no XLSX and no object store: files in `report_files` behind 15-minute HMAC links (Q-121) |
| P12-T11 | `share-service`: OG pages, headers, generic 404, no data leakage | DONE (S076) — legacy `share` module reproduced (Q-122): product and store pages with `/api/v1` aliases, catalog and store read through public routes, one generic `404` page that names nothing, `503` + `no-store` when an upstream is down; `ShareFlowIT` asserts the absence of title and price on the `404` page |
| P12-T12 | `admin-service`: overview (60 s cache), sellers list with metrics, settings read/update | DONE (S076–S078) — overview and sellers list in the legacy shapes, composed from auth, store, payment, promotion and catalog internal routes with `degraded[]` (Q-123); `GET|PUT /api/admin/settings` (+ `/api/v1`) = payout's settings plus `planPrices`, delegated to payout `/internal/admin/payout-settings` and payment `/internal/admin/plan-prices`, each owner validating and auditing its half; a payment failure after payout saved is `503` with `details.saved = payout` (Q-125); store-service follows `subscription.paid.v1` (BUG-044). Feature 69's delivery fee and feature flags are not built (A-1) |
| P12-T13 | Admin command delegation (no cross-schema writes) + `admin_audit_log` in-transaction | DONE with a default (S078) — admin-service writes no other schema; its settings delegate to payout and payment. `admin_audit_log` (§21.5 DDL) is filled from `admin.action.performed.v1`, which auth (user status), catalog (product status, unpublish), store (application review), payout (every `payout_audit` row), promotion (every `promotion_audit` row) and payment (plan prices) append in the command's own transaction; the consumer reads the actor email from auth before its transaction and stores each event once (Q-124). ADMIN-1's audit row and ADMIN-7 green |
| P12-T14 | Analytics backfill from migrated history (P5/P6/P9 data) | NOT BUILT (S075) — no order-service route lists orders to replay, and the P5/P6/P9 migrations have not run; the refresh queue can take any order id once such a list exists |
| P12-T15 | OpenAPI exports for all five services + fixtures | PARTIAL (S073–S076) — `contracts/openapi/support-service.yaml`, `notification-service.yaml`, `analytics-service.yaml`, `share-service.yaml`, `admin-service.yaml` (overview, sellers, settings); fixture `contracts/fixtures/internal/user-response.json` |

Not a numbered task but needed for cut-over, as in P8–P11: the legacy support ETL (`LegacySupportMigration`, profile `migration`, collection `supportcases`) is built and tested (`LegacySupportMigrationIT`) but not yet run on the production copy.

---

## 4. Dependencies and prerequisites

P6, P8, P9, P10, P11 gates. All domain events flowing. Object storage for report exports. SMTP configured (Mailpit locally).

---

## 5. Testing requirements

**Acceptance IDs:**
- `SUPPORT-1 … SUPPORT-4`: buyer case visibility, status transitions incl. `CLOSED` rejection, message authorship, unknown case `404`.
- `NOTIF-1 … NOTIF-4`: one notification per event, duplicate event → one notification, idempotent read, email failure isolated and retried.
- `ANA-1 … ANA-6`: one fact row per line, no duplicate on replay, refund updates + rollup rebuild, seller isolation, admin overview matches DB, `from > to` → `422`.
- `ADMIN-1 … ADMIN-7`: suspend bumps `token_version` + audit row, approve seller + welcome email, reject without reason `422`, unpublish visibility, commission change affects only future payouts, non-admin `403`, settings change audited with before/after.

**Additional mandatory tests:** no admin mutation writes another service's schema (architecture test + review); audit row and command commit or roll back together; SSE reconnect resumes without duplicate delivery; report job lifecycle (`PENDING → RUNNING → DONE`) and signed-URL expiry; share page reveals nothing about a missing product (assert absence of title/price); dashboard degraded mode with analytics of one dependency stopped; analytics replay of a day's events produces an identical read model.

---

## 6. Exit gate (G5)

- [ ] `SUPPORT-*`, `NOTIF-*`, `ANA-*`, `ADMIN-*` green. *(S073: `SUPPORT-1`–`SUPPORT-4` green in `SupportFlowIT` and `SupportStatusPolicyTest`, with `STORE-13`/`STORE-14`. S074: `NOTIF-1`–`NOTIF-4` green in `NotificationFlowIT`. S075: `ANA-1`–`ANA-6` green in `AnalyticsFlowIT`.)*
- [ ] An admin completes a real operating day without the legacy app: approve a seller, suspend a user, unpublish a product, review a slide, create a payout, change settings, read a report — every action audited.
- [ ] Every one of the 14 email templates sent successfully at least once (Mailpit evidence).
- [ ] Analytics backfill reconciles to source counts and money totals.
- [x] Share pages return the correct OG metadata and leak nothing for missing/archived items. *(S076: `ShareFlowIT`.)*
- [ ] No cross-schema write by admin-service (proven).
- [ ] Completion report appended.

---

## 7. Risks and watch items

| Risk | Watch for | Response |
|---|---|---|
| Admin writing domain data directly | a repository from another service's package | command delegation + ArchUnit rule |
| Audit written outside the command transaction | untraceable change | same transaction |
| Analytics joining another schema | coupling reappearing in reports | consume events only; no cross-DB joins |
| Notification storm on replay | duplicate emails | `(eventId, templateCode)` dedupe |
| Dashboard failing whole page | one slow dependency | per-call timeouts + `degraded[]` |
| Share page leaking data | indexed stale/private content | noindex + generic 404 + no title/price for missing |
| SSE scaling | one thread per connection | async servlet, heartbeat, connection cap |

---

## 8. Documentation to update

`DATA_MODEL.md` (all five services' final tables), `EVENT_AND_SAGA_DESIGN.md` (support/dispute flows), `OBSERVABILITY_AND_SLO.md` (dashboards now populated), `open-questions.md` Q-10/Q-16/Q-17, `PROGRESS.md`.

---

## 9. Completion report

`AGENTS.md` §9 template per service (five reports), plus the G5 evidence list.
