# Phase P10 — Promotions and Discounts (`promotion-service`)

> **Status:** IN_PROGRESS (started under exception `ISS-023`; P7/P9 gates still open) · **Milestone:** M4 · **Gate:** G4 · **Depends on:** P7, P9 · **Effort:** ~5 person-weeks
> **Spec:** §5.8, §19.3 (BR-46…BR-49), §20.9, §21.8 (discounts), §22.1 (P10), §22.2 (PROMO-1…11)
> **Services:** `promotion-service`

---

## 1. Objective

Run homepage advertising — house slides, campaigns, seller applications, admin review, paid placement — plus seller discount codes as *management only*. Two legacy traps live here: the inverted `isPaid` semantics and the "pay" endpoint that charges nothing.

---

## 2. Scope

### 2.1 Endpoints

**Slides and campaigns:** `GET /api/promotions/active?placement=HERO|BRAND_ADS` (returns an **array**), `GET /api/promotions/campaigns` (array), `POST /api/promotions/slides/apply`, `GET /api/promotions/slides/my`, `PATCH /api/promotions/slides/{id}`, `POST /api/promotions/slides/{id}/submit`, `POST /api/promotions/slides/{id}/pay`, `DELETE /api/promotions/slides/{id}`.

**Admin:** `POST|PATCH /api/promotions/campaigns`, `GET /api/promotions/admin/slides`, `PATCH .../review`, `PUT .../reorder`, `POST|PATCH|DELETE .../slides`, `PATCH .../slides/{id}/status`.

**Seller discounts:** `GET|POST /api/sellers/my-stores/{storeId}/promotions`, `DELETE .../promotions/{promotionId}`.

### 2.2 Business rules
BR-46 (`billableDays = isFree ? max(0, days − freeDays) : days`; `totalPrice = round(billableDays × dailyRate)`; `days` ≥ 1 default 7; `freeDays` default 7; `dailyRate` default 3), BR-47 (**`isPaid` means "no payment required"** — do not invert; the target sets it only after a settled payment, while the legacy `pay` path marks it without charging and exists only for compatibility), BR-48 (approved/rejected slides are not editable → `400 CANNOT_EDIT`), BR-49 (`HERO` has no fallback; `BRAND_ADS` falls back to curated defaults).

**Discount read semantics:** status is computed at read time (`EXPIRED` / `SCHEDULED` / `ACTIVE`); defaults `PERCENTAGE`, `value=10`, `ALL_PRODUCTS`, `endDate = start + 7d`. Cart and checkout do **not** redeem discounts in v1 (Q-08).

### 2.3 Schema
`promotion_campaigns`, `promotion_slides` (§6.2), `discounts` (§21.8 with the partial unique code index).

### 2.4 Events
**Publish:** `slide.submitted.v1`, `slide.approved.v1`, `slide.rejected.v1`.
**Consume:** `payment.succeeded.v1` (mark slide paid when the intent is a slide payment).

### 2.5 Cross-service calls
`payment-service` for slide payment intent/settlement. Slides never charge through the legacy `pay` shortcut in production. Store name/slug are snapshotted on the slide at creation.

---

## 3. Tasks

| ID | Task | Status (S071) |
|---|---|---|
| P10-T1 | Migrations: campaigns, slides, discounts (+ outbox, processed_events) | DONE — `V2__promotion_schema.sql` (outbox/processed_events from platform `V1`); `promotion_audit` support table (Q-91) |
| P10-T2 | `SlidePricer` policy (pure, table-driven tests for BR-46) | DONE — `SlidePricerTest`; JaCoCo 100% branch rule on `*SlidePricer` |
| P10-T3 | Slide state machine (`DRAFT → PENDING_APPROVAL → APPROVED/REJECTED → EXPIRED`, `PAUSED` cycle) with `CANNOT_EDIT` on approved/rejected | DONE — `SlideRules` + `SlideRulesTest`; seller moves limited to DRAFT/PENDING (Q-89) |
| P10-T4 | Seller apply/edit/submit/delete with ownership `404` | DONE — store ownership via store-service `GET /internal/stores/{id}` |
| P10-T5 | Admin review with mandatory reason on reject; reorder transactional and placement-scoped | DONE — reorder locks every row and answers `422` for unknown/repeated ids, changing nothing |
| P10-T6 | House slide create/edit/status/delete | DONE — branded Psara (Q-98) |
| P10-T7 | Live-slide selection: `APPROVED` + date window + (house or no payment required), ordered by `sortOrder` | DONE |
| P10-T8 | `BRAND_ADS` curated fallback; `HERO` returns `[]` when nothing is live | DONE — defaults in `promotion/default-brand-slides.json` (Q-95) |
| P10-T9 | Slide payment: intent via payment-service; `isPaid` set only on `payment.succeeded.v1` | DONE — payment-service `POST /internal/payments/slides` + `V3__slide_payments.sql`; `payment.succeeded.v1` carries `slideId`; order-service ignores it (Q-88). Legacy no-charge mode kept, non-production (Q-09, TD-017) |
| P10-T10 | `targetUrl` validation (same-site path only) | DONE — also rejects backslash and whitespace (Q-93) |
| P10-T11 | Discounts CRUD with defaults and read-time status computation | DONE — per-store case-insensitive code uniqueness `409 DISCOUNT_CODE_TAKEN` (Q-96) |
| P10-T12 | Expiry job → `EXPIRED` + event (idempotent) | DONE — `SlideExpiryJob`, `slide.expired.v1` (Q-93) |
| P10-T13 | ETL: campaigns, slides, discounts | DONE (code) — `LegacyPromotionMigration` + `LegacyPromotionMigrationIT`; not yet run against the production copy |
| P10-T14 | OpenAPI export + slide/campaign fixtures (arrays, not envelopes) | DONE — `contracts/openapi/promotion-service.yaml`; array shapes asserted in `PromotionFlowIT` and `OpenApiContractIT` |

---

## 4. Dependencies and prerequisites

P7 (stores/products for targets) and P9 (**because slide payment must settle through payment-service and P9 confirms the ledger is not polluted by advertising**). Payment settlement from P6.

---

## 5. Testing requirements

**Acceptance IDs:** `PROMO-1 … PROMO-11`.
- PROMO-1 10 days free, 7 free days, rate 3 → 9.00; PROMO-2 5 days with 7 free days → 0.00; PROMO-3 not free, 10 days → 30.00;
- PROMO-4 seller edits an approved slide → `400 CANNOT_EDIT`; PROMO-5 reject without reason → `422`; PROMO-6 external `targetUrl` → `422`;
- PROMO-7 active endpoint returns only live, approved, paid-or-house slides ordered by `sortOrder`; PROMO-8 `BRAND_ADS` fallback works;
- PROMO-9 discount defaults applied; PROMO-10 stored `ACTIVE` but past `endDate` reads `EXPIRED`; PROMO-11 foreign discount delete → `404`.

**Additional mandatory tests:** `isPaid` semantics test that fails if inverted; `HERO` empty fallback; reorder with unknown ids → `422`; reorder is transactional (no partial ordering); slide `days=0`/negative → `422`; `payment.succeeded` for a slide intent sets `isPaid` exactly once; expiry job idempotent (second run changes nothing); discount code uniqueness per store (case-insensitive); discount `endDate <= startDate` → `422`.

---

## 6. Exit gate (G4, promotion items)

- [x] `PROMO-1 … PROMO-11` green. (`SlidePricerTest`, `PromotionFlowIT`, S071)
- [x] `isPaid` semantics documented in the code and proven by a test that would fail if inverted. (`PromotionSlide`, `SlideRules.isLive`; `PromotionFlowIT.activeSlides` and `applyPricesSlides`)
- [ ] Slide payment settles through payment-service in staging; the legacy no-charge path is either absent or explicitly recorded in `TECH_DEBT.md` as non-production (Q-09). — **Half done:** the settlement path is built and tested end to end in `PromotionFlowIT` (stubbed PayWay) and `PaymentFlowIT`; the no-charge path is TD-017. A staging run with the PayWay sandbox is still needed.
- [x] Public `active` endpoint shape is an array (contract fixture). (`OpenApiContractIT` asserts `type: array` for `active` and `campaigns`)
- [ ] Completion report appended. — after the owner reviews S071 and the staging run.

---

## 7. Risks and watch items

| Risk | Watch for | Response |
|---|---|---|
| `isPaid` inverted | free advertising for everyone | BR-47 test |
| Legacy `pay` shortcut left active in prod | unpaid placements | gate item + debt entry |
| Reorder leaving partial state | inconsistent homepage | single transaction |
| Timezone on date windows | slides appearing early/late | compare in `Asia/Phnom_Penh`, boundary test |
| Discounts accidentally applied at checkout | pricing changes without BRs | explicitly out of scope (Q-08) — assert checkout ignores them |
| `targetUrl` open redirect | phishing via a marketplace slide | same-site regex validation |

---

## 8. Documentation to update

`DATA_MODEL.md` (promotion/discount tables), `API_CONTRACT_STRATEGY.md` (array shapes, `isPaid` quirk), `open-questions.md` Q-08/Q-09 outcome, `PROGRESS.md`.

---

## 9. Completion report

`AGENTS.md` §9 template: endpoints, BR-46…BR-49, tests, `PROMO-1…11`, migrations, events, settlement evidence, contract diff, verification.
