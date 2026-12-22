# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S070 · 2026-12-22 · Agent: Claude · Branch: `feat/p9-payout-service` (from `main` `5b428dd`, uncommitted)

## 1. Phase state

- **Current phase:** P9 — Payouts (`services/payout-service`), started under exception `ISS-023` (P5/P7 gates still open).
- **Last completed work:** `payout-service` `P9-T1`–`P9-T11`, `P9-T13`, `P9-T12` partial; order-service COD fix `BUG-040` and settlement fields on `GET /internal/orders/{id}`; payout error codes in platform-common; OpenAPI `payout-service.yaml`; AsyncAPI `payout.*` + `PaymentRefundedData`. See `SESSION_LOG.md` S070.
- **Next exact action:** owner review, then commit, squash-merge `feat/p9-payout-service` to `main`, push (commit message: `p9/payout: implement payout-service and COD settlement fix (P9-T1 to P9-T13, PAYOUT-1 to PAYOUT-12, BUG-040)`).

## 2. Verification status

- `.\mvnw.cmd -B -pl services/order-service,services/payout-service -am verify` — exit 0, BUILD SUCCESS (5:34 min); all tests green, JaCoCo/Checkstyle/SpotBugs green.
- Contract lint (redocly) and AsyncAPI validate — valid. `git diff --check` — exit 0.
- Full `.\mvnw.cmd -B clean verify` — started; pushed before it finished (owner asked not to wait). Scoped `-pl services/order-service,services/payout-service -am verify` was green; main CI is the full-build check.

## 3. Open items for the owner

- **G4 payout gate:** bank-statement reconciliation of legacy paid payouts is not done (needs bank records and a live ETL run, Q-83). Left unticked.
- **Decisions with defaults applied:** Q-74…Q-86 in `open-questions.md` — notably Q-79 (data URLs input only, stored via media-service), Q-80 (refund after payout: frozen, no clawback), Q-81 (run-due only on the Phnom Penh payout day), Q-84 (admins see masked account numbers), Q-85 (no `Idempotency-Key` replay yet).
- **Bugs found outside P9 scope:** `BUG-041` order-service overwrites `refundedAmount` per refund instead of adding; `BUG-042` media-service rejects PDF data URIs, so PDF payout receipts fail in a real deployment.
- Port clash still unreported: media-service and review-service both default to 8089 (payout-service uses 8090).

## 4. Do not

- Touch `.kilo/`, open `deploy/compose/.env`, alter `edl-*` containers, or edit applied migrations. `V2__payout_schema.sql` is not applied anywhere yet and may still change before merge.
