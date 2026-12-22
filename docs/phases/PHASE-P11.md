# Phase P11 — In-Store POS (`pos-service`)

> **Status:** IN_PROGRESS (started under exception `ISS-023`; P7 gate still open) · **Milestone:** M4 · **Gate:** G4 · **Depends on:** P7 · **Effort:** ~8 person-weeks
> **Spec:** §5.12, §19.3 (BR-22, BR-07 POS prefix), §20.10, §21.4, §22.1 (P11), §22.2 (POS-1…POS-12)
> **Services:** `pos-service`

---

## 1. Objective

Let a physical shop sell from a register: open a shift, take cash or KHQR, refund, void, close the drawer with an explainable variance, and read a daily report. POS is a different operational domain from online checkout — cash handling and drawer reconciliation are the core, not the order.

**Non-goal (v1):** offline mode (D15). Commands are idempotent and timestamped so it can be added later.

---

## 2. Scope

### 2.1 Endpoints (all store-scoped, ownership → `404`)

| Group | Paths |
|---|---|
| Registers | `GET|POST /pos/registers`, `PATCH /pos/registers/{registerId}` |
| Shifts | `GET /pos/shift?registerId`, `POST /pos/shift/open`, `POST /pos/shift/close`, `POST /pos/shift/cash-movement`, `GET /pos/shifts` |
| Sales | `POST /pos/orders`, `GET /pos/orders`, `POST /pos/orders/{orderId}/refund`, `POST /pos/orders/{orderId}/void`, `GET /pos/refunds`, `GET /pos/reports` |
| KHQR | `GET|PUT /pos/khqr/settings`, `POST /pos/khqr/generate`, `GET /pos/khqr/check/{tranId}`, `POST /pos/khqr/simulate/{tranId}` (dev only) |

### 2.2 Business rules
- One open shift per register (partial unique index); opening twice → `400 SHIFT_ALREADY_OPEN`.
- `expectedCash = startingCash + cashSales + cashIn − cashOut − refundsTotal`; an `ADJUSTMENT` rewrites `expectedCash` directly; `variance = actualCash − expectedCash`.
- POS order numbers use `KC-POS-…` and never collide with marketplace numbers (BR-07).
- POS sales decrement stock through catalog like marketplace orders, but are **excluded from payout settlement** (BR-22).
- Refund requires the sale to exist and returns selected lines; a void reverses totals and restores stock; both are idempotent per order (`ux_pos_refund_completed` partial unique index).
- KHQR: generate from the store's Bakong account, poll status, simulation is dev-only.

### 2.3 Schema (§21.4)
`pos_registers`, `pos_shifts`, `pos_cash_movements`, `pos_orders`, `pos_order_lines`, `pos_refunds`, `pos_refund_lines` (+ outbox). `pos_khqr_transactions` lives in payment-service (P6) — not duplicated here.

### 2.4 Events
**Publish:** `pos.sale.completed.v1`, `pos.refund.completed.v1`, `pos.shift.closed.v1`.
**Consume:** none required (catalog stock events are informational).

### 2.5 Cross-service calls
`catalog-service` for stock reserve/release (same discipline as marketplace: conditional update, idempotent by order id). `payment-service` for KHQR transaction records (or a store-scoped KHQR path where §20.10 defines it). Store settings (`pos_khqr`) are read from the store snapshot.

---

## 3. Tasks

| ID | Task | Status (S072) |
|---|---|---|
| P11-T1 | Migrations for all POS tables + outbox | DONE — `V2__pos_schema.sql` (outbox/processed_events from platform `V1`); `pos_khqr_settings` (Q-103); payment-service `V4__pos_khqr.sql` |
| P11-T2 | Register CRUD with unique `(store_id, register_number)` | DONE — `409 REGISTER_NUMBER_TAKEN`, default `REG-NN`, "Main Register" provisioned on first list (Q-101) |
| P11-T3 | Shift open (one open per register, concurrency-safe), close, cash movement, list | DONE — pre-check plus `ux_open_shift_register`; close locks the row and re-checks the status |
| P11-T4 | `ShiftReconciliation` policy (`expectedCash`, `variance`, `ADJUSTMENT` semantics) — pure, table-driven | DONE — `ShiftReconciliationTest` asserts the formula independently; JaCoCo 100% branch rule on `*ShiftReconciliation` (Q-105) |
| P11-T5 | POS sale: validate stock, price from catalog, cash change computation, insert order + lines, update shift totals | DONE — reserve outside the transaction, released on failure (A-6); under-tender `400 INVALID_AMOUNT` (Q-102) |
| P11-T6 | KHQR sale: pending until paid; stock decremented only on payment (POS-4) | DONE — `payment_status PENDING`; `SaleCompletion` reserves on payment (Q-103) |
| P11-T7 | Refund with item validation and partial amounts; unique completed refund per order | DONE — proportional amount, `ux_pos_refund_completed`; restock by catalog from `pos.refund.completed.v1` (Q-104) |
| P11-T8 | Void: reverses totals, restores stock, idempotent per order | DONE — `200` on a repeat; paid KHQR or closed-shift cash → `409 VOID_NOT_ALLOWED` (Q-104) |
| P11-T9 | Shift report for a date range matching included sales/refunds | DONE — whole Phnom Penh days, inclusive end (Q-106) |
| P11-T10 | KHQR settings + generate + check + dev-only simulate (absent in prod) | DONE — Bakong QR built locally (`KhqrPayload`), transactions in payment-service `/internal/payments/pos-khqr`; simulate is `@Profile("dev")` |
| P11-T11 | `@Version` on shifts to prevent double-close | DONE — `PosShift.version` plus row lock and status guard |
| P11-T12 | ETL: registers, shifts, cash movements, with an explicit opening balance per store | DONE (code) — `LegacyPosMigration` + `LegacyPosMigrationIT`; also `sellers.posKhqr`; not yet run against the production copy |
| P11-T13 | OpenAPI export + fixtures for shift/report shapes | DONE — `contracts/openapi/pos-service.yaml`; shapes asserted in `PosFlowIT` |
---

## 4. Dependencies and prerequisites

P7 (products, stores, media). Catalog stock endpoints stable. Payment KHQR path from P6 available for POS KHQR records. Does **not** depend on P9 — POS is excluded from settlement by design.

---

## 5. Testing requirements

**Acceptance IDs:** `POS-1 … POS-12`.
- POS-1 double open → `400`; POS-2 close computes `expectedCash`/`variance`; POS-3 cash sale decrements stock and is excluded from settlement;
- POS-4 KHQR sale pending until paid, stock untouched until then; POS-5 double refund blocked by the partial unique index;
- POS-6 void restores stock and reduces totals; POS-7 cash OUT reduces `expectedCash`; POS-8 insufficient stock → `409`, shift unchanged;
- POS-9 report matches the sum of included sales/refunds; POS-10 duplicate register number → `409`; POS-11 foreign register `404`; POS-12 simulate absent in prod.

**Additional mandatory tests:** `ADJUSTMENT` rewrites expected cash; variance negative and positive; change computation for over-tender; partial refund amount vs line quantities; concurrent close (one succeeds, one `409`); sale with a product archived mid-shift → clear `409`; report boundary dates (inclusive/exclusive) fixed by test; POS number regex `^KC-POS-`.

---

## 6. Exit gate (G4, POS items)

- [x] `POS-1 … POS-12` green. (`PosFlowIT`; POS-12 in `OpenApiContractIT`, S072)
- [x] `ShiftReconciliation` at 100% branch coverage with the formula asserted independently. (`ShiftReconciliationTest`; JaCoCo rule)
- [x] A full simulated shop day: open → 5 cash sales → 2 KHQR sales → 1 refund → 1 void → cash movement → close → report reconciles to the cent. (`PosFlowIT.aFullShopDay`)
- [x] POS sales proven absent from the payout ledger (query evidence). (`PosFlowIT.aFullShopDay`: the outbox holds only `pos.*` events and the AsyncAPI contract gives payout and order no `pos.*` receive operation)
- [ ] Legacy POS ETL reconciles counts and opening balances. — **Half done:** `LegacyPosMigrationIT` proves it on legacy-shaped documents; the run on the production copy is a P13 cutover step.
- [ ] Completion report appended. — after the owner reviews S072.

---

## 7. Risks and watch items

| Risk | Watch for | Response |
|---|---|---|
| Shift math wrong | unexplained variance | pure policy + table-driven tests |
| Double close | duplicate expected cash | `@Version` + status guard |
| POS polluting settlement | sellers paid for cash sales | BR-22 assertion + query evidence |
| KHQR decrementing stock before payment | lost inventory | decrement on paid only |
| Offline expectations creeping in | local queues appearing | D15 stands; log debt if requested |
| Opening balance missing after ETL | first new shift never reconciles | explicit opening balance per store in migration |

---

## 8. Documentation to update

`DATA_MODEL.md` (POS tables), `SERVICE_CATALOG.md` (POS ownership vs `orders`), `open-questions.md` Q-05 (POS order table decision) and Q-03 (offline), `PROGRESS.md`.

---

## 9. Completion report

`AGENTS.md` §9 template: endpoints, BR-07/BR-22 references, tests, `POS-1…12`, migrations, events, reconciliation evidence, contract diff, verification.
