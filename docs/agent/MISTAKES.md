# Agent Mistakes and Prevention Rules

> **Status:** LIVE · **Owner:** current agent · **Rule:** every agent error — yours or a predecessor's — is recorded with the rule that prevents it recurring. The point is not blame; it is that the next agent does not repeat it.

---

## 1. Entry format

| Field | Meaning |
|---|---|
| **ID** | `MIS-nnn` |
| **Class** | `SCOPE`, `CLAIM`, `BOUNDARY`, `MONEY`, `SECURITY`, `PROCESS`, `DOCUMENTATION`, `TEST` |
| **Mistake** | what actually happened, factually |
| **Prevention rule** | the concrete check, now written into the process |
| **Enforced by** | the document or test that carries the rule |

A mistake whose prevention rule is only "be careful" is not recorded — it will recur.

---

## 2. Register

| ID | Class | Mistake | Prevention rule | Enforced by |
|---|---|---|---|---|
| MIS-001 | DOCUMENTATION | `SESSION_LOG` S000 reported that `ISSUES.md`, `BUGS.md`, `MISTAKES.md`, `TECH_DEBT.md`, `LESSONS_LEARNED.md`, `TRACEABILITY.md` and `docs/ops/*` were "seeded", but none of the files were written. Every downstream document linked to them. | **Never report a file as written until it exists.** Before ending a session, run the link check (`EXECUTION_RULES.md` §3.9) and list the files touched with paths. A register entry that cites a path is a claim about the filesystem. | `EXECUTION_RULES.md` §3, `QUALITY_GATES.md` §4.9 |
| MIS-002 | CLAIM | A completion report claimed work that the verification command could not have covered. | The completion report quotes the **exact command and its real output**. If it was not run, the line says "not run". | `AGENTS.md` §9, `DEFINITION_OF_DONE.md` §8 |
| MIS-003 | SCOPE | Implementing "obvious" adjacent work (a helper endpoint, an extra field) because it seemed needed. | Only §20 endpoints and §19 rules exist. Anything else is a Q-entry and a `TODO(decision)`. | `AGENTS.md` A-1, A-23 |
| MIS-004 | BOUNDARY | A consumer or `admin-service` writing another service's table "just for this one case". | A service is the only writer of its schema. Use the owning service's internal API or emit a further event. | `ENGINEERING_STANDARDS.md` AR-1, AR-7 |
| MIS-005 | MONEY | Rounding at the wrong boundary, or accumulating in `double`. | One `BigDecimal` path per calculation, `HALF_UP` at the BR-01 boundaries, a boundary test per money rule. | `ENGINEERING_STANDARDS.md` §1.2, §3.1 |
| MIS-006 | SECURITY | Returning `403` for another tenant's resource, which discloses existence. | Ownership failure is `404`; role failure is `403`. A test per endpoint. | `AGENTS.md` A-7, `SECURITY_ARCHITECTURE.md` §3 |
| MIS-007 | TEST | Weakening an assertion or disabling a test to make a gate pass. | Fix the cause; if the test is wrong, fix it and say why; if it must wait, quarantine with a `BUGS.md` id and expiry. | `EXECUTION_RULES.md` §4, §9 |
| MIS-008 | PROCESS | Skipping the baseline run at session start, then blaming a later change for a pre-existing red build. | Run the phase verification command **before** the first edit and record it. | `EXECUTION_RULES.md` §3 step 4 |
| MIS-009 | TEST | Initial `MoneyTest` arithmetic expectations did not first round each operand at construction, and the immutable-list assertion expected the wrong exception type. | Derive money assertions by rounding each input to two decimals with HALF_UP before arithmetic; assert the documented immutability exception (`UnsupportedOperationException`) from `List.copyOf`. | `MoneyTest`, `PageResponseTest`, BR-01 |
| MIS-010 | TEST | Initial renderer tests passed generic Jackson `valueToTree()` calls directly into overloaded AssertJ assertions, and used `containsEntry` on a wildcard map; both forms failed compilation. | Assign serialized trees to `JsonNode` before comparison and assert wildcard-map values with `get(key)` rather than key/value generic matchers. | `ErrorEnvelopeTest`, `PlatformExceptionHandlerTest` |
| MIS-011 | PROCESS | An unquoted Maven `-D` argument containing a dot in a property name was tokenized by PowerShell as separate lifecycle arguments. | Quote every Maven `-Dname=value` token when invoking `mvnw.cmd` from PowerShell. | Windows command examples in `SESSION_LOG.md` S006 |
| MIS-013 | PROCESS | Treated a scaffolded observability stack as verified because its config parsed and its rules loaded, without checking that traces and metrics actually arrived. Two runtime defects (no OTLP listener, no Prometheus registry) sat behind green unit tests. | Before claiming a gate item, exercise the real path (scrape the endpoint, query the trace by id) and record the response, not the config. | `PHASE-P0.md` §6 G0 evidence; S024 |
| MIS-012 | TEST | A shared integration-test app pulled in platform security auto-configuration without the required JWT settings, so its context failed before the test ran. | The shared test base must set valid test issuer/audience/JWKS properties and provide a test decoder using the platform's normal claim validators. | `TestJwtConfiguration`, `AbstractIntegrationTestIT` |
| MIS-014 | PROCESS | Announced a passing build from a background task's exit code 0, but the command ended in `echo`, which always succeeds; the log said `BUILD FAILURE` (BUG-016). | Judge a build by Maven's own exit code or the `BUILD` line plus test counts, never by the status of a wrapping command. | S048 log: `MAVEN_EXIT` is recorded in the build log |
| MIS-015 | TEST | Merged to `main` on the strength of Windows builds only; the first Linux run failed on a timing-dependent test (BUG-020). | Before a push to `main`, run `./mvnw verify` on an LF export of the commit in a Linux container, and scan it with gitleaks. A test on time must make the clock move, not rely on two readings being equal. | CI on `main` |
| MIS-016 | DOCUMENTATION | Added a duplicate `khmercraft.catalog` YAML key instead of merging new catalog settings into the existing block. | Before adding configuration, inspect the complete parent path and validate the application context or YAML parser before continuing. | Catalog integration contexts and `application.yml` review |
| MIS-017 | PROCESS | Three sessions recorded the legacy application as unavailable and reported P2 at 90% on tools that had never met real data. The repository was in a sibling folder, and the port check used 3000 instead of 3001. | Before recording a source as missing, search the neighbouring folders of the workspace for the collection and route names the spec gives, not only for settings inside the workspace. A migration or comparison tool counts as incomplete until it has run on a real source. | Location and port in `docs/ops/catalog-migration.md` §2 and `HANDOFF.md` §7 |
| MIS-018 | SECURITY | A text search over `deploy/` printed a local development database password from the ignored `.env` file into the session output. | Search with a tool that respects `.gitignore` (`git grep`, ripgrep), never with a plain recursive `grep` over `deploy/`. | `deploy/compose/.env` is ignored by Git, so both tools skip it |
| MIS-019 | CONTRACT | Recorded the auth-service contract change as additive after running only the lint. The CI diff would have failed with nine major changes, because request fields had become `required`. | After exporting a contract, run `scripts/ci/verify-contracts.sh`, which does both the lint and the diff that CI does. *(Repeated in S058: the store contract was exported and the script not run; it found 6 errors, the sign-in of the owner endpoints was not documented. Run the script in the same step as the export. Repeated in S076: the share contract was exported without the script, and main CI found 4 `security-defined` errors; public operations need `@SecurityRequirements` so the export writes `security: []`.)* | `scripts/ci/verify-contracts.sh <base> <head>`, CI job `contracts` |
| MIS-020 | PROCESS | Resumed a failed full build with `-rf :platform-test`. Maven then took the skipped platform modules from the local repository, where they were outdated, and reported a wrong contract failure in auth-service. | After a change in a platform module, restart the full build, or build the module with `-am`. Use `-rf` only when no skipped module has changed. | S058; same cause as the `-am` note in `HANDOFF.md` §7 *(Repeated in S078: after adding classes to platform-common and platform-security, auth-service's ITs were run with `-pl services/auth-service` only; the stale installed jars lacked the classes and every admin status change answered 500. Fixed by installing the platform modules.)* |
| MIS-021 | TEST | New integration tests asserted exact counts over tables other test classes of the same module also fill, and cleaned only after themselves. They passed locally because Windows runs classes alphabetically and the new class came first; Linux CI ran another class first and main went red (ISS-026). | A test that asserts a count over a shared table cleans that table before it runs (or asserts against a count read from the table). Before merging new ITs into a module, run the module once with `-Dfailsafe.runOrder=reversealphabetical`. That run also found an older case: `AdminCatalogIT` counted every visible category. | S078 |

---

## 3. Recurrence check

At every phase gate, scan this table. If an entry applies to the phase just closed, the process — not the agent — failed, and the enforcement column must be strengthened in the same change.

---

*A project without a mistake log has either perfect agents or an incomplete log. Neither is likely.*
