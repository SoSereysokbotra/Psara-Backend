# Runbook - Payments and settlement

> **Owner:** Payment owner + SRE · **Severity served:** Page · **Last exercised:** not yet · **Status:** DRAFT
> **Related:** dashboards `money`, `checkout-funnel`; alerts `PaymentWebhookStalled`, `SettlementMismatch`; services payment-service; `EVENT_AND_SAGA_DESIGN.md`

## 1. Symptom
Payment webhook not settling, settlement mismatch, or provider callback errors. Alerts: `PaymentWebhookStalled` (no successful settlement for 10 min in business hours), `SettlementMismatch` (diff != 0).

## 2. Impact - decide this first

| Question | How to answer | Action if yes |
|---|---|---|
| Are customers unable to buy? | checkout funnel / payment initiation errors | page lead |
| Is money wrong? | settlement diff, ledger query, provider reconciliation | stop affected settlement job; page finance |
| Is data being corrupted? | duplicate settlement/webhook side effects | stop writer/replay; verify idempotency |
| Is it degrading only? | delayed notifications only | ticket |

Blast radius: affected provider, time window, orders/payments.

## 3. First three checks (in order)

1. **Provider/webhook health?** - provider status + webhook receipt logs by `traceId` - expected signed callbacks arriving.
2. **Settlement diff?** - money dashboard / reconciliation query - expected zero diff.
3. **Idempotency?** - `processed_events`/payment settlement unique key (`tran_id`) - expected no duplicate settlement.

## 4. Decision tree

```text
Money mismatch or duplicate settlement?
├─ yes -> stop settlement job/writer, snapshot evidence, escalate finance + data-repair
└─ no  -> webhooks stalled?
          ├─ yes -> check provider + endpoint health; replay only idempotent webhooks
          └─ no  -> escalate with traces/logs
```

## 5. Recovery procedures

- Verify provider signature before any manual replay.
- Replay webhooks only through idempotent handler; never settle twice.
- For mismatch: freeze automated payout/settlement actions for affected window until reconciled.

## 6. Verification after recovery

- Webhook success rate recovers; alert clears.
- Settlement diff returns to zero for affected window.
- No duplicate settlements/refunds.

## 7. Escalation

| Level | Who | When | How |
|---|---|---|---|
| L1 | on-call engineer | immediately | pager |
| L2 | payment owner | 10 min / money impact | pager + chat |
| L3 | finance + architecture | confirmed money mismatch | phone |

## 8. Follow-up

- Incident note with provider ids, order/payment ids, diff.
- Add regression test for idempotency/signature path.

## 9. Connecting a PayWay merchant

1. Put the merchant into `deploy/compose/.env` (gitignored; on the VM: the app env file): `PAYWAY_ENABLED=true`, `PAYWAY_MERCHANT_ID`, `PAYWAY_API_KEY`. `PAYWAY_BASE_URL` defaults to the sandbox. The same switch turns on online payment in order-service and PayWay KHQR in pos-service.
2. ABA must allow the site's domain and the callback address `https://<api host>/api/payments/aba-payway/callback`. A callback cannot reach `localhost`; locally the payment page's polling, or the expiry job, settles the payment.
3. Restart, place an order with `ABA_PAYWAY`, scan the QR with the sandbox ABA app, and check that the order is `PAID` and `payment.succeeded.v1` was published once.

A refused request is logged as `PayWay rejected … code <n>, <ABA's message>`:

| Code | Meaning | What to do |
|---:|---|---|
| 1 (purchase), 5 (lookup) | wrong hash | wrong `PAYWAY_API_KEY`, or one that belongs to another merchant ID |
| 6 (purchase), 102 | domain or address not allowed | ask ABA to allow it |
| 12 | currency not allowed | the merchant must accept USD (ADR-0016) |
| 21 | end of API lifetime | the sandbox access has ended; ask ABA to renew it |
| 23 | payment option not enabled | ask ABA to enable KHQR |

`Payment … does not expire until PayWay can be asked` means that lookups fail: orders keep their stock until PayWay answers again. Do not cancel them by hand before checking the payment in ABA's merchant portal.
