# Phase P2 — Catalog Read Path (`catalog-service`)

> **Status:** READY (P1 DONE 2026-12-15) · **Milestone:** M2 · **Gate:** G2 · **Depends on:** P1 · **Effort:** ~12 person-weeks
> **Spec:** §5.3, §19.3 (BR-38…BR-45), §20.2, §21.2, §22.1 (P2), §22.2 (CAT)
> **Services:** `catalog-service` (read side)

---

## 1. Objective

Serve public browsing — list, search, filter, sort, detail, image, taxonomy — from the new stack, with **no base64 in any response** and a payload inside the 250 KB budget. This is the phase that removes the marketplace's single worst performance defect.

Writes stay on the legacy API until P7.

---

## 2. Scope

### 2.1 Endpoints

| Method | Path | Notes |
|---|---|---|
| GET | `/api/products` | `search, category, subcategory, storeId, location, collection, priceMin, priceMax, sort, page, limit, status`; envelope `{products,total,page,limit,totalPages,appliedFilters}` |
| GET | `/api/products/{idOrSlug}` | detail + `related[]`; accepts UUID **or** slug |
| GET | `/api/products/{id}/image` | image bytes or `302` to the CDN |
| GET | `/api/categories` | tree with `productCount`, subcategories |
| GET | `/api/sellers` | directory derived from active products, sorted by `soldCount` |

`GET /api/products/{id}/reviews` is routed to review-service in P8; in P2 it returns an empty, contract-shaped list only if the gateway needs it — otherwise it stays on legacy.

### 2.2 Business rules
BR-38 (defaults, `limit` 12, max 60), BR-39 (closed sort whitelist), BR-40 (case-insensitive substring search with escaped metacharacters), BR-41 (category/location match name or slug), BR-42 (collection semantics: `handmade-crafts`, `agro-products`, `under-5`, `best-sellers`, `new-arrivals`, `top-picks`), BR-44 (UUID or slug lookup), BR-45 (slug rules).

### 2.3 Schema
`products`, `product_images`, `product_variants`, `categories` (§6.2) with the §21.1 corrections (`CHECK price > 0`, `stock >= 0`, `sold_count >= 0`), plus `outbox_events`. Search support: `search_vector tsvector` + GIN index, trigram index for `name`.

### 2.4 Events
**Publish:** none required to read; `product.*` publishing is wired here and exercised in P7.
**Consume:** `review.aggregate.updated.v1` (rating/reviewCount) — handler idempotent, no-op until P8 produces events.

### 2.5 Cross-service calls
`store-service` is not ready (P3). Store name is read from the denormalised `products.store_name` column, which the legacy ETL populates. Do not add a synchronous dependency that P3 would have to undo.

---

## 3. Tasks

| ID | Task |
|---|---|
| P2-T1 | Flyway migrations: products, product_images, product_variants, categories, outbox |
| P2-T2 | Seed taxonomy + catalogue from spec §22.3 (idempotent, dev-profile) |
| P2-T3 | `Product`, `ProductImage`, `ProductVariant`, `Category` entities; `ProductStatus` enum |
| P2-T4 | ETL: Mongo products → catalog schema, `legacy_id` preserved, base64 extracted to files for P7 media import |
| P2-T5 | List query with `Specification` predicates; closed sort whitelist; page/limit validation (`422` outside caps) |
| P2-T6 | Search: escaped substring match over name/description/category/sellerName; never a regex pattern |
| P2-T7 | Collection expansion + `under-5` price cap (BR-42) |
| P2-T8 | Detail by UUID or slug (+ `related`) |
| P2-T9 | Image endpoint: serving/redirect strategy; `404 IMAGE_NOT_FOUND` |
| P2-T10 | Category tree with counts; only active categories with ≥1 published product |
| P2-T11 | Sellers directory projection from active products |
| P2-T12 | Summary DTO enforcement: no `images` array in list items, `image:null` + `hasImage` |
| P2-T13 | `review.aggregate.updated.v1` consumer skeleton (idempotent, feature-flagged off until P8) |
| P2-T14 | Shadow-read harness comparing new vs legacy responses |
| P2-T15 | OpenAPI export + response-size assertion in the contract test |

---

## 4. Dependencies and prerequisites

P1 gate. Postgres with the catalog schema/role. Legacy Mongo read access for the ETL. Contract fixtures for the legacy product shapes.

---

## 5. Testing requirements

**Acceptance IDs:** `CAT-1 … CAT-10` all green.
- CAT-1 paging (12 of 30, `totalPages=3`); CAT-2 `limit=1000` → `422`; CAT-3 mixed-case search across four fields; CAT-4 `.*` is literal; CAT-5/6 sort ordering; CAT-7 `under-5` caps a higher `priceMax`; CAT-8 slug and UUID produce identical payloads; CAT-9 `DRAFT` detail is `404` anonymously; CAT-10 no base64, `image` is URL or null.

**Additional mandatory tests:** filter matrix (category/subcategory/storeId/location/collection/min-max price); page beyond the last returns an empty list, not an error; unknown sort field → `400`; `page=0` → `422`; N+1 assertion (query count independent of page size); payload size < 250 KB for 24 items; `appliedFilters` echoes effective values (including the `under-5` cap).

---

## 6. Exit gate (G2, joint with P3 and P7-media)

- [ ] `CAT-1 … CAT-10` green.
- [ ] Shadow-diff vs legacy < 0.1% mismatch, all remaining diffs explained (ordering ties are acceptable and listed).
- [ ] Response-size evidence recorded: 24-item page in KB, before/after.
- [ ] No `data:` string in any response body (automated assertion).
- [ ] Search behaves for Khmer and English input on the golden query set.
- [ ] Query-count assertion green.
- [ ] OpenAPI committed; legacy shapes match §19.6 field for field.
- [ ] Completion report appended.

---

## 7. Risks and watch items

| Risk | Watch for | Response |
|---|---|---|
| Base64 leaking into DTOs | `image`/`images` holding data URIs | DTO test asserting URL-or-null; P7 finishes the media move |
| Search as regex | `.*` or `[` causing errors/slow queries | escape helper with a unit test |
| Sort injection | dynamic `ORDER BY` from a client string | whitelist map, unknown → `400` |
| Khmer tokenisation weakness | poor recall for Khmer queries | trigram matching; OpenSearch deferred (D10) |
| `productCount` computed per request | slow category endpoint | single grouped query, cached briefly |
| ETL losing legacy ids | broken support links | `legacy_id` unique + reconciliation counts |

---

## 8. Documentation to update

`DATA_MODEL.md` (final catalog columns/indexes), `API_CONTRACT_STRATEGY.md` (any quirk found), `open-questions.md` (Q-15 if the sellers-directory ownership is challenged), `PROGRESS.md`.

---

## 9. Completion report

Append the `AGENTS.md` §9 template: endpoints, BR-38…BR-45, tests, `CAT-1…CAT-10` green, migrations, shadow-diff numbers, payload size, contract diff, verification result.
