# Phase P3 — Store Read Path (`store-service`)

> **Status:** READY (P1 and P2 DONE; settle ISS-015 and ISS-020 first) · **Milestone:** M2 · **Gate:** G2 · **Depends on:** P1 · **Effort:** ~6 person-weeks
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
**Publish:** `store.created.v1`, `store.updated.v1` (wired now, delivered by write paths in P7).
**Consume:** none required in read phase; `review.aggregate.updated.v1` handler stubbed and off.

### 2.5 Cross-service calls
None inbound. `catalog-service` will call `/internal/stores/{id}` from P7 onward — expose it now with a contract test.

---

## 3. Tasks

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
| P3-T13 | `GET /api/sellers` directory (moved from P2-T11). It needs product and sales numbers that catalog-service owns, so decide first how they arrive: an internal catalog endpoint or an event (A-5, ISS-020) |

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

- [ ] `STORE-1 … STORE-4` green.
- [ ] Shadow-diff for store directory/detail < 0.1% mismatch, diffs explained.
- [ ] Public detail field allowlist proven by a test that fails if a private field is added.
- [ ] Internal endpoints stable and contract-tested (catalog depends on them in P7).
- [ ] `effectivePlan` tests green.
- [ ] Completion report appended.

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
