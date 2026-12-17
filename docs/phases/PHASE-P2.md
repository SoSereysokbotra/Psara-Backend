# Phase P2 — Catalog Read Path (`catalog-service`)

> **Status:** DONE (2026-12-16; production-data run moved to the cutover, ADR-0024; G2 still needs P3 and P7-media) · **Milestone:** M2 · **Gate:** G2 · **Depends on:** P1 · **Effort:** ~12 person-weeks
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
| GET | `/api/sellers` | **moved to P3** (P3-T13): the directory belongs to store-service (Q-15) |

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
| P2-T11 | Sellers directory projection from active products. **Moved to P3-T13** (Q-15, ISS-020) |
| P2-T12 | Summary DTO enforcement: no photos in list items, `image:null`, `images:[]` and `hasImage` (Q-62) |
| P2-T13 | `review.aggregate.updated.v1` consumer skeleton (idempotent, feature-flagged off until P8) |
| P2-T14 | Shadow-read harness comparing new vs legacy responses |
| P2-T15 | OpenAPI export + response-size assertion in the contract test |
| P2-T16 | Gateway route for catalog read paths (`GET /api/products`, `/{idOrSlug}`, `/{idOrSlug}/image`, `/api/categories` and `/api/v1` aliases) behind `GATEWAY_CATALOG_ROUTE_ENABLED` (off by default, ISS-019) |

**State (S056):** T1 to T10 and T12 to T15 are complete. T11 moved to P3. T4 and T14 have run against the real legacy application with its demo data; see the evidence in §6.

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

- [x] `CAT-1 … CAT-10` green.
- [x] Shadow-diff vs legacy < 0.1% mismatch, all remaining diffs explained (ordering ties are acceptable and listed). *Met on the legacy application with its demo data: 834 reads, 0 mismatches. The run on production data moved to the cutover by [ADR-0024](../decisions/ADR-0024-catalog-production-data-at-cutover.md).*
- [x] Response-size evidence recorded: 24-item page in KB, before/after. *(15.6 KB; table below)*
- [x] No `data:` string in any response body (automated assertion). *(`CatalogResponseContractIT`; the database refuses one as well)*
- [x] Search behaves for Khmer and English input on the golden query set. *(`CatalogReadIT.goldenSearchesFindTheKnownNumberOfProducts`; 22 more searches in the shadow run)*
- [x] Query-count assertion green.
- [x] OpenAPI committed; legacy shapes match §19.6 field for field. *(`OpenApiContractIT`, `contracts/fixtures/catalog`; the file is in the working tree, the commit waits for the owner)*
- [x] Completion report appended.

### Evidence (S056, 2026-12-16)

**Source.** The legacy API from `khmer-craft-share` at commit `2f4623e`, run from a scratch copy against a throwaway MongoDB. The database was filled by the repository's own seed scripts (146 products, 10 stores) plus 8 products made to be awkward: draft, archived, Khmer name and place, photo by URL, gallery only, no photo, former price with punctuation, variants. This is the real application with demo data, **not production data**. Nearly all demo products have no rating, so ties are more common than in real data.

**Migration.**

| Check | Legacy | Catalog |
|---|---:|---:|
| Products | 154 | 154 |
| By status | 152 active, 1 archived, 1 draft | the same |
| Sum of price | 9,509.53 | 9,509.53 |
| Sum of stock | 1,847 | 1,847 |
| Sum of units sold | 6,380 | 6,380 |
| Sum of review counts | 1,732 | 1,732 |
| Products with a photo | 132 | 132 |
| Gallery photos | 3 | 3 |
| Variants | 21 | 21 |

Nothing was rejected and no photo was lost. A second and a third run changed nothing.

**Shadow comparison.** 834 reads (215 lists, 309 details, 309 photos compared byte for byte, 1 category tree), **0 mismatches**. Changing one price by a cent in the catalog made the same run fail. Differences that were accepted:

| Accepted difference | Rule | Reads |
|---|---|---:|
| Rows with equal sort values in another order | §6 of this file | 307 |
| `relatedProducts` is named `related` | §19.6, §20.2 | 304 |
| The detail also has `hasImage` | §19.6 | 304 |
| A missing photo is `IMAGE_NOT_FOUND` | §20.2 | 42 |
| An unpublished product is `404`, and the public cannot list it | CAT-9, Q-63 | 9 |
| A Khmer name, or one with outer punctuation, matches itself | BR-41, Q-65 | 2 |
| `appliedFilters.priceMax` shows the `under-5` cap | CAT-7 | 2 |
| An unknown sort is `400` instead of `422` | §5 of this file | 1 |
| Categories have only the documented fields | §20.2 | 1 |
| Categories without a published product are left out | §9 feature 20 | 1 |

**Response size** (uncompressed, same products).

| Response | Legacy | Catalog |
|---|---:|---:|
| List, 24 items | 14.9 KB | 15.6 KB |
| List, 60 items | 38.1 KB | 39.8 KB |
| Detail of `apple-iphone-11` | 170.8 KB | 7.2 KB |

The legacy list no longer carries photos, so the 3.9 MB measured for the spec is gone there too. The gain is now in the detail page.

**Search.** 5 ms over 50,000 rows, with the trigram index in use.

**Build.** `./mvnw clean verify` -> BUILD SUCCESS, 585 tests, 0 failures/errors/skips, 19:17 min (S056, local); 128 of them in catalog-service (67 unit, 61 integration).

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

```text
Phase: P2 — Catalog Read Path (catalog-service)
Endpoints: 4, each on its legacy path and on /api/v1 —
  GET /api/products, GET /api/products/{idOrSlug}, GET /api/products/{idOrSlug}/image, GET /api/categories
BRs covered: BR-38 … BR-45 on the read side; BR-36 consumer behind a flag
Tests: 128 in catalog-service, 585 in the reactor (454 at the P1 close), green (`./mvnw clean verify`)
Test IDs green: CAT-1, CAT-2, CAT-3, CAT-4, CAT-5, CAT-6, CAT-7, CAT-8, CAT-9, CAT-10
Migrations: catalog V2__catalog_schema.sql, V3__media_urls_and_read_indexes.sql
Events published: none
Events consumed: review.aggregate.updated.v1 (off until P8)
Deviations:
  - compared with the legacy application on demo data; the production-data run moved to the cutover (ADR-0024)
  - GET /api/sellers moved to P3-T13 (Q-15, ISS-020)
  - gateway route to catalog-service: none yet (ISS-019)
  - defaults applied where the spec is silent: Q-62, Q-63, Q-64, Q-65
  - the comparison job itself has no automated test (TD-015)
Contract diff: first export of contracts/openapi/catalog-service.yaml; auth-service.yaml gained typed error responses,
  nothing removed and no breaking change (TD-012); review.aggregate.updated.v1 added to the AsyncAPI document
Docs updated: PHASE-P2, PHASE-P3, PHASE-P13, PROGRESS, HANDOFF, SESSION_LOG, TRACEABILITY, TECH_DEBT, BUGS, ISSUES, MISTAKES,
  LESSONS_LEARNED, open-questions, ADR-0024, ADR-INDEX, ROADMAP, API_CONTRACT_STRATEGY, DATA_MODEL, EVENT_AND_SAGA_DESIGN,
  SERVICE_CATALOG, RUNBOOK_INDEX, ops/catalog-migration
Verification: ./mvnw clean verify -> BUILD SUCCESS, 585 tests, 0 failures/errors/skips, 19:17 min (S056, local);
  LF Linux/JDK 21 ./mvnw verify -> Maven exit 0, 585 tests, 0 failures/errors/skips across 99 reports
  (outer output wrapper exited 1 and did not capture the BUILD line); gitleaks found no leaks;
  bash scripts/ci/verify-contracts.sh 9bf3752 4e2aaadc982dc2fdf8c02ee71721282e0dc33119 -> auth-service 0 major changes;
  migration 154 of 154 products, all totals equal; shadow comparison 834 reads, 0 mismatches
CI: green on main at d3768e2 (GitHub Actions run 49709861044; full Maven reactor, secret scan, contract validation, image scan, whitespace check)
Handoff written: yes
```
