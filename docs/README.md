# KhmerCraft — Documentation Index

> **Status:** ACTIVE · **Owner:** Software Engineering Lead · **Last reviewed:** P0 planning
> **This is the map.** `AGENTS.md` is the law; the specification is the source of truth; this index tells you where everything lives.

---

## 1. Reading order by role

| I am… | Read in this order |
|---|---|
| **A new AI agent, first session** | [`../AGENTS.md`](../AGENTS.md) → [`../ENGINEERING_STANDARDS.md`](../ENGINEERING_STANDARDS.md) → [`agent/EXECUTION_RULES.md`](agent/EXECUTION_RULES.md) → [`agent/PROGRESS.md`](agent/PROGRESS.md) → [`agent/HANDOFF.md`](agent/HANDOFF.md) → the phase file you own |
| **An agent about to code a phase** | the above → [`phases/PHASE-P<n>.md`](phases/) → [`architecture/SERVICE_CATALOG.md`](architecture/SERVICE_CATALOG.md) → [`architecture/DATA_MODEL.md`](architecture/DATA_MODEL.md) → [`architecture/API_CONTRACT_STRATEGY.md`](architecture/API_CONTRACT_STRATEGY.md) → spec §19.2/§19.3/§19.5/§19.6/§20 |
| **An architect** | [`architecture/SYSTEM_ARCHITECTURE.md`](architecture/SYSTEM_ARCHITECTURE.md) → [`architecture/SERVICE_CATALOG.md`](architecture/SERVICE_CATALOG.md) → [`decisions/ADR-INDEX.md`](decisions/ADR-INDEX.md) → spec §3, §5, §6 |
| **A platform / DevOps agent** | [`architecture/INFRASTRUCTURE_AND_DEPLOYMENT.md`](architecture/INFRASTRUCTURE_AND_DEPLOYMENT.md) → [`architecture/OBSERVABILITY_AND_SLO.md`](architecture/OBSERVABILITY_AND_SLO.md) → [`ops/RUNBOOK_INDEX.md`](ops/RUNBOOK_INDEX.md) → spec §13, §14 |
| **A security reviewer** | [`architecture/SECURITY_ARCHITECTURE.md`](architecture/SECURITY_ARCHITECTURE.md) → [`quality/TEST_STRATEGY.md`](quality/TEST_STRATEGY.md) §security tests → spec §8, §12.8 |
| **An implementer of money paths** (order, payment, payout) | [`architecture/EVENT_AND_SAGA_DESIGN.md`](architecture/EVENT_AND_SAGA_DESIGN.md) → [`phases/PHASE-P5.md`](phases/PHASE-P5.md), [`PHASE-P6.md`](phases/PHASE-P6.md), [`PHASE-P9.md`](phases/PHASE-P9.md) → spec §19.3 BR-01…BR-28, §19.7 |
| **A project owner / stakeholder** | [`architecture/USER_FLOWS.md`](architecture/USER_FLOWS.md) → [`roadmap/ROADMAP.md`](roadmap/ROADMAP.md) → [`agent/PROGRESS.md`](agent/PROGRESS.md) → spec §9, §16 |
| **Debugging a regression** | [`agent/BUGS.md`](agent/BUGS.md) → [`agent/MISTAKES.md`](agent/MISTAKES.md) → [`agent/LESSONS_LEARNED.md`](agent/LESSONS_LEARNED.md) |

---

## 2. Document map

### 2.1 Root (mandatory)

| File | Purpose | Status |
|---|---|---|
| [`../AGENTS.md`](../AGENTS.md) | Entry point for every agent: mandatory reading, hard rules A-1…A-24, session protocol, doc-update matrix, completion report | NORMATIVE |
| [`../ENGINEERING_STANDARDS.md`](../ENGINEERING_STANDARDS.md) | Engineering principles, layering, coding standards, banned practices, testing/observability/performance standards, change discipline | NORMATIVE |
| [`../spring-boot-microservices-migration.md`](../spring-boot-microservices-migration.md) | The build specification. §19–§23 normative; §1–§18 rationale | SPEC |

### 2.2 Architecture

| File | Answers |
|---|---|
| [`architecture/SYSTEM_ARCHITECTURE.md`](architecture/SYSTEM_ARCHITECTURE.md) | What the system looks like at runtime: contexts, request path, deployment shape, failure domains, migration strategy |
| [`architecture/SERVICE_CATALOG.md`](architecture/SERVICE_CATALOG.md) | Which service owns what, its tables, its sync and async edges, its phase, its owner |
| [`architecture/DATA_MODEL.md`](architecture/DATA_MODEL.md) | Who owns which data, how it crosses boundaries, every table by service, constraints that carry invariants |
| [`architecture/API_CONTRACT_STRATEGY.md`](architecture/API_CONTRACT_STRATEGY.md) | Legacy vs `/api/v1`, error envelopes, pagination, gateway rewrites, docs generation, deprecation |
| [`architecture/EVENT_AND_SAGA_DESIGN.md`](architecture/EVENT_AND_SAGA_DESIGN.md) | Event catalog, envelope, outbox mechanics, consumers, checkout/refund/payout sagas, compensation matrix |
| [`architecture/SECURITY_ARCHITECTURE.md`](architecture/SECURITY_ARCHITECTURE.md) | Trust boundaries, tokens, RBAC, tenancy, rate limits, secrets, webhooks, audit, threat model |
| [`architecture/OBSERVABILITY_AND_SLO.md`](architecture/OBSERVABILITY_AND_SLO.md) | SLOs, metrics, logs, traces, dashboards, alert rules, runbook linkage |
| [`architecture/INFRASTRUCTURE_AND_DEPLOYMENT.md`](architecture/INFRASTRUCTURE_AND_DEPLOYMENT.md) | Environments, images, compose topology, CI/CD, migrations in the pipeline, rollback, scaling, cost |
| [`architecture/USER_FLOWS.md`](architecture/USER_FLOWS.md) | How the product behaves end to end: buyer, seller, admin journeys; checkout, payment, payout and POS flows; state machines; event flow (descriptive, Mermaid) |

### 2.3 Decisions

| File | Contents |
|---|---|
| [`decisions/ADR-INDEX.md`](decisions/ADR-INDEX.md) | Every ADR, status, and the locked spec decisions D1–D16 |
| [`decisions/ADR-TEMPLATE.md`](decisions/ADR-TEMPLATE.md) | How to write one |
| [`decisions/ADR-INDEX.md`](decisions/ADR-INDEX.md) §3 | **ADR-0001 … ADR-0016** — the locked decisions D1–D16, recorded *inline in the index on purpose* (they are already normative in spec §19.1; separate files would create a second source of truth) |
| [`decisions/ADR-0017`](decisions/ADR-0017-service-module-structure.md) … [`ADR-0019`](decisions/ADR-0019-dual-error-envelope.md) | Standalone files: build-planning decisions the specification does not resolve |
| [`decisions/open-questions.md`](decisions/open-questions.md) | Every `TODO(decision)`, its default, and who decides |

### 2.4 Plan

| File | Contents |
|---|---|
| [`roadmap/ROADMAP.md`](roadmap/ROADMAP.md) | P0–P13 phases, dependency graph, parallelisation, gates G0–G6, effort, critical path, risks per phase |
| [`phases/PHASE-P0.md`](phases/PHASE-P0.md) … [`PHASE-P13.md`](phases/PHASE-P13.md) | One file per phase: objective, scope (endpoints, BRs, tables, events), ordered tasks, dependencies, tests, exit gate, risks, completion report slot |

### 2.5 Quality

| File | Contents |
|---|---|
| [`quality/TEST_STRATEGY.md`](quality/TEST_STRATEGY.md) | Test pyramid, per-service suites, acceptance-test catalog mapping (§22.2), security/performance/migration tests, fixtures, CI gates |
| [`quality/QUALITY_GATES.md`](quality/QUALITY_GATES.md) | Pre-commit → PR → phase gate → release gate, with exact checks and failure policy |
| [`quality/DEFINITION_OF_DONE.md`](quality/DEFINITION_OF_DONE.md) | Change-level, endpoint-level, service-level, phase-level, feature-level DoD |

### 2.6 Agent operating system

| File | Contents |
|---|---|
| [`agent/EXECUTION_RULES.md`](agent/EXECUTION_RULES.md) | Strict operational protocol: claiming work, WIP limits, tool discipline, verification, reporting, escalation |
| [`agent/PROGRESS.md`](agent/PROGRESS.md) | Live status board: phase, task, %, verification command and result, blockers |
| [`agent/HANDOFF.md`](agent/HANDOFF.md) | Current session handoff (rewritten every session) |
| [`agent/SESSION_LOG.md`](agent/SESSION_LOG.md) | Append-only history of sessions |
| [`agent/ISSUES.md`](agent/ISSUES.md) | Blockers, risks, dependencies, spec gaps |
| [`agent/BUGS.md`](agent/BUGS.md) | Defect register with root cause and regression test id |
| [`agent/MISTAKES.md`](agent/MISTAKES.md) | Agent error log and the prevention rule added for each |
| [`agent/TECH_DEBT.md`](agent/TECH_DEBT.md) | Accepted debt with owner and repayment phase |
| [`agent/LESSONS_LEARNED.md`](agent/LESSONS_LEARNED.md) | Durable knowledge, indexed by symptom |
| [`agent/TRACEABILITY.md`](agent/TRACEABILITY.md) | Feature (1–81) → service → endpoints → BRs → test ids → phase |

### 2.7 Operations

| File | Contents |
|---|---|
| [`ops/RUNBOOK_INDEX.md`](ops/RUNBOOK_INDEX.md) | Every alert mapped to a runbook; the eight runbooks required before production |
| [`ops/RUNBOOK_TEMPLATE.md`](ops/RUNBOOK_TEMPLATE.md) | Symptom → dashboards → first three checks → decision tree → escalation |

---

## 3. The 60-second orientation

**What we are building.** A Java 21 / Spring Boot 3.5 re-platforming of an Express + MongoDB marketplace (KhmerCraft) into **19 deployables — 16 domain services plus 3 platform services (gateway, discovery, config)** — behind one Spring Cloud Gateway, with PostgreSQL-per-service, RabbitMQ events, and the existing Angular client unchanged.

**How we build it.** Strangler-fig with gateway weights. Build strictly in the order of spec §22.1 (P0 → P13). Every phase has an exit gate, an acceptance-test set from §22.2, and a completion report. Nothing is "done" without green tests and updated docs.

**The ten things most often gotten wrong** (each has cost real projects their migration):

1. Money as `double`, or rounding in a different place than BR-01.
2. Trusting `price`, `total`, `role` or `verifiedPurchase` from a request.
3. Returning `403` for another tenant's resource instead of `404`.
4. Cross-service joins or a shared database schema.
5. A synchronous remote call inside a write transaction with no compensation.
6. Events published outside the outbox, so a crash loses them.
7. Consumers that are not idempotent, so a redelivery double-decrements stock.
8. A payment webhook that settles twice, or that settles from the callback instead of `check-transaction-2`.
9. Base64 images surviving into a "fixed" catalog response.
10. A phase reported complete with an unexplained contract diff or a skipped test.

---

## 4. Directory layout of this documentation set

```text
/
├── AGENTS.md                          # normative entry point
├── ENGINEERING_STANDARDS.md           # normative engineering rules
├── spring-boot-microservices-migration.md
└── docs/
    ├── README.md                      # this file
    ├── architecture/                   # 9 documents
    ├── decisions/                      # ADR index (holds ADR-0001…0016 inline), 3 standalone ADRs, template, open questions
    ├── roadmap/ROADMAP.md
    ├── phases/PHASE-P0..P13.md         # 14 phase specifications
    ├── quality/                        # test strategy, gates, definition of done
    ├── agent/                          # 10 operational documents
    └── ops/                            # runbook index + template
```

Code will be added alongside: `platform/`, `platform-services/`, `services/`, `contracts/`, `deploy/`, `ops/migration/` (spec §11.1). Documentation paths in this set are stable — agents link to them, so renaming a document requires updating every reference in the same change.

---

## 5. How this document set is maintained

- Each document carries **Status**, **Owner** and **Last reviewed** in its header.
- Status values: `DRAFT` (not binding), `ACTIVE` (binding guidance), `NORMATIVE` (violation is a defect), `SUPERSEDED` (kept for history, points at its replacement).
- Reviewed at every phase gate (see [`quality/QUALITY_GATES.md`](quality/QUALITY_GATES.md)); a document that is no longer true is a defect, not a stale page.
- Update obligations: [`../AGENTS.md`](../AGENTS.md) §8.

---

*Navigation is part of the system. If a link here is broken or a document is missing, log it in [`agent/ISSUES.md`](agent/ISSUES.md) and fix it in the same change.*
