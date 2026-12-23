# API Contract Strategy

> **Status:** ACTIVE · **Owner:** Architecture · **Last reviewed:** P0 planning
> **Source:** spec §4.3, §7, §19.5, §19.6, §20 · Normative on conflict: spec §19–§23
> **Audience:** any agent touching a controller, a DTO, a gateway route or an OpenAPI file

---

## 1. The contract problem in one paragraph

An Angular 21 SPA already consumes this API. During migration it must keep working with **zero coordinated frontend release**. Therefore the legacy paths, field names, status codes, error codes and pagination keys are frozen; `/api/v1` is added alongside as the clean, versioned surface. Two contracts coexist temporarily, `/api/v1` is authoritative for new work, and legacy is retired only after telemetry shows no traffic.

> **Since ADR-0028:** Psara's own website is new (Next.js) and uses `/api/v1` only. The legacy contract stays frozen as described here until a separate decision removes it.

---

## 2. Contract rules (normative)

| # | Rule |
|---|---|
| C-1 | Every §20 endpoint exists at its **legacy path** and at its **`/api/v1` alias**. The alias is additive; it never replaces the legacy path during migration. |
| C-2 | Legacy paths reproduce §19.6 shapes exactly: field names, types, `null` vs absent, envelope keys (`products`, `orders`, `reviews`, `total`, `page`, `limit`, `totalPages`). |
| C-3 | Status codes follow §19.5 without deviation. `404` means missing **or not owned**; `403` means wrong role; `409` is a domain conflict; `422` is validation. |
| C-4 | Every error carries a stable upper-snake `code`. Codes are never renamed and never reused with a different meaning. |
| C-5 | Pagination is `page` (**1-based**) + `limit`, with documented defaults and caps (D12). |
| C-6 | Unknown request fields are rejected where the legacy schema was `.strict()` (register, login, order, review). |
| C-7 | `Idempotency-Key` is honoured on all retryable money mutations and required once the client sends it (`409` on payload conflict). |
| C-8 | No base64 in any response. Media is a URL or a media id, at every endpoint, including `/api/v1`. |
| C-9 | Money on legacy paths keeps the legacy numeric representation; on `/api/v1` it is `{"amount":"12.50","currency":"USD"}`. Never a float, never locale-formatted. |
| C-10 | OpenAPI 3.1 is exported per service to `contracts/openapi/<service>.yaml`, committed, and diffed in CI. A breaking change requires the `breaking-api` label and an ADR. |
| C-11 | Deprecation of a legacy path requires `Deprecation` and `Sunset` headers, an entry in §9 below, and telemetry proving zero traffic before removal. |
| C-12 | A feature never gets an endpoint that §20 does not define. If a screen needs data no endpoint returns, it is a `TODO(decision)` and an open question, not an invented route. |

---

## 3. Error envelope: dual mode, one handler

Legacy clients read `error.code`, then `error.message`. `/api/v1` clients get RFC 9457.

**Legacy shape** (default for `/auth/**`, `/api/**` except `/api/v1/**`):

```json
{ "error": { "code": "INSUFFICIENT_STOCK", "message": "Only 3 left in stock",
             "details": { "available": 3, "requested": 5 } } }
```

**`/api/v1` shape:**

```json
{ "type": "https://khmercraft.com/errors/insufficient-stock", "title": "Not enough stock",
  "status": 409, "detail": "Only 3 left in stock", "instance": "/api/v1/orders",
  "code": "INSUFFICIENT_STOCK", "errors": [] }
```

Rules:

- One `GlobalExceptionHandler` per service (base class in `platform-common`), selecting the envelope by **path**, not by `Accept` sniffing.
- `details`/`errors` are omitted when empty — never `null`, never `{}`.
- Stack traces, SQL, service names and internal ids never appear in either shape.
- Validation failures list field-level messages; the field path is the JSON path the client sent.
- The mapping from domain exception → status + code lives in one place per service and has a test per code.

**Status → code conventions**

| Status | Meaning | Examples |
|---:|---|---|
| 400 | malformed request, not a field error | `INVALID_CODE`, `INVALID_RESET_TOKEN`, `CART_EMPTY`, `CANNOT_EDIT`, `SHIFT_ALREADY_OPEN`, `PAYMENT_REQUIRED`, `WRONG_PASSWORD` (change-password, §20.1; P1-T9), `INVALID_SORT_FIELD` (product list; P2), `MISSING_TITLE` (slide submit; P10), `ALREADY_PAID` (slide pay; P10), `INVALID_AMOUNT`, `ORDER_VOIDED`, `ORDER_REFUNDED`, `REFUND_LIMIT_EXCEEDED` (POS; P11, Q-102, Q-104) |
| 401 | no/invalid token, or credentials failed | `INVALID_CREDENTIALS`, `INVALID_REFRESH_TOKEN`, `TOKEN_STALE` |
| 403 | authenticated, wrong role, or inactive/unverified account | `ACCOUNT_INACTIVE`, `EMAIL_NOT_VERIFIED`, `FORBIDDEN` (wrong role; platform-security, Q-28) |
| 404 | missing **or** not owned | `ORDER_NOT_FOUND`, `STORE_NOT_FOUND`, `COLLECTION_NOT_FOUND` (store collections; P3), `PRODUCT_NOT_FOUND`, `IMAGE_NOT_FOUND`, `CART_ITEM_NOT_FOUND`, `ORDER_ITEM_NOT_FOUND`, `ADDRESS_NOT_FOUND`, `USER_NOT_FOUND`, `PAYOUT_NOT_FOUND`, `NOT_FOUND` (payout account review; P9, Q-78) |
| 409 | domain conflict | `INSUFFICIENT_STOCK`, `OUT_OF_STOCK`, `ILLEGAL_TRANSITION`, `ALREADY_IN_STATUS`, `ALREADY_REVIEWED`, `ORDER_NOT_DELIVERED`, `PRODUCT_IN_OPEN_ORDERS`, `SLUG_TAKEN`, `EMAIL_IN_USE`, `ALREADY_REPLIED`, `ORDER_NOT_PAYABLE`, `CASE_CLOSED`, `MEDIA_IN_USE`, `ADDRESS_LIMIT`, `NO_PAYOUT_ACCOUNT`, `PAYOUT_ACCOUNT_UNVERIFIED`, `PAYOUT_IN_PROGRESS`, `NOTHING_TO_PAY`, `PAYOUT_NOT_PENDING` (payouts; P9, Q-78), `SLIDE_NOT_SUBMITTED`, `INVALID_SLIDE_TRANSITION`, `SLIDE_NOT_PAYABLE` (slides; P10, Q-88), `DISCOUNT_CODE_TAKEN` (discounts; P10, Q-96), `ALREADY_REFUNDED`, `VOID_NOT_ALLOWED`, `REGISTER_NUMBER_TAKEN`, `PRODUCT_UNAVAILABLE`, `KHQR_EXPIRED`, `KHQR_NOT_SET_UP` (POS; P11, Q-101…Q-104) |
| 413/415 | upload rejected | `FILE_TOO_LARGE`, `UNSUPPORTED_MEDIA_TYPE` |
| 422 | validation | `VALIDATION_ERROR` |
| 423 | locked | `ACCOUNT_LOCKED` |
| 429 | rate limited | `RATE_LIMITED` (+ `Retry-After`) |
| 500 | unexpected | `INTERNAL_ERROR` (no detail leakage) |
| 502/503 | dependency failure / feature unavailable | `PAYWAY_REQUEST_FAILED`, `PAYMENT_UNAVAILABLE`, `EMAIL_NOT_CONFIGURED`, `OAUTH_NOT_CONFIGURED`, `UPSTREAM_UNAVAILABLE` (gateway; Q-61) |

`KHQR_NOT_SET_UP` moved from 503 to **409** in P11: §20.10 and the legacy POS test answer `409` when a store has no Bakong account and PayWay is off, and no other code used it.

---

## 4. Gateway routing and the rewrite hot spots

Routes match **exact contract paths**, not prefixes (P13-T1, Q-127). The gateway reads `gateway-routes.yml`, generated from `contracts/openapi/<service>.yaml`, and sends each path to the one service whose contract declares it, unchanged (no rewrite, Q-60), behind that service's off-by-default switch. A test fails when the file and the contracts differ, or when two services declare paths one request could match, so route order does not matter and the shared families below need no rewrite rules. A path no contract declares stays on the legacy upstream. `RouteMapIT` sends every contract path through the gateway with every switch on and checks the service that answers; the two families below are also checked by name.

**`/api/sellers/**` splits across five services:**

| Incoming path | Routed to |
|---|---|
| `/api/sellers/stores`, `/api/sellers/stores/{id}` | store |
| `/api/sellers/my-stores`, `POST /api/sellers/my-stores`, `/my-stores/{id}`, `/my-stores/{id}/profile` | store |
| `/api/sellers/my-stores/{id}/orders`, `/customers` | order |
| `/api/sellers/my-stores/{id}/reviews` | review |
| `/api/sellers/my-stores/{id}/pos/**` | pos |
| `/api/sellers/my-stores/{id}/promotions` | promotion |
| `/api/sellers/my-stores/{id}/support-cases/**`, `/api/support-cases` (buyer) | support |
| `/api/sellers/my-stores/{id}/finance` | payout (not built: stays on legacy, ISS-027) |
| `/api/sellers/my-stores/{id}/analytics`, `/notifications` | analytics / notification |
| `/api/sellers/apply` | store |
| `/api/seller/dashboard` (legacy prefix) | analytics |

**`/api/products/**` has one sub-path that belongs to another service:**

| Incoming path | Routed to |
|---|---|
| `/api/products`, `/api/products/{id}`, `/api/products/mine`, `/api/products/{id}/image` | catalog |
| `/api/products/{id}/reviews` | **review** (feature 23 — reviews are a separate call so the detail payload stays cacheable) |

**`/api/admin/**` is a BFF:** reads may be served by admin-service read models, but mutations **must** delegate to the owning service (product status → catalog, user status → auth, payout settings → payout, seller approval → store). Admin-service never writes another schema.

Admin routes already served by their owning service go there directly until admin-service composes them: `/api/admin/users` (auth), `/api/admin/categories` and `/api/admin/products` (catalog), and since P12 `/api/admin/support-cases/**` (support: queue, status change, reply; Q-109). admin-service serves `/api/admin/overview`, `/api/admin/sellers` and `/api/admin/settings` (P12-T12, Q-123, Q-125).

Also explicit: `/api/sellers` (directory) belongs to **store-service**, while `/api/products` (listing) belongs to **catalog-service** — the legacy names are misleading and the split is what makes the legacy path preserve working.

Full table: spec §20.15 and `platform-services/gateway/src/main/resources/gateway-routes.yml`; tests `GatewayRouteTableTest`, `RouteMapIT` (P13-T1/T2).

---

## 5. Legacy quirks that must be preserved

These look like bugs. They are the contract. Changing them silently breaks the client.

| Quirk | Behaviour to preserve | Source |
|---|---|---|
| Auth token in the body twice | return the JWT as both `token` and `accessToken`, plus set `khmercraft_access` / `khmercraft_refresh` cookies | §19.6 |
| Registration starts no session | `POST /register` → `201 {message,email}` only; the session begins at `verify-email` | §20.1 |
| Seller registration does start a session | and returns the created store so the dashboard can redirect | §20.1 |
| Product list item | `image: null` with `hasImage`; `images` and `variants` are present and always empty | §19.6, CAT-10, Q-62 |
| Product detail variant | `image` and `imageUrl` with the same value on legacy paths | Q-62 |
| Product list `totalPages` | `1`, not `0`, when nothing is found | legacy source |
| `appliedFilters` | echoes the requested `sort` even when a collection decides the order; `priceMax` shows the `under-5` cap | legacy source, CAT-7 |
| Owner store view of an unknown id | `GET /api/sellers/my-stores/{id}` is `404` for a missing and for a foreign store alike | BR-56 |
| `collection=handmade-crafts` or `agro-products` | replaces a `category` filter in the same request | legacy source |
| Order creation always `201` | including COD; the client then calls the payment checkout for `ABA_PAYWAY` | §20.4 |
| Order id lookup | `:id` accepts the UUID **or** the `KC-…` order number, in both `GET` and `PATCH` | §20.4 |
| Seller order rows | include `myItems[]`, `myTotal`, `availableActions[]`; buyer rows omit them | §20.4 |
| `isPaid` on a slide | means *no payment required*, not *has been paid* | BR-47 |
| Promotion lists | `GET /promotions/active`, `GET /promotions/campaigns`, `GET /slides/my`, `GET /admin/slides`, `PUT /admin/slides/reorder` and the seller discount list are bare **arrays**, not envelopes | §20.9, legacy client (Q-87) |
| Slide delete | `{success:true, deleted:true}` | Q-87 |
| Slide pay (P10) | the slide plus `payment {paymentId, tranId, amount, qrString, deeplink, expiresAt…}` while unpaid; never `qrImage` | Q-88, A-15 |
| Curated `BRAND_ADS` slides | carry `isDefault: true` and a string `id` (`default-lv`…), not a UUID | BR-49, Q-95 |
| `POST /subscriptions/upgrade` | can only downgrade to `STARTER`; paid plans answer `400 PAYMENT_REQUIRED` | BR-29 |
| Payment callback | always `200`, even for an unknown `tran_id` | §20.5 |
| Store creation with a plan | persisted plan stays `STARTER`; requested plan echoed as `pendingPlan` | §20.7 |
| Directory listing | includes unverified stores with `isVerified: false` | STORE-1 |
| `GET /orders/my-orders` | validates `status` but does not filter on it — filtering is a permitted *fix*; document whichever you ship | §20.4 |
| Payout account number | masked `•••• 1234` except in the owner's own full view | §19.6 |
| Discount `status` | computed at read time (`EXPIRED`/`SCHEDULED`/`ACTIVE`), stored value ignored for display | §20.9 |
| POS current shift | `GET /pos/shift` answers `200` with a JSON `null` body when no shift is open | §20.10 |
| POS order rows (P11) | `total` is the text `"$12.50"` next to `totalAmount` on legacy paths only; `orderStatus` is `DELIVERED`, `PENDING` (KHQR not paid) or `CANCELLED` (voided); `buyerName` is `Walk-in Customer` when none was given | legacy client, Q-102 |
| POS refund and register lists | `GET /pos/refunds` and `GET /pos/registers` are bare **arrays** | §20.10 |
| POS KHQR (P11) | `generate` and a KHQR sale return `qrString` and `tranId`, never `qrImage`; `check` answers `PENDING` with `manual: true` for a Bakong KHQR where legacy said `MANUAL_CONFIRMATION` | A-15, Q-103 |
| POS void (P11) | a repeated void answers `200` with the voided sale (legacy `400 ALREADY_VOIDED`) | Q-104 |
| Support case list (P12) | `GET …/support-cases` on the legacy path is a bare **array** of every case with its `messages`, newest activity first; `status`, `page`, `limit` apply only when given. `/api/v1` answers a page | §20.11, Q-107 |
| Support reply (P12) | the legacy path accepts `{text}` (the legacy client) as well as `{message}` and answers **`200`**; `/api/v1` answers `201`. A seller's reply sets `IN_PROGRESS`, as legacy did | Q-107, Q-109 |
| Support case numbers (P12) | `CASE-YYYY-NNNN`; a foreign or unknown case is `404 NOT_FOUND` (the legacy code), a foreign store `404 STORE_NOT_FOUND`; message names are "Store Owner"/"Psara Support"/"Customer" until auth has a user lookup | STORE-13, Q-110, Q-111 |
| Notification list (P12) | `GET /api/notifications` and `/api/v1/notifications` answer the same `{notifications[],unreadCount,total,page,limit,totalPages}` (page 1-based, limit 20, at most 100; below 1 → `422`); `unreadOnly=true` filters and `total` counts the filter | §20.16, Q-116 |
| Notification read marks (P12) | `PATCH …/{id}/read` → `{read:true}`, idempotent, keeps the first `readAt`; another user's or an unknown id `404 NOT_FOUND`. Read-all is **`POST`** (§20.16; §5.10 said `PATCH`) → `{updated:n}` | NOTIF-3, Q-116 |
| Notification stream (P12) | `GET …/stream`, `text/event-stream`: events named `notification` with `id` = notification id and `data` = the list item, a comment line every 25 s; `Last-Event-ID` resumes without repeats; a full instance answers `429 RATE_LIMITED` and the client polls every 60 s | §20.16, Q-114 |
| Seller notification feed (P12) | `GET /api/sellers/my-stores/{storeId}/notifications` (+ `/api/v1`) is a bare array of the 20 newest `{id,type,icon,title,message,date,read}` about the store; a store the caller does not own `404 STORE_NOT_FOUND` | §5.10, Q-116 |
| Notification preferences (P12, S079) | `GET|PUT /api/notifications/preferences` (+ `/api/v1`), not in §20.16: `{preferences:[{type,emailEnabled,inAppEnabled}]}` for the six categories `ORDER`, `ADVERTISEMENT`, `FINANCE`, `SUPPORT`, `REVIEW`, `STORE`; `PUT` changes only the flags given, all or nothing; an empty list, an unknown or repeated type, or an entry setting neither flag is `422 VALIDATION_ERROR` | §5.10, Q-115 |
| Seller analytics (P12) | `GET /api/sellers/my-stores/{storeId}/analytics?period=` keeps the legacy shape (`totalSales`/`aov`/channels as `"$x.xx"` text, `rawTotalSales` a number, top 5 products); `GET /api/v1/...?from=&to=` answers totals, a daily series and top products in market days, money as `MoneyResponse`, 30 days by default and at most 366; a reversed, malformed or longer range `422 VALIDATION_ERROR` with the field; another seller's store `404 STORE_NOT_FOUND` | §20.7, §5.15, Q-119 |
| Seller dashboard (P12) | `GET /api/seller/dashboard` and `/api/v1/seller/dashboard` → `{storeId, salesToday, sales30d, ordersByStatus, lowStock[], recentOrders[], balance, degraded[]}`; money a number on the legacy path and `MoneyResponse` on v1 (C-9); `balance` null with `degraded:["balance"]` until payout offers it; cached 30 s per store; no store `404 STORE_NOT_FOUND` | §20.16, Q-120 |
| Admin analytics (P12) | `GET /api/v1/admin/analytics` → users, stores, products, orders and revenue counts (`MoneyResponse`); admin only | §5.15, ANA-5, Q-120 |
| Admin reports (P12) | `GET /api/admin/reports` (+ `/api/v1`) with `type`, `from`, `to`, `format`: JSON → `200 {type,from,to,columns,rows}`, CSV → `202 {jobId}`; `POST /api/v1/admin/reports` always `202`; `GET …/{jobId}` → status and, when `DONE`, a 15-minute signed `downloadUrl`; the download needs no token and a wrong or expired link is `404`; `from` after `to` `422` | §20.13, ANA-6, Q-121 |
| Admin overview and sellers (P12) | `GET /api/admin/overview` and `GET /api/admin/sellers?billing=&q=&storeIds=&page=&limit=` (+ `/api/v1`) in the legacy `admin.service.ts` shapes, composed by admin-service; a service that does not answer leaves its fields null and is named in `degraded[]`; the overview is kept 60 s when complete; sellers answer `503 UPSTREAM_UNAVAILABLE` when store-service is down; money a number on the legacy paths and `MoneyResponse` on v1 (C-9); ADMIN only | §20.13, Q-123 |
| Admin settings (P12) | `GET|PUT /api/admin/settings` (+ `/api/v1`): payout's settings view plus `planPrices {STANDARD, PREMIUM}`; the body is payout's settings body plus `planPrices` (more than 0, at most 10000); `422` from either owner passed on; payout saved but prices not is `503` with `details.saved = payout`; money a number on the legacy path and `MoneyResponse` on v1 (C-9), `commissionRate` a percentage; ADMIN only | §20.13, feature 69, Q-125 |
| Share pages (P12) | `GET /api/share/product/{id}` and `/api/share/store/{idOrSlug}?category=&sub=` (+ `/api/v1`) answer HTML, never JSON: `200` Open Graph page (`max-age=300`), one generic `404` page for anything missing or malformed (`max-age=60`), `503` page with `no-store` when catalog or store is down; always `X-Robots-Tag: noindex`, `Referrer-Policy: no-referrer` | §5.16, §20.14, Q-122 |

Recording a change to any of these requires an ADR and a frontend coordination note.

---

## 6. OpenAPI and client generation

- `springdoc-openapi` per service; `/v3/api-docs` and `/swagger-ui` are **non-production only** (spec §20.14). Both are off by default in the service configuration; a non-production environment opts in with `API_DOCS_ENABLED=true` (and `SWAGGER_UI_ENABLED=true`).
- The gateway aggregates docs for convenience; the aggregated doc is not a contract — the per-service export is. Since P13-T6 the gateway serves the committed exports at `/v3/api-docs/<service>` and their list at `/v3/api-docs/swagger-config`, only with `GATEWAY_API_DOCS_ENABLED=true` (off by default, Q-131); it never routes a service's own `/v3/api-docs`.
- Tags per bounded context; every operation documents: auth requirement, idempotency header, error codes with examples, and whether it is legacy, `/api/v1`, or both.
- Exports are committed to `contracts/openapi/`. The CI diff fails a breaking change (removed path, removed/renamed field, narrowed type, new required request field, changed status) unless the PR carries `breaking-api`.
- The export is generated from the running service, not hand-written: `OPENAPI_CONTRACT_EXPORT=true ./mvnw -pl services/auth-service -am verify -Dit.test=OpenApiContractIT -Dtest=NoSuchUnitTest -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true` rewrites `contracts/openapi/auth-service.yaml`. Without that variable the same test compares the committed file with the served `/v3/api-docs` document and fails when they differ, so a controller change cannot land without its contract. `servers` is replaced by the gateway URL (it would otherwise carry the random test port); paths, operations, schemas and descriptions are compared. springdoc assumes `200` for a `ResponseEntity` handler, so any other success status needs `@ApiResponse`; `successStatusesFollowTheSpec` pins those operations.
- Golden response fixtures live in `contracts/fixtures/<service>/` and are asserted field by field against live responses (key sets and JSON types, values ignored). `contracts/fixtures/auth/` covers every auth response shape; `contracts/fixtures/catalog/` covers the product list and detail in both path families, the category tree and both error envelopes; `contracts/fixtures/store/` and `contracts/fixtures/cart/` cover stores and carts; `contracts/fixtures/promotion/active-slides-response.json` covers the array-shaped `GET /api/promotions/active` response. All JSON fixtures are syntax-verified and invariant-checked in `scripts/ci/verify-contracts.sh` and `ContractSuiteTest`.
- Error responses are added to the document by `platform-security` (`ErrorResponseDocumentation`): name the `ErrorCode` in the `description` of an operation, and the export gets that status, the error schema of the path family and an example made by the renderer that answers real requests. A public operation needs `@SecurityRequirements`, or the CI lint fails.
- TypeScript client generation from the aggregated spec is permitted once the contract is stable; it never becomes the source of truth.
- Async contracts (events) live in `contracts/asyncapi/khmercraft-events.yaml` as JSON Schema inside an AsyncAPI document; producer and consumer tests check against it (`EVENT_AND_SAGA_DESIGN.md` §13).

---

## 7. Versioning and evolution

| Change type | Allowed without a version bump? | Requires |
|---|---|---|
| Add an optional response field | Yes | Contract test update |
| Add an optional request field | Yes, if the legacy strict schema does not reject it | `422` behaviour check |
| Add a new endpoint | Yes | Phase amendment + §20 gap note |
| Rename a field, change a type, remove a field, change a status code | **No** | ADR + `breaking-api` + frontend coordination |
| Change an error `code` | **No** | ADR + client update |
| Change pagination defaults or caps | Only if the legacy behaviour is unchanged | Documented in the endpoint |
| Change an event payload | **No** | New `.vN` suffix, both versions run during overlap |

Semantic versioning applies to the platform release, not to individual endpoints; endpoint compatibility is governed by C-1…C-12 and the OpenAPI diff gate.

---

## 8. Contract testing

- **OpenAPI diff** on every PR: breaking change fails unless labelled and ADR-backed.
- **Pact (or equivalent consumer-driven tests):** undecided (`Q-01`, `Q-134`); no Pact broker runs in CI yet (`contracts/pact/.gitkeep`). Until the owner resolves the tool and canonical pairs (`TEST_STRATEGY.md` §5 vs `Q-01`), shared internal fixtures (`contracts/fixtures/internal/`) and OpenAPI diff + golden fixtures cover the compatibility contract in CI.
- **Route contract tests** at the gateway: every rewrite in §4 has a test asserting the target service, and `/internal/**` is rejected externally.
- **Internal endpoints** are not in the OpenAPI export. `contracts/fixtures/internal/` holds one answer per internal endpoint. The owner is tested against it, and the caller's tests use the same file as the stand-in answer, so a change breaks one of the two builds.
- **Golden response fixtures** for the legacy shapes in §5, compared field by field, so an accidental rename fails loudly.

Detail: [`../quality/TEST_STRATEGY.md`](../quality/TEST_STRATEGY.md) §5.

---

## 9. Deprecation ledger

Legacy paths are removed only when: (a) the frontend has migrated, (b) telemetry shows zero traffic for 14 consecutive days, (c) the removal is recorded here with a date and an ADR reference.

| Legacy path family | Replacement | Sunset status |
|---|---|---|
| `/auth/*` (outside `/api`) | `/api/v1/auth/*` | Not started — required for client compatibility through v1. Headers ready since P13-T11, off (`GATEWAY_DEPRECATION_ENABLED`, Q-130) |
| `/api/**` legacy shapes | `/api/v1/**` | Not started. Headers ready since P13-T11, off; only paths with an `/api/v1` twin are marked (media and payment have none, Q-130) |
| `ABA_DEMO`, `STRIPE_SANDBOX` payment methods | — | Enum values retained for history only; never offered at checkout |
| `POST /promotions/slides/:id/pay` (marks paid without charging) | payment-service settlement | P10: the path stays, but by default it opens a PayWay payment and `isPaid` is set only from `payment.succeeded.v1` (Q-88). The no-charge behaviour remains only as `SLIDE_PAYMENT_MODE=LEGACY_NO_CHARGE`, non-production (BR-47, Q-09, TD-017) |

---

*This document is the human-readable half of the contract; `contracts/openapi/` is the machine-readable half. They must agree, and CI proves it.*
