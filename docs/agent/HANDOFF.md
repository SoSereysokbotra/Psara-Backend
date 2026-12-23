# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S089 · 2026-12-23 · Branch: `feat/p13-contract-suite-t7` (ready to squash-merge into `main` from `d3be946`)

## 1. Phase state

- **Current phase:** P13 (gateway), started under exception `ISS-023` at the owner's request; P5–P12 gates are still open.
- **Last completed work:**
  - P13-T1/T2/T3 external (`b56eec0`), P13-T4 (`2838e80`), P13-T5 (`991ba21`), P13-T11 (`3668ea9`), P13-T6 (`b673519` / `0e36a2c`), P13-T8 (`d3be946`, main CI green).
  - **P13-T7 (S089):** Expanded CI contract verification (`scripts/ci/verify-contracts.sh` + `.github/workflows/ci.yml`), added `contracts/fixtures/promotion/active-slides-response.json` (verified in `PromotionFlowIT`), added `ContractSuiteTest` (golden fixture validation + cross-service AsyncAPI literal completeness across all 20 modules + route-table OpenAPI check), wired `workflow_dispatch` full runs in `select-maven-projects.sh`, and recorded `Q-134` (`TODO(decision)` for unresolved `Q-01` Pact broker/pairs).
- **Next exact action:**
  1. Remaining P13 tasks (`P13-T9`, `P13-T10`, `P13-T12`, `P13-T13`, `P13-T14`, `P13-T15`) require staging infrastructure and owner scheduling.
  2. Manual M6 coverage run: run GitHub **Actions → CI → Run workflow** on `main` (`workflow_dispatch` now runs the full reactor, contracts, and reference image).
  3. Owner decisions waiting: Pact broker/pairs (`Q-01` / `Q-134`), deprecation/sunset dates (`Q-130`), seller finance route (`ISS-027`), `/api/v1` aliases on `media-service` & `payment-service` (`ISS-028`), gateway system paths (`Q-132`), and §20 table alignment (`Q-133`).

## 2. Verification status

- `./mvnw -B -pl platform/platform-test,platform-services/gateway,services/promotion-service -am clean verify -Dfailsafe.runOrder=reversealphabetical`: BUILD SUCCESS (`platform-test` 18+2, `gateway` 16+467, `promotion-service` 49+14; JaCoCo met, Checkstyle 0, SpotBugs 0).
- `./mvnw -B -ntp -pl platform/platform-test,platform-services/gateway -am test -Dtest=EventContractTest,ContractSuiteTest,GatewayRouteTableTest,LegacyUrlParityReportTest -Dsurefire.failIfNoSpecifiedTests=false`: BUILD SUCCESS (18 tests, 9.86 s).
- `bash scripts/ci/verify-contracts.sh main HEAD`: exited 0 (16 OpenAPI specs, AsyncAPI, 38 golden JSON fixtures).

## 3. Files touched

- `contracts/fixtures/promotion/active-slides-response.json` (new): array-shaped `GET /api/promotions/active` golden fixture.
- `services/promotion-service/src/test/java/dev/khmercraft/promotion/PromotionFlowIT.java`: asserts `/api/promotions/active` against `contracts/fixtures/promotion/active-slides-response.json`.
- `platform/platform-test/src/test/java/dev/khmercraft/test/contract/ContractSuiteTest.java` (new): CI unit contract checks + `TODO(decision)` for `Q-01` / `Q-134`.
- `scripts/ci/verify-contracts.sh`, `scripts/ci/select-maven-projects.sh`, `.github/workflows/ci.yml`: golden fixture checks, unit contract step in `contracts` job, `workflow_dispatch` full run.
- `docs/decisions/open-questions.md` (`Q-134`), `docs/quality/TEST_STRATEGY.md`, `docs/quality/QUALITY_GATES.md`, `docs/architecture/INFRASTRUCTURE_AND_DEPLOYMENT.md`, `docs/architecture/API_CONTRACT_STRATEGY.md`, `docs/phases/PHASE-P13.md`, `docs/agent/PROGRESS.md`, `docs/agent/SESSION_LOG.md` (S089), this file.

## 4. Open decisions (defaults applied)

- **Q-01 / Q-134 (Pact):** Undecided; no Pact broker in CI. Contract checks rely on OpenAPI diff, shared internal fixtures (`contracts/fixtures/internal/`), golden fixtures, and AsyncAPI schema/literal verification.
- **Q-127…Q-133, ISS-027, ISS-028:** Route table, body limits, retries/breakers, deprecation headers (off), aggregated docs (off), system/dev `simulate` routes (`Q-132`), §20 alignment (`Q-133`), missing seller finance (`ISS-027`), missing `/api/v1` on media/payment (`ISS-028`).

## 5. Known broken / partial

- Finance endpoint missing (`ISS-027`); `media-service` and `payment-service` lack `/api/v1` aliases (`ISS-028`); Pact verification pending `Q-01`/`Q-134`.
- Media and review services both default to port 8089.
- P13-T9, T10, T12–T15 not started; P12-T14 backfill, G5 Mailpit evidence, support ETL, Q-83, POS ETL still open.
- No open defects in `BUGS.md`.

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations, the spec, `D:\khmer-craft-share` (read-only; do not run it).
- Do not hand-edit `gateway-routes.yml` or `docs/ops/legacy-url-parity.md`; regenerate via test flags.

**Owner working rules:** push and squash-merge each finished, verified task branch to `main` without asking; do not wait for CI (watch it in the background, report only failures); never ask the owner to run `gh auth login`; report in plain, simple language.

## 7. Environment notes

- **JDK:** `/c/Program Files/Eclipse Adoptium/jdk-21.0.13.10002-hotspot`. Run `.\mvnw.cmd` (PowerShell) or `./mvnw` (Git Bash with `JAVA_HOME`).
- **Docker Desktop** must be running for Testcontainers.
- **Parity report:** rerun `PARITY_REPORT_EXPORT=true ./mvnw -B -pl platform-services/gateway test -Dtest=LegacyUrlParityReportTest` after any contract or §20 change.
- **Contracts:** `bash scripts/ci/verify-contracts.sh main HEAD` (ensure Node on PATH on Windows).
