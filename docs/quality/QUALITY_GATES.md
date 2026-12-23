# Quality Gates

> **Status:** NORMATIVE · **Owner:** Engineering Lead · **Last reviewed:** P0 planning
> **Rule:** a gate is a decision point with evidence attached. Gates are never waived silently; a gate that cannot pass is reported `BLOCKED` with the failing evidence.

---

## 1. Gate ladder

Quality gates are numbered **`QG-1 … QG-5`** and are deliberately *not* numbered `G0–G6`, which are the **milestone gates** defined in the roadmap. Confusing the two causes an agent to claim a milestone it never earned.

```text
save ──► QG-1 pre-commit ──► QG-2 PR ──► QG-3 phase gate ──► QG-4 milestone gate (G0–G6) ──► QG-5 release gate
```

| Quality gate | Scale | Where defined |
|---|---|---|
| `QG-1` | local, seconds | §2 |
| `QG-2` | CI, minutes | §3 |
| `QG-3` | one phase | §4 |
| `QG-4` | one milestone (`G0–G6`) | §5 |
| `QG-5` | one production release | §6 |

Each rung is cheaper to fail at than the next. An agent that skips a rung pays for it at a later one, with interest.

---

## 2. QG-1 — Pre-commit (local, seconds)

| Check | Command | Failure policy |
|---|---|---|
| Format | Spotless apply/check | auto-fix |
| Compile | `./mvnw -q -pl <module> -am compile` | block |
| Unit tests for touched modules | `./mvnw -q -pl <module> -am test` | block |
| ArchUnit | part of the module test run | block |

An agent must not commit with a failing local test. `--no-verify` is prohibited.

---

## 3. QG-2 — Pull request / change request (CI, minutes)

All of the following must pass. Any failure blocks merge. Under ADR-0022 a change may be pushed to `main` without a PR: the same checks then run on the `main` push, after the change lands, and a failure there must be fixed or reverted before other work. GitHub dependency review runs only on PRs and is skipped for direct pushes.

P0 implementation lives in `.github/workflows/ci.yml`. The affected-project selector is `scripts/ci/select-maven-projects.sh`; root POM, wrapper, shared platform, deployment, contract, or workflow changes run the full reactor. Service-local changes select that module and its reactor dependencies. Java checks run on JDK 21; JaCoCo, Checkstyle and SpotBugs are bound to Maven `verify`. Gitleaks and GitHub dependency review run on pull requests; the repository dependency graph must be enabled for dependency review. Contract files are linted and OpenAPI compatibility is compared with the PR base, golden fixtures and gateway route-table coverage are validated in `scripts/ci/verify-contracts.sh`, and the non-Docker contract unit suite (`EventContractTest`, `ContractSuiteTest`, `GatewayRouteTableTest`, `LegacyUrlParityReportTest`) runs in CI's `contracts` job. No Pact broker is deployed (`Q-01` / `Q-134` closed S092). The reference-image Trivy gate stays fail-closed at `HIGH`/`CRITICAL`; the only exemptions are the two entries in `deploy/ci/trivy-waivers.txt`, which are authorised, time-boxed and printed on every run under §10 (ADR-0021, ISS-012, TD-011).

| # | Check | Evidence |
|---:|---|---|
| 1 | Compile + Enforcer (Java 21) | CI log |
| 2 | Unit + slice tests for affected modules (path-filtered) | CI log |
| 3 | Integration tests for affected modules | CI log |
| 4 | Coverage thresholds: 80% line on `service`/`domain`, 100% branch on the four correctness units | JaCoCo report |
| 5 | Contract verification: OpenAPI diff (breaking change needs `breaking-api` + ADR), golden/internal fixtures, AsyncAPI schema (`Q-01`/`Q-134`: no Pact broker) | CI log + committed spec |
| 6 | Static analysis: SpotBugs/Error Prone + Checkstyle | CI log |
| 7 | Dependency and container scan; fail on high/critical, except findings waived under §10 | scan report |
| 8 | Image builds; runs as non-root; Trivy clean of high once §10 waivers are applied | build log |
| 9 | No secrets in diff (secret scanner) | CI log |
| 10 | Docs updated per the `AGENTS.md` §8 matrix | reviewer checklist |
| 11 | No banned practice introduced ([`../../ENGINEERING_STANDARDS.md`](../../ENGINEERING_STANDARDS.md) §3.1); Maven Enforcer rejects H2, including transitive dependencies | Maven Enforcer + reviewer checklist |

**Reviewer checklist** (self-review by an agent, human review where available):

- [ ] Controller has no business logic, repository access or transaction.
- [ ] `@Transactional` only in `service/`.
- [ ] Money uses `BigDecimal`; rounding matches BR-01.
- [ ] Ownership check returns `404`, not `403`.
- [ ] Errors carry a stable `code` and the correct envelope for the path.
- [ ] Events written through the outbox in the same transaction.
- [ ] Consumers deduplicate on `event_id`.
- [ ] No base64, secret, token, hash or full account number in responses or logs.
- [ ] Success + validation + ownership tests present.
- [ ] Migration is forward-only and never edits an applied one.
- [ ] OpenAPI exported and committed.

---

## 4. QG-3 — Phase gate

A phase closes only when its `PHASE-P<n>.md` exit gate is satisfied. The gate always includes:

1. **Every in-scope §22.2 id green**, listed individually in the completion report.
2. **Documentation updated** per the §8 matrix.
3. **Open decisions recorded**: every `TODO(decision)` has a Q-id in `open-questions.md`.
4. **Contract diff clean or explicitly justified.**
5. **Verification command and real result** recorded in `PROGRESS.md` and the phase file.
6. **Handoff written**, with "next exact action" and "do not touch".
7. **Debt recorded**: anything deferred appears in `TECH_DEBT.md` with an owner and repayment phase.
8. **No silent incompleteness**: a skipped task is reported as skipped, not omitted.
9. **Registers exist and are current**: `ISSUES.md`, `BUGS.md`, `TECH_DEBT.md`, `open-questions.md`, `TRACEABILITY.md` updated for anything this phase touched, and every link in the document set resolves.

The phase gate is where an agent's work is judged. A completion report that omits a failing item is a false report — the most serious process failure available to an agent.

---

## 5. QG-4 — Milestone gates (G0–G6)

Defined in [`../roadmap/ROADMAP.md`](../roadmap/ROADMAP.md) §6. Summary of the evidence each requires:

| Gate | Decisive evidence |
|---|---|
| G0 Platform ready | one trace end-to-end, one alert fired, one rollback timed |
| G1 Identity ready | AUTH-1…12 green, reuse detection proven, tokens verifiable from the published JWKS (legacy replay, legacy token check and latency baseline moved to the cutover, ADR-0023) |
| G2 Read parity | shadow-diff < 0.1%, payload budget met, no base64 |
| G3 Money safe | ORD-4 race, chaos compensation, 7 days zero settlement diff |
| G4 Seller complete | full seller day in staging, PAYOUT/REV/PROMO/POS suites green |
| G5 Admin complete | admin operating day, audit rows, all 14 email templates sent |
| G6 Decommission-ready | parity report clean, canary+rollback rehearsed, 14 days zero legacy traffic |

A milestone gate is signed in the phase file that closes it, with the evidence pasted in. "Time elapsed" is never evidence.

---

## 6. QG-5 — Release gate

Before any production release:

- [ ] All applicable milestone gates signed.
- [ ] Migrations applied and verified in staging, then prod, **before** the app rolls out.
- [ ] Canary metrics compared to baseline for ≥ 30 minutes.
- [ ] Error budget healthy; no open sev-1/sev-2.
- [ ] Runbook updated for any new failure mode; on-call briefed.
- [ ] Feature flags default off for anything not fully rolled out.
- [ ] Rollback exercised in staging within the last cycle.
- [ ] Backup verified within 24 h.
- [ ] Changelog and stakeholder note published.
- [ ] Post-release verification scheduled (1 h, 24 h, 7 days).

---

## 7. Nightly and continuous gates

| Check | Cadence |
|---|---|
| Full integration suite + saga chaos tests | nightly |
| Playwright critical journeys (7) | nightly |
| ZAP baseline against staging | nightly |
| Performance smoke | nightly; load before each release |
| Migration idempotency + reconciliation | on ETL change and nightly during migration |
| Analytics replay comparison | weekly during migration |

---

## 8. Failure policy

| Situation | Action |
|---|---|
| Red build on `main` | fixing it outranks all new work; the responsible agent reports it in `ISSUES.md` |
| Flaky test | quarantine with a `BUGS.md` id and an expiry date; never silently disable |
| Gate cannot pass due to a missing dependency | report `BLOCKED` with evidence; do not weaken the gate |
| Gate cannot pass due to a bad requirement | open a Q-entry; apply the conservative default; continue |
| Coverage below threshold | add tests or justify with an ADR (rare; usually the code is wrong) |
| Security finding | fix before the phase gate; log in `ISSUES.md` with severity |
| Security finding unfixable inside a mandated baseline | only via §10: ADR + expiring waiver entry + `TECH_DEBT` row with a repayment phase; never weaken `severity`, `ignore-unfixed` or `exit-code` |
| Performance budget breach | fix before the phase gate; it is the defect the migration exists to remove |

---

## 9. Evidence discipline

- Every gate claim links to something observable: a CI run, a report file, a curl transcript, a dashboard screenshot summary, a query result.
- "Should pass", "tested locally", "will verify later" are not evidence.
- A completion report states the **exact command and its real result**, including failures.
- Evidence is pasted into the phase file, so the gate can be re-inspected six months later without rerunning anything.

---

## 10. Risk acceptance and waivers

The §8 failure policy says a gate is never weakened. When a required finding provably cannot be fixed inside a mandated dependency baseline, the gate is not weakened — instead a single, auditable, self-expiring exception is granted. The mechanism is fixed by ADR-0021; deviating from it is itself a gate failure.

| Rule | Requirement |
|---|---|
| 1 | Waivers live only in `deploy/ci/trivy-waivers.txt`, one finding id per line. |
| 2 | Every entry carries `exp:YYYY-MM-DD`. No expiry means the guard rejects the file; expiry means Trivy stops applying it and the gate fails again. |
| 3 | Only `CVE` ids are eligible. OS packages, misconfigurations, secrets and licenses never are. |
| 4 | Each entry cites an ADR and a `TECH_DEBT` row with a repayment phase. |
| 5 | The job always runs an unrestricted report pass first, so waived findings are printed on every run. A waiver is never silent. |
| 6 | The gate keeps `exit-code: 1`, `severity: HIGH,CRITICAL` and `ignore-unfixed: false`. Only listed ids are excluded. |
| 7 | A guard step asserts the file matches the ADR exactly — ids, count, and a future expiry no later than the review date. Adding an entry requires amending the ADR first. |
| 8 | Waivers are re-read at every phase gate and every release; an expired waiver whose finding persists blocks the gate. |

**Active waivers:** `CVE-2026-47884` and `CVE-2026-47890` (Spring Framework 6.2.19, no fix on the 6.2 line) until 2027-06-30, per ADR-0021, Q-37a, ISS-012 and TD-011.

---

*Gate definitions live here and in the phase files; changing them requires an ADR and an update to both. The waiver mechanism is defined by [ADR-0021](../decisions/ADR-0021-scoped-vulnerability-waiver.md).*
