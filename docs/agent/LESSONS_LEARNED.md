# Lessons Learned

> **Status:** LIVE · **Owner:** current agent · **Rule:** durable knowledge, indexed by **symptom**, so an agent who hits the same wall finds the answer without re-deriving it. This is not a diary; entries must change what the next agent does.

---

## 1. How to search this file

Entries are titled by the symptom you would type into a search engine, not by the topic. If you fixed something and the fix took more than ten minutes to find, add an entry.

---

## 2. Lessons

### LL-001 — "The build fails before I changed anything"
Run the phase verification command as your **first** action and record the result. A red baseline is your first task, not your excuse. Log who introduced it in `ISSUES.md`.
*Evidence:* `EXECUTION_RULES.md` §3 step 4 exists because skipping the baseline is the most common cause of an agent debugging a fire it did not start.

### LL-002 — "A document I was told to read does not exist"
The project set is large and heavily cross-linked; a file can be referenced by six documents and still not be written. Before citing a path, confirm it exists. If it is missing, create it with an honest status rather than silently skipping the reading step, and log the gap in `ISSUES.md`.
*Evidence:* eight registers were referenced but absent until the documentation audit (MIS-001).

### LL-003 — "The spec contradicts itself on a count"
`ADMIN-1…8` in §22.1 versus `ADMIN-1…7` in §22.2; `PROMO-1…8` versus `PROMO-1…11`. Precedence (AGENTS.md §2) is: the numbered BR and the test catalog win over prose summaries. Record the conflict as a Q-entry rather than choosing silently.
*Evidence:* Q-23, Q-24.

### LL-004 — "Two services both seem to need to write the same row"
That is the boundary telling you the operation is a saga step, not a transaction. Pick a single writer, then choose an event (asynchronous, preferred) or an idempotent internal call with compensation (synchronous, only when a user is waiting). Never both.
*Evidence:* seller registration (Q-26) — auth owns the user, store owns the store.

### LL-005 — "The stock went negative" / "the order was paid twice"
Application-level read-then-write is the cause, every time. The fix is one conditional `UPDATE … WHERE stock >= :qty` and a partial unique index for the money guard; the database is the last line of defence, not the developer's care.
*Evidence:* `ENGINEERING_STANDARDS.md` §6, `DATA_MODEL.md` §5.

### LL-006 — "The client broke after a harmless field change"
The Angular client reads legacy shapes literally — `image: null` with `hasImage: true`, `token` **and** `accessToken`, `total/page/limit/totalPages`. A "cleanup" here is a breaking change. Assert against golden fixtures.
*Evidence:* `API_CONTRACT_STRATEGY.md` §5.

### LL-007 — "The event was published but the row rolled back" (or the reverse)
Publishing to the broker inside the business transaction cannot be atomic with the commit. The outbox row is written in the same transaction; the relay publishes after commit. This is the only correct shape.
*Evidence:* `EVENT_AND_SAGA_DESIGN.md` §3.

### LL-008 — "H2 passed, Postgres failed"
Partial indexes, `JSONB`, `ON CONFLICT` and `NUMERIC` behave differently in H2. Persistence tests use Testcontainers Postgres; H2 is banned by a build/review rule.
*Evidence:* `ENGINEERING_STANDARDS.md` §3.1, `TEST_STRATEGY.md` §10.

### LL-009 — "Tests pass alone, fail in the suite"
Shared mutable database state or execution-order dependence. One schema per test class or transactional rollback; no shared fixtures across classes.
*Evidence:* `TEST_STRATEGY.md` §9.

### LL-010 — "The gateway routed the request to the wrong service"
`/api/sellers/**` splits across store, order, review, pos, promotion, support, payout, analytics and notification. Longest-prefix matching plus explicit sub-path rewrites, each covered by a route contract test. The same applies to `/api/products/{id}/reviews`, which belongs to review-service, not catalog.
*Evidence:* `API_CONTRACT_STRATEGY.md` §4.

### LL-011 — "A 403 leaked that the record exists"
`403` means "authenticated, wrong role". Another tenant's resource is `404`, always, on every service — including addresses, wishlist, reviews, payouts, POS and support cases.
*Evidence:* `AGENTS.md` A-7, `SECURITY_ARCHITECTURE.md` §3.

### LL-012 — "The product page is still 3 MB"
Base64 survived. No response may contain base64; media is a URL or a media id, and a size assertion in the contract test guards it.
*Evidence:* `AGENTS.md` A-15, gate G2.

### LL-013 — "The money arithmetic test is off by a cent"
If `Money` rounds on construction, derive the expected arithmetic step from each already-rounded operand, then round the result again. For immutable JDK collection copies, assert `UnsupportedOperationException` on mutation.
*Evidence:* P0-T3 `MoneyTest` / `PageResponseTest`; see `MISTAKES.md` MIS-009.

### LL-014 — "AssertJ says the Jackson tree assertion is ambiguous"
Assign `ObjectMapper.valueToTree()` to a `JsonNode` variable before asserting equality; for wildcard maps, assert `map.get(key)` instead of a typed `containsEntry`.
*Evidence:* P0-T4 `ErrorEnvelopeTest` / `PlatformExceptionHandlerTest`; see `MISTAKES.md` MIS-010.

### LL-015 — "Maven says a dotted PowerShell property is an unknown lifecycle phase"
Quote each `-Dname=value` argument in PowerShell so the shell passes it to Maven as one argument.
*Evidence:* P0-T4 focused test invocation; see `MISTAKES.md` MIS-011.

### LL-016 — "The shared integration-test application fails before the HTTP server starts"
When platform security is on the test classpath, give the test context valid JWT issuer/audience/JWKS settings and override only the key source with the generated test key; keep the production RS256 and claim validators.
*Evidence:* P0-T8 `TestJwtConfiguration` / `AbstractIntegrationTestIT`; see `MISTAKES.md` MIS-012.

### LL-017 — "The observability stack is up but nothing is collected"
An observability profile can be healthy while traces and metrics are silently dropped: Tempo needs an explicit OTLP `endpoint`, and Prometheus scraping needs `micrometer-registry-prometheus` on the classpath. Verify by querying a real trace id and scraping `/actuator/prometheus`, not by reading config.
*Evidence:* P0 G0 drill; see `BUGS.md` BUG-004/BUG-005 and `MISTAKES.md` MIS-013.

### LL-018 — "The OpenAPI drift test is green but the contract says 200 for a 201"
A drift test compares the exported file with the document it was generated from, so it catches stale exports, never wrong ones. springdoc reports `200` for any handler returning `ResponseEntity`, whatever status the code sets. Declare non-200 successes with `@ApiResponse(..., useReturnTypeSchema = true)` and pin them against the spec in a separate test before committing an export.
*Evidence:* P1-T20 — nine auth handlers exported `200` instead of `201`/`204`/`302`; now pinned by `OpenApiContractIT.successStatusesFollowTheSpec`.

### LL-019 — "The comparison tool says everything matches"
A comparison that silently skips what it does not understand reports success for the wrong reason. Give every accepted difference a name, a reason and a counter, treat anything else as a mismatch, and prove the tool can fail: change one value by a cent and expect a red run.
*Evidence:* P2-T14, S056. The first version accepted a row without a `slug` as "moved by a tie"; `ShadowComparatorTest` caught it.

### LL-020 — "The job is tested, but it does not start"
A test that calls a one-off job inside a running test application does not prove that the job starts. Start it once in the test exactly as an operator does, with its own profile and without a web server, and run the packaged file once before calling it done.
*Evidence:* P3-T2, S058. `LegacyStoreMigrationIT` was green, while the packaged job stopped at startup because a bean existed only in web applications. `theJobStartsOnItsOwnAndWritesItsReport` covers it now.

---

## 3. Adding an entry

1. Title it with the symptom an agent would actually search for.
2. State the cause in one sentence and the rule in one sentence.
3. Cite the document or test that enforces it. If nothing enforces it, add the enforcement first.

---

*Knowledge that does not change behaviour is trivia. Every entry here should be the reason someone avoids a mistake.*
