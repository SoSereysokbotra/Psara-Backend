# Phase P7 — Store Write Path and Media (`store-service`, `catalog-service` writes, `media-service`)

> **Status:** IN_PROGRESS (S069, 2026-12-22; `media-service`, `catalog-service` writes & `store-service` writes implemented; exit gate awaits live legacy data import/reconciliation) · **Milestone:** M2 (media) / M4 (writes) · **Gate:** G2 (media) + G4 (writes) · **Depends on:** P3, P2 · **Effort:** ~12 person-weeks
> **Spec:** §5.2, §5.3, §5.14, §19.3 (BR-43…BR-45, BR-57), §20.2 (writes), §20.7, §20.8, §20.16 (media), §21.3, §22.1 (P7), §22.2 (STORE-5…16, MEDIA-1…5)
> **Services:** `media-service`, `store-service` (writes), `catalog-service` (writes + stock)

---

## 1. Objective

Let sellers actually operate: upload images, create and manage their store, products, categories, collections and warehouses — with ownership enforced by `404` and images stored as objects, not base64. This phase also closes the marketplace's original data defect permanently.

---

## 2. Scope

### 2.1 Endpoints

**Media:** `POST /api/media/presign`, `POST /api/media/{id}/complete`, `GET /api/media/{id}`, `DELETE /api/media/{id}`; internal `GET /internal/media/{id}`, `POST /internal/media/from-data-uri` (migration only).

**Store writes:** `POST /api/sellers/my-stores`, `PUT /api/sellers/my-stores/{storeId}/profile`, `POST /api/sellers/apply`, `GET|PATCH /api/sellers/apply/{id}` (admin), category CRUD + reorder + subcategories, collection CRUD, warehouse CRUD, `PATCH /api/admin/stores/{id}/verification` (if surfaced).

**Catalog writes:** `POST|PATCH|DELETE /api/products`, `GET /api/products/mine`, `PATCH /api/products/{id}/stock` (internal/admin path), `PATCH /api/admin/products/{id}/status`, `POST /api/admin/products/{id}/unpublish`, admin categories `GET|POST|PATCH|DELETE /api/admin/categories`.

### 2.2 Business rules
BR-43 (seller fields server-derived), BR-44 (UUID/slug lookup), BR-45 (slug uniqueness + suffixing), BR-57 (archive blocked by open orders → `409 PRODUCT_IN_OPEN_ORDERS`), plus store rules: `subscriptionPlan` always persisted `STARTER` with `pendingPlan` echoed (§20.7), slug collision suffixing, exactly one default warehouse, role flip to `SELLER` only when the onboarding body includes a plan or payment method (with cookies reissued).

### 2.3 Schema
`media_assets`, `media_variants`, `upload_sessions` (§21.3). Store write columns already exist from P3; add only what §21.8 justifies. Catalog adds no new tables beyond `products`/images/variants already migrated in P2.

### 2.4 Events
**Store:** `store.created.v1`, `store.updated.v1`, `store.approved.v1`, `store.rejected.v1`.
**Catalog:** `product.created.v1`, `product.updated.v1`, `product.archived.v1`, `stock.decremented.v1`, `stock.restored.v1`.
**Media:** `media.ready.v1`.
**Consume:** `media.ready.v1` (catalog/store attach), `store.updated.v1` (catalog denormalised name).

### 2.5 Cross-service calls
`GET /internal/media/{id}` (status must be `READY` before a product may reference it); `GET /internal/orders/open-for-product/{productId}` (BR-57, read-only); `GET /internal/stores/{id}` (catalog write). All with timeouts + breakers. **Fail-closed** for BR-57: if order-service is unreachable, archiving is refused with `503` rather than risking an archive over an open order.

---

## 3. Tasks

| ID | Task |
|---|---|
| P7-T1 | `media-service`: migrations, presign (S3/MinIO), validation (MIME/size/dimension, SVG rejected), EXIF strip |
| P7-T2 | Variant generation `thumb`/`card`/`full` (640 max, 220 thumb, quality ~70), CDN URL, `media.ready.v1` |
| P7-T3 | Media delete with `MEDIA_IN_USE` guard; soft delete + async object removal |
| P7-T4 | Legacy import: decode base64 → upload → replace fields; drop `legacy_data_uri` |
| P7-T5 | `catalog-service` write endpoints with ownership `404`, slug uniqueness, validation (§20.2 payload rules) |
| P7-T6 | Product create/edit with optimistic locking (`version`) → conflicting edit `409` |
| P7-T7 | Archive path: BR-57 open-order check (fail-closed), `status=ARCHIVED`, never hard delete |
| P7-T8 | Stock adjustment endpoint with the same conditional-update discipline |
| P7-T9 | Admin product moderation: list, unpublish with reason (seller-visible) |
| P7-T10 | Admin categories: tree with inactive, create (slug immutable), patch, deactivate cascade — never delete |
| P7-T11 | Store create + profile update; role flip + cookie reissue when onboarding includes a plan/payment method |
| P7-T12 | Seller application submit + admin decision (`UNDER_REVIEW`/`APPROVED`/`REJECTED`/`SUSPENDED`), rejection reason required |
| P7-T13 | Store category CRUD, reorder, subcategories; collection CRUD; warehouse CRUD with single-default rule |
| P7-T14 | Event consumers: `media.ready`, `store.updated` (denormalised name), `review.aggregate.updated` (already stubbed in P2 — enable) |
| P7-T15 | Search index/`search_vector` maintenance on product writes |
| P7-T16 | OpenAPI exports + fixtures for product/store/media writes |

---

## 4. Dependencies and prerequisites

P2 and P3 gates. MinIO running; CDN/base URL configured. `order-service` `open-for-product` endpoint from P5 is now available (P7 depends on P5 for BR-57 only — if P5 is not done, archive stays on legacy).

---

## 5. Testing requirements

**Acceptance IDs:** `STORE-5 … STORE-16`, `MEDIA-1 … MEDIA-5`.
- STORE-5 body `sellerId` rejected/ignored, server sets owner; STORE-6 foreign product `404`; STORE-7 archive with an open order → `409`; STORE-8 empty profile body `422`; STORE-9 second default warehouse clears the previous one atomically; STORE-10 reorder with unknown id `422`; STORE-11 category delete removes subcategories, unlinks products (never deletes them); STORE-12 collection with foreign products `422`; STORE-13 case creation from P12 (assert contract only if in scope); STORE-14 reply to a closed case belongs to P12.

**Additional mandatory tests:** slug collision → `-2`/`-3`; product create with an unready media id → `409`/`422`; upload rejection matrix (oversized, wrong MIME, double extension, SVG, polyglot); presign expiry; archive fail-closed when order-service is down (`503`); optimistic-lock conflict `409`; single-default warehouse concurrency; `pendingPlan` echo with persisted `STARTER`; opening hours come in weekday order (TD-016, from P3); role flip reissues cookies exactly once.

---

## 6. Exit gate (G2 media items + G4 write items)

- [ ] `STORE-5 … STORE-12`, `MEDIA-1 … MEDIA-5` green.
- [ ] No response anywhere contains a `data:` URI (automated assertion across all endpoints).
- [ ] Legacy base64 fully migrated; the `legacy_data_uri` column dropped.
- [ ] S3/MinIO holds the exact expected object count after import (reconciliation evidence).
- [ ] Upload security matrix green; EXIF stripped (verified on a real file).
- [ ] Archive fail-closed demonstrated with order-service stopped.
- [ ] Completion report appended.

---

## 7. Risks and watch items

| Risk | Watch for | Response |
|---|---|---|
| Base64 surviving somewhere | `data:` in a list response | global assertion test |
| Media referenced before READY | broken images | internal status check + test |
| BR-57 check on a stale cache | archiving a product in an open order | fail-closed + read-only query |
| Slug collisions under concurrency | `SLUG_TAKEN` at an awkward moment | unique index + retry loop with suffix |
| Store create granting a paid plan | free premium accounts | persisted `STARTER` + `pendingPlan` test |
| Two defaults after concurrent updates | ambiguous warehouse | transaction + partial unique index |
| Media deletion orphaning products | broken product pages | `MEDIA_IN_USE` + async removal |

---

## 8. Documentation to update

`DATA_MODEL.md` (media tables, dropped legacy columns), `API_CONTRACT_STRATEGY.md` (product payload rules), `SERVICE_CATALOG.md` (write-side ownership), `open-questions.md` Q-07/Q-09 if touched, `PROGRESS.md`.

---

## 9. Completion report

`AGENTS.md` §9 template with media and write endpoints, BR-43…BR-45/BR-57, tests, `STORE-5…12` + `MEDIA-1…5`, migrations, events, base64 elimination evidence, contract diff, verification.
