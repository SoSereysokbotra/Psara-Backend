# HANDOFF — KhmerCraft (rewritten each session, AGENTS.md §7)

> **Session:** S062 · 2026-12-16 · Agent: Copilot · Branch: `main`

## 1. Phase state

- **Current phase:** P4 — Cart, `DONE` locally. P4-T1…T11 and the P4 exit checks are complete.
- **Last completed task:** P4-T11 — fabricated-data legacy cart import rehearsal, verified in the full cart suite.
- **Next exact action:** wait for the owner to authorize P5; do not start it.
- G3 remains open and is joint with P5 and P6.

## 2. Verification status

- `.\mvnw.cmd -pl services/cart-service -am verify` with `OPENAPI_CONTRACT_EXPORT=true` — exit 0, **BUILD SUCCESS**; 34 cart tests (8 unit/architecture + 26 integration), 0 failures/errors/skips.
- `.\mvnw.cmd clean verify` — exit 0, **BUILD SUCCESS**; 715 reactor tests, 0 failures/errors/skips, 20:36. Coverage, Checkstyle, and SpotBugs checks passed.
- `bash scripts/ci/verify-contracts.sh main HEAD` could not run directly because the Windows checkout gives WSL Bash a CRLF script (`set: pipefail\r`). Passing the CR-stripped script contents to `bash -s -- main HEAD` exited 0: cart OpenAPI lint passed; existing auth/catalog/store diffs had 0 major, minor, or patch changes. The new cart contract has no baseline on `main`.
- `bash -c 'npx --yes @asyncapi/cli@6.2.2 validate contracts/asyncapi/khmercraft-events.yaml'` — exit 0; valid, with one informational recommendation to use AsyncAPI 3.1.0.
- Packaged JAR started with `debugJavaApplication` using the existing JAR and `skipBuild=true`; `curl.exe -fsS --max-time 5 http://localhost:8086/actuator/health/readiness` returned `{"status":"UP"}`. The Java process and all containers started for this check were stopped.
- GitHub Actions CI run `49767505194` for P4 commit `1763a1a` — success; full Maven verification, contract validation, secret scan, and whitespace checks passed.
- Documentation closeout commit `8d30283` — CI run `49769671987` succeeded; whitespace and secret scans passed, and build/contract jobs were skipped for the docs-only change.
- `git diff --check` exited 0 with no whitespace errors; Git emitted only LF/CRLF normalization warnings for unchanged existing OpenAPI files.
- The first debugger attempt failed because `mvn` is not on PATH; a later attempt exposed the workspace path-space quoting issue. Both causes were worked around using the already-packaged JAR at a temporary no-space path; no source changes were needed.

## 3. Files touched

- `pom.xml`, `services/cart-service/` — Maven module, schema, API, cart logic, catalog enrichment, cache, event consumer, importer, and tests.
- `contracts/fixtures/cart/`, `contracts/openapi/cart-service.yaml`, `contracts/asyncapi/khmercraft-events.yaml` — fixtures and API/event contracts.
- `docs/phases/PHASE-P4.md`, `docs/agent/PROGRESS.md`, `HANDOFF.md`, `SESSION_LOG.md`, `ISSUES.md`, `BUGS.md`, `TECH_DEBT.md`, `TRACEABILITY.md` — phase completion, verification, blockers, and defect records.
- `docs/architecture/DATA_MODEL.md`, `EVENT_AND_SAGA_DESIGN.md`, `SECURITY_ARCHITECTURE.md`, `docs/decisions/open-questions.md` — cart data/event/security decisions and Q-71 default.

## 4. Open decisions

- Q-71 default is applied: if catalog data is unknown, line prices and cart totals are null; item count remains available.
- The owner accepted the existing 15-minute revoked-token window for P4 writes; no gateway route was approved.
- ISS-022 is closed: P4 uses fabricated-data import rehearsal; production migration/reconciliation remains P13.

## 5. Known broken / partial

- Nothing is broken in the verified P4 scope. G3 remains open until P5/P6.
- The AsyncAPI validator reports one informational version recommendation (no errors).
- `.kilo/` is untracked and was not modified.

## 6. Do not touch

- `.kilo/`.
- `D:\khmer-craft-share`; read-only and do not run the legacy app.
- Applied migrations and the specification.
- P5 or later phases.
- Do not start P5 without the owner's approval.
- Never stop or alter `edl-*` containers; do not open `deploy/compose/.env`.

## 7. Environment notes

- Windows; use `JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`.
- Java 21 is available and the focused Maven build passed.
- Docker was available for verification. The five Compose dependencies and three disposable smoke-test containers were stopped afterwards; the packaged Java process is stopped.
- Always use `-am` for the one-service build. Do not use `-rf` after platform changes (MIS-020).
