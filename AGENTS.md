# AGENTS.md — Mandatory Instructions for AI Coding Agents

> **Status:** NORMATIVE — binding for every human and AI agent that writes, modifies, refactors or deletes code in this repository.
> **Version:** 1.0 · **Owner:** Software Engineering Lead · **Review cadence:** at every phase gate
> **Companion (also mandatory):** [`ENGINEERING_STANDARDS.md`](ENGINEERING_STANDARDS.md)
> **Specification:** [`spring-boot-microservices-migration.md`](spring-boot-microservices-migration.md) — §19–§23 are normative.

You are building **Psara** (formerly KhmerCraft; the code and the specification keep the old name, ADR-0027): a Java 21 / Spring Boot 3.5 multi-vendor marketplace for Cambodian stores, as 3 platform services plus 16 domain services. Scope: 81 product features, ~130 public endpoints, 57 numbered business rules, 5 state machines, ~40 domain events.

The architecture is decided. The scope is decided. The phase order is decided. **Your job is execution, not redesign.** If you believe a decision is wrong, follow §10 — do not change it mid-phase.

---

## 1. Read this first

This file is the entry point; it is not sufficient on its own. Before your first edit, read the documents that match your task.

| Your task | Read, in this order |
|---|---|
| **Any first session** | `AGENTS.md` → `ENGINEERING_STANDARDS.md` → [`docs/README.md`](docs/README.md) → [`docs/agent/PROGRESS.md`](docs/agent/PROGRESS.md) → [`docs/agent/HANDOFF.md`](docs/agent/HANDOFF.md) → [`docs/agent/EXECUTION_RULES.md`](docs/agent/EXECUTION_RULES.md) |
| **Implementing a phase** | the above, plus [`docs/phases/PHASE-P<n>.md`](docs/phases/) → [`docs/architecture/SERVICE_CATALOG.md`](docs/architecture/SERVICE_CATALOG.md) → [`docs/architecture/DATA_MODEL.md`](docs/architecture/DATA_MODEL.md) → [`docs/architecture/API_CONTRACT_STRATEGY.md`](docs/architecture/API_CONTRACT_STRATEGY.md) → spec §19.2, §19.3, §19.5, §19.6, §20 |
| **Changing a schema** | + [`docs/architecture/DATA_MODEL.md`](docs/architecture/DATA_MODEL.md) → spec §6.2, §21 |
| **Changing an API** | + [`docs/architecture/API_CONTRACT_STRATEGY.md`](docs/architecture/API_CONTRACT_STRATEGY.md) → spec §19.5, §19.6, §20 |
| **Publishing / consuming events** | + [`docs/architecture/EVENT_AND_SAGA_DESIGN.md`](docs/architecture/EVENT_AND_SAGA_DESIGN.md) → spec §19.8, Appendix A |
| **Security-sensitive change** | + [`docs/architecture/SECURITY_ARCHITECTURE.md`](docs/architecture/SECURITY_ARCHITECTURE.md) → spec §8, §12.8, §19.3 |
| **Platform / infra / CI change** | + [`docs/architecture/INFRASTRUCTURE_AND_DEPLOYMENT.md`](docs/architecture/INFRASTRUCTURE_AND_DEPLOYMENT.md) → spec §13, §14 |
| **Architecture decision** | + [`docs/decisions/ADR-INDEX.md`](docs/decisions/ADR-INDEX.md) → [`docs/decisions/ADR-TEMPLATE.md`](docs/decisions/ADR-TEMPLATE.md) |
| **Fixing a defect** | + [`docs/agent/BUGS.md`](docs/agent/BUGS.md) → [`docs/agent/MISTAKES.md`](docs/agent/MISTAKES.md) → [`docs/agent/LESSONS_LEARNED.md`](docs/agent/LESSONS_LEARNED.md) |
| **Any website (frontend) work** | Not in this repository. The website is a separate project, `Psara-Frontend` (locally `D:\Psara\Psara-Frontend`), with its own `AGENTS.md`. See [`ADR-0028`](docs/decisions/ADR-0028-new-nextjs-frontend.md). Never copy or port the old Angular app. |
| **Adding a test** | + [`docs/quality/TEST_STRATEGY.md`](docs/quality/TEST_STRATEGY.md) → spec §22.2 |
| **Ending a session** | → §7 of this file (non-optional) |

**Acknowledgement requirement:** the first line of your session-log entry must name the documents you read. If you did not read them, you are not permitted to write code.

---

## 2. Source of truth and precedence

When two documents disagree, the higher row wins. Never resolve a conflict silently — record it (§10).

| Rank | Source | Authority |
|---:|---|---|
| 1 | `spring-boot-microservices-migration.md` §19–§23 | Normative build spec: decisions, enums, business rules, state machines, contracts, DDL, build order |
| 2 | `ENGINEERING_STANDARDS.md` | How code must be written; quality gates; banned practices |
| 3 | `docs/architecture/*`, `docs/decisions/ADR-*.md` | System design and accepted decisions derived from rank 1 |
| 4 | `docs/phases/PHASE-P<n>.md` | Current phase tasks and acceptance criteria |
| 5 | `docs/agent/*` | Live state: progress, handoff, defects, debt, lessons |
| 6 | `spring-boot-microservices-migration.md` §1–§18, appendices | Rationale. Use for *why*, never to override §19–§23 |

Inside §19: a numbered **BR** beats prose; an explicit **enum** beats an example; **§19.6** beats any illustrative JSON elsewhere.

---

## 3. Hard rules (non-negotiable)

Violating any of these is a defect, even if the code compiles and tests pass.

**Scope and spec discipline**

- **A-1 — Build only what is specified.** Every feature exists in §9, every endpoint in §20, every rule in §19.3. No invented endpoints, fields, flags or "nice-to-haves". If something is missing, §10 applies.
- **A-2 — Parity before improvement.** Features marked *Parity* in §9 reproduce documented behaviour **exactly**: path, method, status, error code, JSON field names, pagination keys. Only listed *Parity + fix* deviations are permitted.
- **A-3 — Preserve the legacy contract.** Legacy paths stay (`/auth`, `/api/products`, …); `/api/v1` aliases are additive. Never rename a response field, change a status code or drop a key the Angular client reads.
- **A-4 — One phase at a time.** Work strictly in §22.1 order (P0 → P13). Do not start a phase whose dependency is red. Do not pre-build tables or endpoints for later phases.

**Architecture**

- **A-5 — One database per service.** No service reads another's schema. No cross-schema SQL, no shared entities, no cross-service `@ManyToOne`. Cross-service data comes via API or events.
- **A-6 — Transactions are local.** One aggregate, one local transaction. Cross-service consistency uses the transactional outbox plus idempotent consumers. A remote call inside a write transaction is allowed only if it is an idempotent, compensable step (stock reserve) and its compensation ships in the same change.
- **A-7 — Ownership is 404, never 403.** Another tenant's resource returns `404`. `403` means "authenticated but wrong role". Applies to stores, orders, reviews, payouts, POS, support cases, slides, addresses.
- **A-8 — Idempotent everything that can retry.** Mutations accept `Idempotency-Key`; consumers de-duplicate on `event_id`; stock reserve/release is keyed by `orderId`; payment settlement is guarded by unique `tran_id`.

**Money, time, identity**

- **A-9 — Money is `BigDecimal` / `NUMERIC(14,2)`.** `HALF_UP` to 2 decimals at every step the legacy code rounds (BR-01). `double`/`float` for money is a defect. USD only (D6, D16).
- **A-10 — Never trust the request for prices, totals, roles or flags.** Re-read from the database. `role`, `sellerId`, `verifiedPurchase`, `totalAmount`, `subtotal`, `deliveryFee`, plan price and status are server-derived.
- **A-11 — IDs are UUIDv7.** Never expose sequential ids. `legacy_id` exists only for migration traceability.
- **A-12 — Time is stored UTC** (`TIMESTAMPTZ`, `Instant`), rendered in `Asia/Phnom_Penh`, serialized ISO-8601 UTC.

**Data and messaging**

- **A-13 — Flyway is the only schema authority.** `ddl-auto: validate`, `open-in-view: false`, forward-only `V<n>__description.sql`, never edit an applied migration. Destructive change = expand → migrate → contract.
- **A-14 — Events go through the outbox**, written in the same transaction as the state change, published after commit, using the Appendix A envelope. Consumers are idempotent, skip unknown `type` values, and never assume global ordering.
- **A-15 — No base64 in any response.** Media is a URL or media id. A 24-item product page stays under the §12.9 size budget (< 250 KB).

**Security**

- **A-16 — Never log or return secrets or PII internals.** No passwords, hashes, tokens, cookies, full account numbers, base64 payloads or raw provider signatures. Mask phone/email in analytics. Errors never include stack traces.
- **A-17 — No credentials in code or committed config.** Secrets come from environment/secret manager. A missing security-critical config fails startup; it never falls back to a default.
- **A-18 — Validate at the boundary** with Bean Validation per §19.5; reject unknown fields where the legacy schema was `.strict()`; validate uploads (MIME, size, dimensions) server-side.

**Quality**

- **A-19 — Tests ship with the code.** A phase is complete only when its §22.2 tests pass. Every endpoint gets a success test and a validation test; every endpoint that reads or mutates a tenant-scoped resource additionally gets a cross-tenant `404` test. A public, non-tenant endpoint (catalog listing, categories, share preview, payment callback) substitutes its documented negative case — never nothing.
- **A-20 — Green build before you report.** `./mvnw -q verify` plus the phase subset must pass from a clean checkout with only Docker running. If it needs a manual step, fix the build.
- **A-21 — No unexplained contract diff.** OpenAPI is exported and committed; differences are either absent or explicitly justified.
- **A-22 — Documentation is part of the change.** Anything affecting a standard, contract, schema, event or decision updates the relevant doc in the same change (§8). An outdated blueprint is a defect.

**Agent conduct**

- **A-23 — Never guess silently.** Resolve ambiguity via §10 and record a `TODO(decision)` plus an open question. A documented guess is acceptable; an undocumented one is a defect.
- **A-24 — Leave the workspace resumable.** Every session ends with `HANDOFF.md`, `SESSION_LOG.md` and `PROGRESS.md` updated (§7).

---

## 4. Session protocol

### 4.1 Start (mandatory, before any edit)

1. Read the §1 documents for your task type; name them in the session log.
2. Read `docs/agent/PROGRESS.md`; identify the single `IN_PROGRESS` phase.
3. Read `docs/agent/HANDOFF.md`; note "next exact action" and "do not touch".
4. Read `docs/agent/ISSUES.md`; check for blockers on your phase.
5. Confirm your phase's dependencies are `DONE`. If not, stop and report.
6. Claim the phase: set it `IN_PROGRESS` in `PROGRESS.md` (agent id, date, scope).
7. Run the phase verification command **before** changing anything, to establish a baseline.
8. Confirm the mandatory registers exist before citing them: `PROGRESS.md`, `HANDOFF.md`, `ISSUES.md`, `BUGS.md`, `MISTAKES.md`, `TECH_DEBT.md`, `LESSONS_LEARNED.md`, `TRACEABILITY.md`, `docs/ops/RUNBOOK_INDEX.md`. If one is missing, create it from its template with an honest status and log the gap in `ISSUES.md` — do not skip the reading step and do not report it as read.

### 4.2 During

- One phase per session; one in-flight item per module.
- One endpoint or one rule per commit, with its tests.
- Re-run the narrowest relevant test after each logical change; run the module suite before reporting.
- Tick task checkboxes in the phase file as you go.
- Log defects, wrong assumptions and hidden dependencies immediately in `ISSUES.md`/`BUGS.md`; never work around them silently.

### 4.3 End (mandatory)

1. Run the phase test command; record the real pass/fail counts.
2. Update `PROGRESS.md` (status, checkboxes, %, command + result).
3. Append to `SESSION_LOG.md` (append-only; never rewrite history).
4. Rewrite `HANDOFF.md` (§7).
5. Update `TECH_DEBT.md`, `BUGS.md`, `MISTAKES.md`, `LESSONS_LEARNED.md`, `open-questions.md` as needed.
6. If the phase is complete: run the exit gate, write the completion report (§9), set the phase `DONE`.

---

## 5. Task workflow for a single endpoint

The loop from spec §23.2. Same order, every time.

| Step | Action | Output |
|---:|---|---|
| 1 | Read the §20 endpoint row, its §19.5 validation rows, its §19.6 response shape, and every BR it cites | task notes |
| 2 | Write the Flyway migration if a table/column is missing (start from §6.2 + §21; invent nothing) | `V<n>__*.sql` |
| 3 | Write the domain model using the exact §19.2 enum | `domain/` |
| 4 | Put each non-trivial rule in a named policy class (`OrderStateMachine`, `CommissionCalculator`, `SlidePricer`, `DeliveryFee`) — one rule, one place | `domain/` policy |
| 5 | Write the application service with `@Transactional` at the right boundary | `service/` |
| 6 | Write the controller with Bean Validation per §19.5 and the exact success status | `api/` |
| 7 | Map every documented failure to its stable `code` and status in the global handler | error mapping |
| 8 | Write tests: §22.2 rows + ownership + validation | `src/test/` |
| 9 | Publish events through the outbox in the same transaction | `event/` |
| 10 | Export OpenAPI to `contracts/openapi/<service>.yaml`, run the contract diff | committed spec |
| 11 | Tick the phase checkbox; update affected docs (§8) | docs |

A controller never contains business logic, touches a repository, or opens a transaction.

---

## 6. Definition of done

Full checklists: [`docs/quality/DEFINITION_OF_DONE.md`](docs/quality/DEFINITION_OF_DONE.md).

**A change is done when** it compiles on Java 21, all affected tests pass, it matches §19/§20 exactly, it has ownership and validation tests, errors carry stable codes, events go through the outbox, logs are clean of secrets, and the docs it affects are updated.

**A phase is done when** every task is ticked, every in-scope §22.2 test ID is green, the `PHASE-P<n>.md` exit gate is satisfied, the OpenAPI diff is clean or justified, and the completion report (§9) is written into the phase file and `PROGRESS.md`.

**Waiting is not done.** A `TODO`, skipped test, disabled check or "will fix later" fails the exit gate — log it in `TECH_DEBT.md` and say so in the report.

---

## 7. Handoff requirements

`docs/agent/HANDOFF.md` is rewritten each session and always contains, in this order:

1. **Phase state** — current phase, status, last completed task, next exact action (file + method).
2. **Verification status** — exact commands run and their real result. Never "should pass".
3. **Files touched** — path + one-line purpose.
4. **Open decisions** — anything awaiting a human, with the default applied.
5. **Known broken / partial** — explicit list, or an explicit "nothing is broken".
6. **Do not touch** — files or modules owned by another agent or a later phase.
7. **Environment notes** — JDK path, Docker state, ports, local fixture credentials (seed accounts only).

`SESSION_LOG.md` is append-only history; `HANDOFF.md` is a rewritten snapshot. Both are mandatory.

---

## 8. Documentation update matrix

If you change X, update Y **in the same change**. Reporting an update you did not make is a false completion report.

| What changed | Must update |
|---|---|
| Any endpoint | `contracts/openapi/<service>.yaml`, phase file, `API_CONTRACT_STRATEGY.md` if policy changed |
| A rule interpretation | `docs/decisions/open-questions.md`, plus an ADR if it becomes permanent |
| Schema / migration | `docs/architecture/DATA_MODEL.md` |
| An event | `docs/architecture/EVENT_AND_SAGA_DESIGN.md`, AsyncAPI, `ISSUES.md` gap note |
| A service boundary | `docs/architecture/SERVICE_CATALOG.md` + ADR |
| Auth, tokens, rate limits, secrets, RBAC | `docs/architecture/SECURITY_ARCHITECTURE.md` |
| CI, images, environments, probes, SLOs | `INFRASTRUCTURE_AND_DEPLOYMENT.md`, `OBSERVABILITY_AND_SLO.md` |
| A permanent decision | new `docs/decisions/ADR-00NN.md` + `ADR-INDEX.md` |
| Test strategy, thresholds, banned tools | `docs/quality/TEST_STRATEGY.md` |
| A quality gate | `docs/quality/QUALITY_GATES.md` |
| A blocker, risk or dependency change | `docs/agent/ISSUES.md` |
| A fixed defect | `docs/agent/BUGS.md` (status + root cause) |
| A repeated agent error | `docs/agent/MISTAKES.md` + `LESSONS_LEARNED.md` |
| Deferred or accepted shortfall | `docs/agent/TECH_DEBT.md` (with repayment phase) |
| Phase progress | `docs/agent/PROGRESS.md` + phase checkboxes |

---

## 9. Completion report format

Append exactly this to `PHASE-P<n>.md` **and** `PROGRESS.md`, then set the phase `DONE`:

```text
Phase: P<n> — <name>
Endpoints: <count> — <METHOD /path> x N
BRs covered: BR-xx … BR-yy
Tests: <count> added, green (`./mvnw -q -pl <module> -am test`)
Test IDs green: <every in-scope §22.2 id>
Migrations: <V1__…, V2__…>
Events published: <types>
Events consumed: <types>
Deviations: none | <TODO(decision) ids + open-question links>
Contract diff: clean | <differences + justification>
Docs updated: <files>
Verification: <exact command> -> <actual result>
Handoff written: yes
```

A phase with unexplained contract differences is not done.

---

## 10. When the specification is silent

Never guess silently. In order:

1. If legacy behaviour is documented anywhere, choose the option that preserves it.
2. If nothing is documented, choose the simplest option consistent with §19.
3. Mark the code:

```java
// TODO(decision): <question>. Default applied: <choice>. See docs/decisions/open-questions.md.
```

4. Append the question to `docs/decisions/open-questions.md` with endpoint, options and the default applied.
5. Continue; do not block the phase.

If two normative statements conflict: prefer the one that preserves the legacy API, and record the conflict in `open-questions.md`. If a document contradicts spec §19–§23, the spec wins and you fix the document in the same change.

**Never** do these to unblock yourself: invent a rule, add an endpoint, disable a test, weaken validation, remove a security check, or edit an applied migration.

---

## 11. Multi-agent coordination

Multiple agents and sessions work this project in sequence, sometimes in parallel on independent services.

- **One phase owner at a time.** `PROGRESS.md` shows a single `IN_PROGRESS` phase. Parallelism is allowed only inside a phase, across services that have no dependency edge (see `docs/roadmap/ROADMAP.md`), and each parallel unit is listed in `HANDOFF.md` before it starts.
- **File-level ownership.** Never edit a file another agent is actively changing. The `HANDOFF.md` "Do not touch" list is authoritative.
- **No cross-phase refactoring.** Do not tidy, rename or restructure code owned by a completed phase without an ADR and an explicit task.
- **Branch discipline.** Start a short-lived topic branch from the latest `main` and use a type/phase/scope name such as `feat/p0-platform-test-t8`. When the owner asks to merge, squash-merge the branch into an up-to-date local `main` and push `main` directly; a pull request is optional. Run the strongest local verification available before pushing, check the CI run on the pushed `main` commit afterwards, and never force-push `main`. Do not keep a long-lived `develop` branch. See ADR-0022 (supersedes the PR-only rule of ADR-0020).
- **Commit discipline.** Make each commit one independently reviewable logical change and a sensible rollback unit. Keep implementation, its tests, and required documentation together when they describe one outcome; do not create one commit per file or bundle unrelated work into one commit. Message format: `<phase>/<service>: <imperative summary> (<BR, endpoint, or task id>)`, for example `P5/order-service: enforce cancel releases stock once (BR-11, ORD-9)`. See ADR-0020.
- **Merge discipline.** Keep a branch to one task or tightly coupled outcome; separate independent work into separate branches. Squash-merge one coherent task to keep `main` linear and make the merged outcome easy to revert; split a branch first if its parts need independent rollback. A pull request, when used, follows the same scope rule.
- **Conflict resolution between agents:** the lower phase number wins on a shared file; a red build wins over everything — fixing it outranks new work.
- **Escalation:** if two agents disagree on behaviour, it becomes an `open-questions.md` entry and the earlier phase's documented behaviour stands until a human decides.

---

## 12. Reference: commands and entry points

```bash
# infrastructure (must be running before any service test)
docker compose -f deploy/compose/docker-compose.dev.yml up -d

# whole build
./mvnw -q verify

# one service with its dependencies
./mvnw -q -pl services/order-service -am test

# run a service against dev infrastructure
./mvnw -pl services/order-service spring-boot:run -Dspring-boot.run.profiles=dev

# migrations only
./mvnw -pl services/order-service flyway:migrate

# contract check
./mvnw -q -pl contracts verify
```

Build order and acceptance test IDs: spec §22.1 / §22.2. Seed accounts: spec §22.3 (`admin@khmercraft.dev` / `Admin#12345`, and peers — local fixtures only, never production).

---

*End of AGENTS.md. If this file and the specification ever disagree, the specification wins and this file is corrected in the same change.*
