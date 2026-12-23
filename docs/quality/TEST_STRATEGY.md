# Test Strategy

> **Status:** ACTIVE · **Owner:** QA + Engineering · **Last reviewed:** P0 planning
> **Source:** spec §12, §22.2, §12.8–§12.10 · Normative on conflict: spec §19–§23
> **Rule:** tests are not a phase; they ship with the code that they cover (A-19).

---

## 1. Shape of the suite

Microservices multiply integration points, so the suite is weighted toward fast tests with a thin, deliberate layer of slow ones.

| Layer | Share | Runtime budget | Runs on | Tools |
|---|---:|---|---|---|
| Unit (domain, policies, pricing, state machines) | ~65% | < 2 min total | every save / pre-commit | JUnit 5, AssertJ, parameterised tests |
| Slice (`@WebMvcTest`, `@DataJpaTest`) | ~20% | < 5 min | every push | MockMvc, Testcontainers Postgres |
| Integration (full context) | ~10% | < 15 min | every PR | `@SpringBootTest`, Testcontainers (Postgres, Rabbit, Redis) |
| Contract | ~3% | < 5 min | every PR | OpenAPI diff, golden/internal fixtures, AsyncAPI schema |
| End-to-end | ~2% | < 20 min | nightly + pre-release | Playwright against compose |

**Coverage is per package, not global:** 80% line on `service/` and `domain/`; **100% branch** on the four correctness units (order state machine, pricing/delivery fee, commission/payout, stock reservation). Generated code, DTOs and config are excluded in JaCoCo. Chasing coverage on mappers is explicitly discouraged.

---

## 2. Unit tests — the highest-value layer

Pure JUnit + AssertJ, no Spring context, no database.

| Suite | Must cover |
|---|---|
| `OrderStateMachineTest` | every legal transition × every permitted actor, every illegal pair × every actor, terminal states, `ALREADY_IN_STATUS` |
| `PricingTest` | line totals, flat delivery fee (3.50 / free at 50), rounding `HALF_UP` at each boundary, no client totals |
| `CommissionTest` | rate application, rounding, proration on partial refund, negative net for COD, zero-amount edge cases |
| `PayoutScheduleTest` | weekly/biweekly (even-week rule)/monthly first-weekday, `nextPayoutDate` around month and year boundaries, timezone |
| `StockReservationTest` | success, oversell rejection, release idempotency, partial-release, replay by `orderId` |
| `PaymentSignatureTest` | known vectors, field-order sensitivity, tampered payload rejection |
| `TokenServiceTest` | rotation, reuse detection, expiry, denylist, `ver` mismatch |
| `ReviewEligibilityTest` | delivered-only, product-in-order, one-per-order-item, verified flag |
| `SlidePricerTest` | free days, billable days, zero-price slides, `isPaid` semantics |
| `ShiftReconciliationTest` | expected cash, variance, adjustment, refund interaction |
| `EffectivePlanTest` | lapsed plan reads `STARTER` without a scheduler |

Use parameterised tests (`@MethodSource`, `@CsvSource`) for the state machines and money math — they are the highest-value tests in the system, and they double as documentation of the rules.

---

## 3. Slice tests

**Web slice** (`@WebMvcTest` + MockMvc): status codes, validation messages per endpoint field, the correct error envelope for the path (legacy vs `/api/v1`), security outcomes (`401` / `403` / `404`), pagination defaults and caps, unknown-field rejection.

**Persistence slice** (`@DataJpaTest` + Testcontainers Postgres, **H2 banned**): unique constraints, partial unique indexes, check constraints, optimistic locking (`@Version`) conflicts, JSONB mapping, every custom query and `Specification` branch. The root Maven Enforcer rejects `org.h2database:h2`, including transitive dependencies.

**Mapping tests:** MapStruct/hand-written mappers compared to golden JSON fixtures, so a field rename fails loudly rather than silently dropping data.

**ArchUnit:** layer direction (`api → service → domain ← repo`), no `@Transactional` outside `service/`, no repository use from `api/`, no domain types in `platform-*`, no cross-service entity imports.

---

## 4. Integration tests

`platform-test` provides `AbstractIntegrationTest`, which starts shared Postgres, RabbitMQ and password-protected Redis containers once per JVM and wires the application with `RANDOM_PORT`. Its integration test verifies the HTTP port and all three dependency connections. The base also installs an in-memory RS256 test decoder that uses the production claim validators.

Per service, assert:
- Full request → database → response for each endpoint.
- Outbox: state change and event row commit in one transaction; the relay publishes exactly once.
- Consumer idempotency: the same message twice changes state once.
- Flyway from an empty database, and from the previous release's schema (forward compatibility).
- Cross-service calls with WireMock: success, timeout, 5xx, circuit-breaker open, degraded response.
- Log redaction on the real request path (no token/password/account/base64 in captured logs).

---

## 5. Contract tests

Two directions, both in CI:

1. **Shared fixtures (no Pact broker — `Q-01`, `Q-134` closed S092):** internal cross-service payloads live under `contracts/fixtures/internal/` and are verified by both owner and caller; public compatibility uses OpenAPI diff plus golden fixtures.
2. **OpenAPI diff** on every PR: a breaking change (removed path, removed/renamed field, narrowed type, new required request field, changed status) fails unless the PR carries `breaking-api` and an ADR.

**AsyncAPI**: every event has a JSON Schema in `contracts/asyncapi/khmercraft-events.yaml`. Producer tests check the messages they published, consumer tests handle every documented example (`EventContract` in `platform-test`; `EventContractTest` + `ContractSuiteTest` verify all schemas and cross-service event literals in CI; how to add an event: `EVENT_AND_SAGA_DESIGN.md` §13). A malformed payload is retried, then dead-lettered.

**Golden fixtures**: the legacy shapes in [`../architecture/API_CONTRACT_STRATEGY.md`](../architecture/API_CONTRACT_STRATEGY.md) §5 are asserted field by field (`contracts/fixtures/{auth,catalog,store,cart,promotion,internal}/`), validated for UTF-8 JSON syntax in `scripts/ci/verify-contracts.sh`, and checked in `ContractSuiteTest` plus each service's `*ResponseContractIT`.

---

## 6. Async, saga and chaos tests

| Test | Asserts |
|---|---|
| Outbox relay | kill mid-batch → restart → no duplicates, no gaps |
| Saga happy path | placed → reserved → intent → settled → cart cleared |
| Saga compensation | reservation failure releases prior lines; persist failure releases; payment failure keeps `PENDING` |
| Reservation leak | a reserve without a persisted order is repaired by the recovery job |
| Payment settlement | duplicate webhook storm settles once; `PENDING` never cancels |
| Chaos | stopping `payment-service` / `catalog-service` opens the breaker and fails fast with `503`, no partial state |
| Replay | a day of events rebuilt into a fresh read model matches the live one |
| DLQ | a poison message lands in `dlq.<queue>` with its reason and is replayable |

Slow and inherently flaky: run nightly and on any change to saga, consumer or routing code — not on every push.

---

## 7. Acceptance-test catalog

The authoritative list is spec §22.2. Every id must be green by the phase that owns it; the phase file states which ids are in scope and the completion report lists them.

| Group | IDs | Owning phase |
|---|---|---|
| Auth | AUTH-1…AUTH-12 | P1 |
| Catalog | CAT-1…CAT-10 | P2 |
| Store | STORE-1…STORE-16 | P3 (1–4), P7 (5–16) |
| Cart | CART-1…CART-8 | P4 |
| Orders | ORD-1…ORD-14 | P5 |
| Payments | PAY-1…PAY-10 | P6 |
| Reviews | REV-1…REV-8 | P8 |
| Payouts | PAYOUT-1…PAYOUT-12 | P9 |
| Promotions | PROMO-1…PROMO-11 | P10 |
| POS | POS-1…POS-12 | P11 |
| Support / notifications / analytics / admin | SUPPORT-1…4, NOTIF-1…4, ANA-1…6, ADMIN-1…7 | P12 |
| Security | SEC-1…SEC-4 | enforced from P1, re-run at every gate |

IDs are stable identifiers, not file names. A test class may hold several ids; the mapping is recorded in [`../agent/TRACEABILITY.md`](../agent/TRACEABILITY.md).

---

## 8. Security, performance and migration tests

**Security** (spec §12.8): authentication matrix for every endpoint × role × owner/non-owner with the exact expected status; token tests (expired, wrong `iss`/`aud`, `alg:none`, tampered, denied `jti`); injection strings through every query parameter and text field; upload matrix (oversized, wrong MIME, double extension, polyglot); rate-limit bursts; dependency and container scans (fail on high); nightly ZAP baseline.

**Performance** (spec §12.9): k6 profiles — smoke (5 VU/2 min, 0% errors), load (200 VU/15 min, p95 < 400 ms reads, < 800 ms checkout, < 1% errors), stress (ramp to 1000 VU, no cascading failure, predictable breaker behaviour, recovery < 2 min). Seed ≥ 50k products and 500k orders. **Response size is a first-class assertion**: a 24-item product page above 250 KB fails.

**Migration** (spec §12.10): row counts and money checksums (zero tolerance for money-bearing collections); sampled field comparison (1,000 records per collection after normalisation); ETL idempotency (second run changes nothing); shadow-read diff with an allowlist for benign ordering differences; rollback rehearsal (restore snapshot, replay outbox, compare).

---

## 9. Test data

- Builders/factories in `platform-test` produce valid aggregates with sensible defaults.
- Golden datasets are versioned in `contracts/fixtures` and loaded by Flyway in the test profile.
- Seed data for manual/e2e work follows spec §22.3 (seed accounts, two stores, six products, platform settings).
- Never share a database between parallel test classes; use a schema per class or transactional rollback where safe.
- **No production data in tests.** Any extracted sample is anonymised (hashed emails, dropped phones/addresses).

---

## 10. What a test must never do

| Anti-pattern | Why it fails | Use instead |
|---|---|---|
| `Thread.sleep` | flaky, slows CI | Awaitility, bounded polling, virtual clock |
| H2 instead of Postgres | hides partial indexes, JSONB, `ON CONFLICT` | Testcontainers |
| Test-order dependence | intermittent red builds | independent fixtures, no shared mutable state |
| Asserting on log text | brittle | assert on `code`/response, or capture MDC explicitly |
| Mocking the database in an integration test | proves nothing | real Postgres |
| Disabling a flaky test | hides a regression | fix, quarantine with a `BUGS.md` id and an expiry date |
| Testing generated code | noise | exclude from coverage |
| One giant end-to-end test per feature | slow, uninformative | unit + slice + one journey |

---

## 11. Per-change test obligation

Every change ships with:
1. The tests for its §22.2 ids (if it owns any).
2. One success test, one validation test, one ownership (`404`) test per endpoint.
3. One idempotency test if it mutates money or state.
4. One ArchUnit-safe structure (no rule violations introduced).
5. The redaction assertion if it touches logging.

A change without tests is not reviewable and does not enter a phase's completion report.

---

*Test strategy changes (new layer, new tool, changed threshold) require an update here, in `QUALITY_GATES.md`, and a note in the phase file.*
