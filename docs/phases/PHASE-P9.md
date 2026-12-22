# Phase P9 — Payouts (`payout-service`)

> **Status:** IN_PROGRESS (started under exception `ISS-023`; P5/P7 gates still open) · **Milestone:** M4 · **Gate:** G4 · **Depends on:** P5, P7 · **Effort:** ~8 person-weeks
> **Spec:** §5.7, §3.10, §19.3 (BR-19…BR-28), §20.12, §21.1 (payout correction), §22.1 (P9), §22.2 (PAYOUT-1…12)
> **Services:** `payout-service`

---

## 1. Objective

Pay sellers correctly and never twice. Payouts are where an accounting error becomes a cash loss, so the ledger is event-driven, balances are derived, and the double-payment guard is enforced by the database rather than by care.

---

## 2. Scope

### 2.1 Endpoints

| Method | Path | Notes |
|---|---|---|
| GET | `/api/payouts/settings` | platform settings view |
| GET | `/api/payouts/my-stores/{storeId}` | `{available, onHold, grossSales, commission, lines[]}` |
| PUT | `/api/payouts/my-stores/{storeId}/account` | account edit resets to `PENDING_VERIFICATION` |
| GET | `/api/payouts/{payoutId}` | owner/admin |
| GET | `/api/payouts/admin/balances` | per-store balances |
| PUT | `/api/payouts/admin/settings` | commission, schedule, weekday, hold days, minimum |
| GET | `/api/payouts/admin/accounts` | accounts queue |
| PATCH | `/api/payouts/admin/accounts/{accountId}` | verify/reject with reason |
| GET | `/api/payouts/admin/payouts` | list |
| POST | `/api/payouts/admin/payouts` | create (optional immediate paid) |
| POST | `/api/payouts/admin/payouts/run-due` | `{dryRun?}` → `{created[], skipped[]}` |
| POST | `/api/payouts/admin/payouts/{payoutId}/paid` | reference/proof/note |
| POST | `/api/payouts/admin/payouts/{payoutId}/cancel` | reason ≥3 chars; releases lines |

### 2.2 Business rules
BR-19 (`commission = round(base × rate/100)`), BR-20 (`base = max(0, gross − prorated refunded)`), BR-21 (**signed** net: online positive, COD negative), BR-22 (only `DELIVERED` + `PAID`, non-POS, not voided, not fully refunded), BR-23 (`available_at = deliveredAt + holdDays`), BR-24 (one active payout per order), BR-25 (cancel releases), BR-26 (defaults 3 / WEEKLY / Friday / 7 / 10), BR-27 (next payout date rules incl. BIWEEKLY even-week and MONTHLY first matching weekday), BR-28 (snapshot store name, rate, account, lines).

### 2.3 Schema
`payout_accounts`, `platform_settings` (seed defaults), `payable_ledger` (unique `(order_id, seller_user_id)`), `seller_payouts`, `payout_lines` **with `status` column** and partial unique index `UNIQUE (order_id) WHERE status='ACTIVE'` (§21.1 correction — the §6.2 index is invalid PostgreSQL and must not be used).

### 2.4 Events
**Publish:** `payout.created.v1`, `payout.paid.v1`, `payout.cancelled.v1`.
**Consume:** `order.delivered.v1` (accrual), `payment.refunded.v1` (reversal) — both idempotent.

### 2.5 Cross-service calls
None required in the hot path: accrual is event-driven. Admin balances read local tables only. If a delivered-order detail is needed for display, use the order snapshot stored on the ledger line — do not call order-service per row.

---

## 3. Tasks

| ID | Task | Status (S070) |
|---|---|---|
| P9-T1 | Migrations incl. the §21.1 `payout_lines.status` correction + partial unique index | DONE — `V2__payout_schema.sql`; guard is per store (Q-74, Q-75), support tables Q-76/Q-77 |
| P9-T2 | `CommissionCalculator` (pure, 100% branch coverage) incl. proration and COD sign | DONE — 24/24 branches, JaCoCo rule |
| P9-T3 | `PayoutSchedule` policy (`nextPayoutDate` for WEEKLY/BIWEEKLY/MONTHLY per BR-27) | DONE — 12/12 branches, JaCoCo rule added |
| P9-T4 | `order.delivered.v1` consumer → ledger accrual with `available_at`; idempotent | DONE — enriches from `GET /internal/orders/{id}`; order-service down → retry/DLQ (tested) |
| P9-T5 | `payment.refunded.v1` consumer → reversal/proration; idempotent | DONE — refunds summed per order (BUG-041); after-payout policy Q-80 |
| P9-T6 | Balance query: available vs on-hold derived from the ledger (no stored running total) | DONE |
| P9-T7 | Payout account CRUD with reset-to-pending on edit; masking in responses | DONE — KHQR via media-service (Q-79); admin masking Q-84 |
| P9-T8 | Payout creation: select eligible lines, snapshot commission/account/store name, insert with `ACTIVE` lines | DONE — `FOR UPDATE` + partial unique index; concurrent create → one payout + one `409` (tested) |
| P9-T9 | Mark paid / cancel (cancel → lines `RELEASED`) | DONE — proof via media-service; PDF receipts blocked by BUG-042 |
| P9-T10 | `run-due` batch (dry-run + real) honoring minimum payout and schedule | DONE — payout day in `Asia/Phnom_Penh` (Q-81) |
| P9-T11 | Admin settings update with audit hook; affects future payouts only | DONE — `payout_audit` (Q-77); unpaid lines re-settled at current settings, payouts frozen (BR-28) |
| P9-T12 | ETL: payout history reconstructed from orders + legacy payouts, reconciled against bank records before load | PARTIAL — `LegacyPayoutMigration` loads settings/accounts/payouts/lines (`LegacyPayoutMigrationIT`); open pre-cutover balances and the bank reconciliation are not done (Q-83) |
| P9-T13 | OpenAPI export + payout fixtures (masked account) per §19.6 | DONE — `contracts/openapi/payout-service.yaml`; AsyncAPI `payout.*` + `PaymentRefundedData` |

## 4. Dependencies and prerequisites

P5 (delivered events with `deliveredAt`) and P7 (stores for names). Payment refund events (P6) for reversal tests. Platform settings seeded from §22.3.

---

## 5. Testing requirements

**Acceptance IDs:** `PAYOUT-1 … PAYOUT-12`.
- PAYOUT-1 3% of $100 online → commission 3.00, net 97.00; PAYOUT-2 COD → −3.00;
- PAYOUT-3 delivered 1 day ago with hold 7 → on hold; PAYOUT-4 delivered 8 days ago → available;
- PAYOUT-5 partial refund prorated; PAYOUT-6 full refund excluded; PAYOUT-7 POS excluded;
- PAYOUT-8 second payout for the same order blocked by the unique index; PAYOUT-9 cancel releases;
- PAYOUT-10 mark paid sets `paidAt`, snapshot unchanged afterwards; PAYOUT-11 masked account in lists;
- PAYOUT-12 run-due on Friday only creates payouts above `minimumPayout`.

**Additional mandatory tests:** commission rounding at `HALF_UP` boundaries (0.005 cases); duplicate `order.delivered` → one ledger row; refund before vs after payout creation; `BIWEEKLY` parity and `MONTHLY` first-weekday cases; rate change does not alter existing payouts (BR-28); concurrent payout creation for the same store (no double lines); cancel-then-recreate cycles; account edit resets verification; reason shorter than 3 chars → `422`.

---

## 6. Exit gate (G4, payout items)

- [x] `PAYOUT-1 … PAYOUT-12` green. (`CommissionCalculatorTest`, `PayoutFlowIT`, S070)
- [x] `CommissionCalculator` and `PayoutSchedule` at 100% branch coverage. (JaCoCo class rules)
- [x] Double-payment guard demonstrated: two concurrent create requests for the same order produce one line and one `409`. (`PayoutFlowIT.concurrentCreateProducesOnePayout`)
- [x] Balance derivation proven: deleting a cached total is impossible because none exists. (no balance column; `PayoutFlowIT.adminBalances`)
- [ ] Legacy payout ETL reconciles to the bank statement for every historical paid payout (or is explicitly quarantined and reported). — **Open:** needs the bank records and a live run (Q-83).
- [ ] Completion report appended. — after the owner reviews S070.

## 7. Risks and watch items

| Risk | Watch for | Response |
|---|---|---|
| §6.2 index copied verbatim | migration fails or the guard is absent | §21.1 correction is mandatory (Q-18) |
| Running total stored | drift from the ledger | derive balances from rows |
| COD sign error | sellers paid twice for COD | signed-net tests (PAYOUT-2) |
| Rate change rewriting history | disputes | per-line snapshot (BR-28) |
| Refund after payout | negative balances unhandled | reversal handling + explicit test |
| Timezone in schedule | wrong weekday near midnight | compute in `Asia/Phnom_Penh`, test the boundary |

---

## 8. Documentation to update

`DATA_MODEL.md` (payout correction applied), `EVENT_AND_SAGA_DESIGN.md` §8 (accrual/reversal), `ARCHITECTURE/SECURITY` if account encryption changes, `open-questions.md` if policy shifts, `PROGRESS.md`.

---

## 9. Completion report

`AGENTS.md` §9 template: endpoints, BR-19…BR-28, tests, `PAYOUT-1…12`, migrations (noting the §21.1 correction), events, reconciliation evidence, contract diff, verification.
