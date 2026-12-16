# Operational Runbook Index

> **Status:** ACTIVE (structure) · **Owner:** SRE · **Last reviewed:** P0-T15 (2026-12-09)
> **Rule:** an alert without a runbook is deleted; a runbook without an owner is a wish. Every paging alert in [`../architecture/OBSERVABILITY_AND_SLO.md`](../architecture/OBSERVABILITY_AND_SLO.md) §7 maps to exactly one row here.

---

## 1. The eight runbooks required before production

Each is a file in this directory, written from [`RUNBOOK_TEMPLATE.md`](RUNBOOK_TEMPLATE.md). Content may start thin while a service does not exist yet — but the file, the owner and the alert mapping must exist from P0, so an on-call engineer never has to invent a procedure during an incident.

| # | Runbook | File | Answers | Owner | Required by | Status |
|---:|---|---|---|---|---|---|
| 1 | Deploy and rollback | `deploy-rollback.md` | How do I undo this release, and what does it cost? | SRE | P0 / G0 | DRAFT |
| 2 | Database failover and restore | `database.md` | Is the primary down, how do I PITR, how do I verify the restore? | SRE | P0 / G0 | DRAFT (role isolation/connection budget documented) |
| 3 | Messaging: DLQ, replay, outbox backlog | `messaging.md` | Are side effects stuck; how do I replay without duplicating? | Platform | P0 / G0 | DRAFT |
| 4 | Payments and settlement | `payments.md` | Is money wrong, and how do I stop the bleeding safely? | Payment owner + SRE | P6 / G3 | DRAFT |
| 5 | Orders: stuck sagas, stock repair | `orders.md` | Is an order stuck, and how do I repair stock without overselling? | Order owner | P5 / G3 | DRAFT |
| 6 | Payouts | `payouts.md` | Was a seller paid twice or not at all? | Payout owner | P9 / G4 | DRAFT |
| 7 | Security incident | `security.md` | Is a key or token compromised; what is the revocation order? | Security | P1 / G1 | DRAFT |
| 8 | Data repair | `data-repair.md` | A bad migration or an ETL bug corrupted rows; how do I fix forward? | Data owner | P13 / G6 | DRAFT |

One-off procedures (no alert): [`catalog-migration.md`](catalog-migration.md), copying the legacy catalog and comparing both systems (P2); [`store-migration.md`](store-migration.md), the same for stores, plus stores for sellers who registered earlier (P3).

A runbook is **usable** only when someone who did not write it has executed it in staging. Mark `EXERCISED` with the date and the person; until then it is a draft.

---

## 2. Alert -> runbook mapping

| Alert (see `OBSERVABILITY_AND_SLO.md` §7) | Severity | Runbook |
|---|---|---|
| Checkout failing | Page | `orders.md` |
| Payment webhook stalled | Page | `payments.md` |
| Settlement mismatch | Page (finance) | `payments.md` + `data-repair.md` |
| Auth failing | Page | `security.md` |
| Error budget fast burn | Page | the journey's owning runbook |
| Catalog latency / payload regression | Ticket | `deploy-rollback.md` (regression) + phase owner |
| Consumer lag | Ticket | `messaging.md` |
| Outbox backlog | Ticket | `messaging.md` |
| Saga stuck | Ticket | `orders.md` |
| DB saturation | Ticket | `database.md` |
| Deploy gone wrong | Page | `deploy-rollback.md` |
| Suspected key/token compromise | Page | `security.md` |
| Double payout / ledger imbalance | Page | `payouts.md` |

P0 baseline Prometheus rules (`deploy/observability/prometheus/alerts.yml`): `ServiceDown` -> `deploy-rollback.md`; `OutboxBacklog` -> `messaging.md`; `High5xxErrorRate` -> `deploy-rollback.md`. Each rule carries a `runbook` annotation.

---

## 3. Runbook quality bar

A runbook is good enough when, at 03:00 with no context, an on-call engineer can:

1. Tell in under a minute whether customers are affected and how badly.
2. Find the dashboard and the exact query/command for the first three checks.
3. Choose between "roll back", "fail over", "drain", and "wait" using stated thresholds — not judgement.
4. Escalate with one click and a template that already contains the facts.
5. State what was done afterwards, in an incident note that links to the alert.

If any of those five is missing, the runbook is not finished, regardless of length.

---

## 4. Maintenance

- Updated in the same change as any new failure mode, new alert or changed recovery procedure.
- Re-read at every release gate (`QUALITY_GATES.md` §6) for the services being released.
- An exercised runbook records the exercise date; a runbook not exercised for two quarters is treated as unexercised.

---

*Runbooks are the difference between an incident and an outage.*
