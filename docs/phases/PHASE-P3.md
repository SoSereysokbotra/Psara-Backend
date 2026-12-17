# Phase P3 — Store Read Path (`store-service`)

> **Status:** DONE (2026-12-16, S058) · **Milestone:** M2 · **Gate:** G2 · **Depends on:** P1 · **Effort:** ~6 person-weeks
> **Spec:** §5.2, §19.3 (BR-31, BR-56), §20.7, §20.8 (read endpoints), §21.2, §22.1 (P3), §22.2 (STORE-1…STORE-4)
> **Services:** `store-service` (read side)

---

## 1. Objective

Serve the public storefront: store directory, store detail and the read side of store categories/collections. A product needs a store name, so P3 lands immediately after (or beside) P2.

---

## 2. Scope

### 2.1 Endpoints

| Method | Path | Notes |
|---|---|---|
| GET | `/api/sellers` | directory derived from active products, sorted by `soldCount` (§20.2; moved from P2-T11, Q-15) |
| GET | `/api/sellers/stores` | paginated; every store with `onboardingStatus=COMPLETED`; `isVerified` badge, not a filter |
| GET | `/api/sellers/stores/{idOrSlug}` | public shape only: no products, no payout data, no email |
| GET | `/api/sellers/my-stores` | owner view (requires auth; returns `[]` when none) |
| GET | `/api/sellers/my-stores/{storeId}` | private view; ownership → `404` |
| GET | `/api/store-categories/stores/{storeId}` | visible category tree |
| GET | `/api/store-collections/stores/{storeId}` | visible collections |
| GET | `/api/store-collections/stores/{storeId}/{collectionId}` | collection + products |

Internal (needed by catalog/order later): `GET /internal/stores/{id}`, `GET /internal/stores/by-owner/{userId}`.

### 2.2 Business rules
BR-31 (`effectivePlan` computed at read time — never a stored "current plan"), BR-56 (foreign store → `404`), plus: the directory lists unverified stores (STORE-1); the public detail must never expose payout, email or internal notes (STORE-2).

### 2.3 Schema
`stores`, `seller_applications`, `store_categories`, `store_subcategories`, `store_collections`, `store_collection_products`, `warehouses`, `store_settings`, `store_hours` (§6.2 + §21.8) + `outbox_events`. `store_followers` is **not** created (Q-07).

### 2.4 Events
**Publish:** `store.created.v1`, when the consumer below creates a store. `store.updated.v1` comes with the first write path in P7; an event that nothing sends could not be tested.
**Consume:** `user.registered.v1` with a seller intent → create the store (Q-26, ISS-015; the first version of this file said "none"). No handler for `review.aggregate.updated.v1`: it carries a product rating, and P8 has to define the store's.

### 2.5 Cross-service calls
Outbound: catalog-service `POST /internal/products/batch` and `GET /internal/sellers` (ISS-020, P3-T13). Inbound: none yet. `catalog-service` will call `/internal/stores/{id}` from P7 onward — expose it now with a contract test.

---

## 3. Tasks

All tasks done in S058.

| ID | Task |
|---|---|
| P3-T1 | Migrations for all store tables + outbox |
| P3-T2 | ETL: Mongo `sellers` collection → `stores` (the collection named `sellers` actually holds stores) |
| P3-T3 | `Store` entity + `SubscriptionPlan`, `StoreTheme`, `OnboardingStatus`, `StoreVerificationStatus` enums |
| P3-T4 | Directory query with pagination and `isVerified` badge |
| P3-T5 | Public detail projection (allowlist of fields, explicitly excluding private ones) |
| P3-T6 | Owner views with ownership guard returning `404` |
| P3-T7 | `effectivePlan` policy class + unit tests (lapsed, null expiry, future expiry) |
| P3-T8 | Visible category tree (and the full tree for owners) |
| P3-T9 | Collections list/detail (visible only for public) |
| P3-T10 | Internal store summary + by-owner endpoints with contract tests |
| P3-T11 | Seed stores from §22.3 |
| P3-T12 | OpenAPI export + public-shape fixture test |
| P3-T13 | `GET /api/sellers` directory (moved from P2-T11). It needs product and sales numbers that catalog-service owns, so decide first how they arrive: an internal catalog endpoint or an event (A-5, ISS-020). **Decided: an internal endpoint**, because catalog-service publishes no product events before P7 |
| P3-T14 | Shadow-read harness for the store endpoints |
| P3-T15 | Consumer of `user.registered.v1` with a seller intent, and how earlier sellers get their store (ISS-015) |
| P3-T16 | Service identity for `/internal/**` in `platform-security` (ADR-0025) |
| P3-T17 | Shared legacy classes move to `platform-common` (Q-64, ADR-0026) |
| P3-T18 | Gateway route for store read paths (`/api/sellers`, `/stores`, `/my-stores`, `/store-categories`, `/store-collections` and `/api/v1` aliases) behind `GATEWAY_STORE_ROUTE_ENABLED` (off by default, ISS-019) |

---

## 4. Dependencies and prerequisites

P1 gate. Store schema/role. ETL access to the legacy `sellers` collection.

---

## 5. Testing requirements

**Acceptance IDs:** `STORE-1 … STORE-4` green.
- STORE-1 all completed stores listed, paginated, unverified included with `isVerified=false`.
- STORE-2 public detail contains no payout/email field (assert absence explicitly, not just presence of expected fields).
- STORE-3 create-store behaviour belongs to P7, but the read contract must already return the fields it will need (`pendingPlan` etc. — assert shape only).
- STORE-4 editing another seller's store → `404`.

**Additional mandatory tests:** `effectivePlan` matrix (BR-31); slug **and** id lookup; unknown store → `404`; directory pagination caps; category tree hides invisible categories publicly; collection detail from another store → `404`; `store_hours` ordering.

---

## 6. Exit gate (G2, joint)

- [x] `STORE-1`, `STORE-2` and the read half of `STORE-4` green. `STORE-3` and editing (`STORE-4`) need the write endpoints of P7.
- [x] Shadow-diff for store directory/detail < 0.1% mismatch, diffs explained.
- [x] Public detail field allowlist proven by a test that fails if a private field is added (`StoreResponseContractIT`).
- [x] Internal endpoints stable and contract-tested (catalog depends on them in P7).
- [x] `effectivePlan` tests green (`EffectivePlanTest`).
- [x] Completion report appended.

### Evidence (S058)

**Data.** The legacy application ran locally on its demo data plus awkward cases: an unfinished store, a lapsed paid plan, a Khmer name, hidden categories, drafts inside a collection, a suspended seller and a product without a photo.

**Migration.** 25 of 25 documents (8 stores, 3 applications, 4 categories, 7 collections, 3 warehouses), none rejected, 24 of 24 totals equal. The second run changed nothing.

**Comparison.** 96 reads, 0 mismatches, 21 accepted differences in 5 kinds: unpublished products left out (5), main photo shown (12), suspended seller listed (1), unknown store is `404` (2), order of equal sellers (1). With one review count and one price changed on purpose, 17 reads failed and the job ended with an error.

**Found by the real run, not by the tests.** The packaged migration did not start, because the service-token bean existed only in web applications. Fixed, and covered by `theJobStartsOnItsOwnAndWritesItsReport`.

**Build.** 681 tests, 0 failures/errors/skips, in two runs on the same code: `./mvnw clean verify -fae` passed 13 of 14 modules; in store-service the test database did not start in time on a busy machine, and `./mvnw clean verify -pl services/store-service -am` then passed, coverage check included. 71 of the tests are in store-service.

---

## 7. Risks and watch items

| Risk | Watch for | Response |
|---|---|---|
| Private fields on the public shape | `email`, `userId`, payout fields leaking | explicit allowlist DTO + absence test |
| Slug/id ambiguity | duplicate slugs from ETL | unique index + collision suffix logic tested here |
| `effectivePlan` stored | a scheduler downgrading plans | computed policy class, no cron |
| Directory including incomplete stores | onboarding filter missed | STORE-1 assertion |
| ETL mapping the wrong collection | stores missing after import | explicit `sellers → stores` mapping + counts |

---

## 8. Documentation to update

`DATA_MODEL.md` (store tables, dropped `store_followers` per Q-07), `SERVICE_CATALOG.md` if ownership shifts, `open-questions.md` Q-07, `PROGRESS.md`.

---

## 9. Completion report

`AGENTS.md` §9 template with: endpoints, BR-31/BR-56, tests, `STORE-1…STORE-4`, migrations, shadow-diff, contract diff, verification.

```text
Phase: P3 — Store Read Path (store-service)
Endpoints: 9 reads, each on its legacy path and on /api/v1 —
  GET /api/sellers, /api/sellers/stores, /api/sellers/stores/{idOrSlug}, /api/sellers/my-stores, /api/sellers/my-stores/{storeId},
      /api/store-categories/stores/{idOrSlug}, /api/store-categories/my-stores/{storeId},
      /api/store-collections/stores/{idOrSlug}, /api/store-collections/stores/{idOrSlug}/{collection}
  internal: store-service GET /internal/stores/{id}, /internal/stores/by-owner/{userId};
      catalog-service POST /internal/products/batch, GET /internal/sellers
BRs covered: BR-31, BR-56
Tests: 71 in store-service, 681 in the reactor (585 at the P2 close), green (two runs, see Verification)
Test IDs green: STORE-1, STORE-2, STORE-4 for reads; AUTH-12 store half. STORE-3 and the write half of STORE-4 belong to P7
Migrations: store V2__store_schema.sql
Events published: store.created.v1
Events consumed: user.registered.v1 (seller intent)
Deviations:
  - compared with the legacy application on demo data; the production-data run is at the cutover (PHASE-P13 §6)
  - store.updated.v1 comes with the first write path (P7); no store handler for review.aggregate.updated.v1 (P8 defines it)
  - pendingPlan is part of the P7 create answer, so it is in no read answer
  - the store_hours order test waits for the first endpoint that returns hours (TD-016)
  - gateway route to store-service: none yet (ISS-019); a revoked token opens the owner views for up to 15 minutes (TD-014)
  - defaults applied where the spec is silent: Q-66, Q-67, Q-68, Q-69, Q-70; ADR-0025, ADR-0026
Contract diff: first export of contracts/openapi/store-service.yaml; auth-service and catalog-service unchanged (0 changes);
  store.created.v1 added to the AsyncAPI document
Docs updated: PHASE-P3, PHASE-P7, PHASE-P8, PHASE-P13, PROGRESS, HANDOFF, SESSION_LOG, TRACEABILITY, TECH_DEBT, ISSUES, MISTAKES,
  LESSONS_LEARNED, open-questions, ADR-0025, ADR-0026, ADR-INDEX, API_CONTRACT_STRATEGY, DATA_MODEL, EVENT_AND_SAGA_DESIGN,
  SECURITY_ARCHITECTURE, INFRASTRUCTURE_AND_DEPLOYMENT, SERVICE_CATALOG, RUNBOOK_INDEX, ops/store-migration, ops/catalog-migration
Verification: 681 tests, 0 failures/errors/skips (S058, local), in two runs on the same code:
  ./mvnw clean verify -fae -> 13 of 14 modules pass; store-service failed, its test database did not start in time on a busy machine;
  ./mvnw clean verify -pl services/store-service -am -> BUILD SUCCESS, coverage check included;
  migration 25 of 25 documents, 24 of 24 totals equal, 0 changes on the second run; comparison 96 reads, 0 mismatches
CI: green on main at cb7bff6 (GitHub Actions run 49737469936, the full build in one run on Linux)
Handoff written: yes
```
