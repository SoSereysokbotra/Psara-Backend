# Phase P6 — Payments and Subscriptions (`payment-service`)

> **Status:** IN_PROGRESS (S068, 2026-12-21) · **Milestone:** M3 · **Gate:** G3 · **Depends on:** P5 · **Effort:** ~13 person-weeks
> **Spec:** §5.6, §3.10, §19.3 (BR-29…BR-33), §19.7 (PayWay adapter), §20.5, §22.1 (P6), §22.2 (PAY-1…PAY-10)
> **Services:** `payment-service`

---

## 1. Objective

Integrate ABA PayWay (KHQR) correctly, settle exactly once, and sell seller subscriptions without ever trusting a client-supplied price. Money collected must be provable, reconcilable and idempotent under retries, replays and provider quirks.

---

## 2. Scope

### 2.1 Endpoints

| Method | Path | Notes |
|---|---|---|
| POST | `/api/payments/aba-payway/checkout` | returns `{tranId, orderNumber, amount, currency, qrImage, qrString, deeplink, expiresAt}` — **no `checkoutUrl`** |
| GET | `/api/payments/aba-payway/status/{orderId}` | poll → verify → settle |
| POST | `/api/payments/aba-payway/callback` | public; **always `200`**; trigger only |
| POST | `/api/subscriptions/checkout` | `STANDARD` 12.00 / `PREMIUM` 29.00, 30 days |
| POST | `/api/subscriptions/upgrade` | only `STARTER` downgrade; paid → `400 PAYMENT_REQUIRED` |
| GET | `/api/subscriptions/payments/{paymentId}/status` | poll |
| POST | `/api/subscriptions/payments/{paymentId}/simulate` | **dev profile only**, absent (`404`) elsewhere |
| GET | `/api/subscriptions/{storeId}` | plan + `effectivePlan` |
| GET | `/api/subscriptions/{storeId}/payments` | billing history |
| GET | `/api/subscriptions/plans` | catalogue (D-41 gap endpoint) |
| GET | `/api/payments/{paymentId}` | owner/admin |
| POST | `/api/payments/{paymentId}/refund` | admin/system |
| GET | `/api/admin/subscription-payments` | admin view |
| internal | `POST /internal/payments` | intent creation from order-service |

### 2.2 Business rules
BR-29 (server-side prices, activation only on settled payment, upgrade only downgrades), BR-30 (labels Growth/Professional), BR-31 (read-time entitlement), BR-32 (abandoned QR grants nothing), BR-33 (renewal extends from `max(now, expiry)`).

### 2.3 PayWay adapter (spec §19.7) — non-negotiables
Multipart purchase on `POST {base}/api/payment-gateway/v1/payments/purchase`; **field order is part of the hash**; `hash = Base64(HMAC-SHA512(values in order, API_KEY))`; `req_time` UTC `yyyyMMddHHmmss`; `tran_id` = `("KC"+base36(now)+10 hex).toUpperCase()` truncated to 20; `amount` two decimals; `currency=USD` only; `items` Base64 JSON; `return_url`/`cancel_url`/`continue_success_url` Base64; `type=purchase`, `payment_option=abapay_khqr_deeplink`, `lifetime=30`; empty fields omitted from the form but **still occupy their hash slot**; `status.code != "00"` → `502 PAYWAY_REQUEST_FAILED`.
Settlement reads **`data.payment_status_code`** from `check-transaction-2` (0 paid, 2 pending, 3 declined, 4 refunded, 7 cancelled, lookup code 6 = unknown yet). A `PENDING` lookup never cancels an order.

### 2.4 Schema
`payment_intents`, `payment_attempts`, `payway_transactions`, `refunds`, `subscription_payments`, `plan_prices` (seeded: STANDARD 12, PREMIUM 29, 30 days), `pos_khqr_transactions` + `processed_events`, `outbox_events`, `idempotency_keys`.

### 2.5 Events
**Publish:** `payment.succeeded.v1`, `payment.failed.v1`, `payment.refunded.v1`, `subscription.paid.v1`.
**Consume:** `order.placed.v1`, `order.cancelled.v1`, `slide.approved.v1` (P10).

### 2.6 Cross-service calls
`POST /internal/orders/{id}/mark-paid` (fulfilment state only — paying never advances `orderStatus`), `store-service` plan extension via `subscription.paid.v1` (event, not a call).

---

## 3. Tasks

| ID | Task |
|---|---|
| P6-T1 | Migrations for all payment tables + processed_events, outbox, idempotency_keys |
| P6-T2 | `PaywayClient` (protocol only) separated from `PaymentApplicationService` (domain) |
| P6-T3 | Signature generation + verification with **known vectors**; tampered-payload rejection |
| P6-T4 | Intent creation (internal) with idempotency key; unique `tran_id` per attempt |
| P6-T5 | Checkout endpoint: amount from the order in the DB, QR response, 30-minute expiry |
| P6-T6 | Status polling endpoint: `check-transaction-2` → `settle(tranId)` guarded by unique `tran_id` + status guard |
| P6-T7 | Webhook: no JWT, verification, always `200`, unknown `tran_id` logged and ignored |
| P6-T8 | Settlement publishes `payment.succeeded.v1` exactly once; duplicate callback no-ops |
| P6-T9 | Refund flow: validate amount ≤ paid − refunded, create record, publish `payment.refunded.v1` |
| P6-T10 | Subscription checkout/upgrade/history with server-side prices and `plan_prices` seed |
| P6-T11 | Entitlement: `subscription.paid.v1` extends from `max(now, expiry)`; read-time `effectivePlan` |
| P6-T12 | `GET /subscriptions/plans` catalogue endpoint |
| P6-T13 | Dev-only `simulate` endpoints, profile-gated to `404` elsewhere |
| P6-T14 | Admin subscription-payments view |
| P6-T15 | Expiry job: unpaid orders past QR lifetime → cancel + release stock (calls order-service) |
| P6-T16 | Daily reconciliation report vs provider statement; `payment_settlement_diff_amount` gauge |
| P6-T17 | OpenAPI export + payment/subscription fixtures per §19.6 |

---

## 4. Dependencies and prerequisites

P5 gate (order id/number lookup, `mark-paid`, cancel). PayWay sandbox credentials in the secret manager (never in config). A known-vector fixture set for signature tests. `plan_prices` seeded.

---

## 5. Testing requirements

**Acceptance IDs:** `PAY-1 … PAY-10`.
- PAY-1 checkout payload USD, positive amount, unique `tranId`; PAY-2 paid order → `409 ORDER_NOT_PAYABLE`;
- PAY-3 valid callback → `PAID` + exactly one event; PAY-4 replay → `200`, no second transition, no duplicate event;
- PAY-5 bad signature → `400 SIGNATURE_INVALID`, order untouched; PAY-6 unknown `tran_id` → `404`, no side effect;
- PAY-7 prices 12/29 and 30 days; PAY-8 plan + `planExpiresAt` set on settlement; PAY-9 lapsed store reads `STARTER` without a scheduler; PAY-10 renewal adds 30 days to the existing expiry.

**Additional mandatory tests:** hash field-order vector test (a single reordered field must break the signature); `status.code='6'` (unknown) → `PENDING`, order not cancelled; `payment_status_code=4` → `REFUNDED`; callback for an already-settled `tran_id` is a no-op; concurrent settle attempts (two threads) produce one settlement; refund over the remaining amount → `422`; `simulate` returns `404` under the `prod` profile; reconciliation with zero diff.

---

## 6. Exit gate (G3)

- [x] `PAY-1 … PAY-10` green.
- [ ] (S097: the adapter was compared with ABA's documentation and the live sandbox, BUG-045…BUG-048. The sandbox accepts our signature but the merchant's API access has ended, code `21`; the purchase itself waits for a renewed account. How to run it: `docs/ops/payments.md` §9.)
- [ ] End-to-end sandbox purchase: QR → settlement → order paid → stock decremented earlier by P5 → cart clear.
- [x] Duplicate webhook storm (5x in `PaymentFlowIT`, 2-thread concurrent settle) → one settlement, one event.
- [ ] Killing payment-service mid-saga leaves the order pending and stock released after the timeout (chaos).
- [ ] **7 consecutive days of reconciliation with zero diff** before the phase may close (this is the G3 money evidence).
- [x] Signature known-vector test green (`PaywaySignerTest`).
- [x] Dev-only endpoints absent outside the dev profile (verified by `SubscriptionFlowIT` `404` on `/simulate`).
- [ ] Completion report appended.

---

## 7. Risks and watch items

| Risk | Watch for | Response |
|---|---|---|
| Settling from the callback body | paid orders without money | always `check-transaction-2`; callback never settles |
| Double settlement | duplicate `payment.succeeded` | unique `tran_id` + status guard + consumer dedupe |
| Client-supplied amount | underpayment | amount from the order row |
| `PENDING` treated as failure | orders cancelled while the user is paying | `PENDING` is not failure; expiry job owns timeouts |
| Client price for plans | free upgrades | `plan_prices` only; body price rejected |
| Credentials in logs | provider account compromise | redaction + explicit ban on logging signatures |
| Reconciliation skipped | silent drift | gauge + daily report + 7-day gate |

---

## 8. Documentation to update

`SECURITY_ARCHITECTURE.md` §6 (any control change), `EVENT_AND_SAGA_DESIGN.md` §7, `API_CONTRACT_STRATEGY.md` §5 (callback always `200`), `open-questions.md` Q-11, `PROGRESS.md`.

---

## 9. Completion report

`AGENTS.md` §9 template: endpoints, BR-29…BR-33, §19.7 compliance, tests, `PAY-1…PAY-10`, migrations, events, reconciliation evidence, contract diff, verification.
