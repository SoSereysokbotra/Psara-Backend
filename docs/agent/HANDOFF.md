# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S097 · 2026-12-23 · Branch: `main` (`fix/p6-payway-live` merged). S096 (VM hosting) is a separate, uncommitted branch `feat/p13-vm-hosting`.

## 1. Phase state

- **Current phase:** P13 (gateway), started under exception `ISS-023` at the owner's request; P5–P12 gates are still open.
- **Last completed work:**
  - P13-T1/T2/T3 external (`b56eec0`), P13-T4 (`2838e80`), P13-T5 (`991ba21`), P13-T11 (`3668ea9`), P13-T6 (`b673519` / `0e36a2c`), P13-T8 (`d3be946`), P13-T7 (`2135f28`).
  - `ISS-027` closed (`15cd89f`, S090): `GET /api/sellers/my-stores/{storeId}/finance` (+ `/api/v1`) implemented in `payout-service`.
  - `ISS-028` closed (`170cc70`, S091): additive `/api/v1` aliases on all `media-service` (4 paths) and `payment-service` (11 paths / 12 operations). Parity report now shows `0` missing business endpoints and `0` missing `/api/v1` twins (`192` match, `390` OpenAPI ops).
  - **S092:** Closed `Q-01` / `Q-134` (keep OpenAPI diff + golden/internal fixtures + AsyncAPI checks, no Pact broker); removed Pact `TODO(decision)` markers; updated `LegacyUrlParityReportTest` prose and regenerated `docs/ops/legacy-url-parity.md`; wrote `docs/ops/decommission-runbook.md` (`P13-T12` written half) and `docs/ops/token-bridge-removal-plan.md` (`P13-T13`).
  - **S097 (P6):** PayWay adapter made to fit the real ABA sandbox, `BUG-045`…`BUG-048` fixed.
- **Next exact action:**
  0. PayWay: when ABA has renewed the sandbox merchant, set `PAYWAY_*` in `deploy/compose/.env` and run one real payment (`docs/ops/payments.md` §9); compare the first callback's signature with `Q-136`.
  1. Remaining P13 tasks (`P13-T9`, `P13-T10`, `P13-T12` staging execution, `P13-T14`, `P13-T15`) require staging infrastructure and owner scheduling.
  2. Manual M6 coverage run: run GitHub **Actions → CI → Run workflow** on `main` (`workflow_dispatch` runs full reactor, contracts, and reference image).
  3. Owner input still waiting: launch dates for `GATEWAY_DEPRECATED_AT` / `GATEWAY_SUNSET` (`Q-130`, headers stay off until supplied).

## 2. Verification status

- S097: `./mvnw -T 3 -pl services/payment-service -am clean verify` -> exit 0; payment-service 13 unit + 15 IT; Checkstyle 0, SpotBugs 0, JaCoCo met. No live payment yet: ABA answers code `21`.
- Verified in S092 on `docs/p13-cutover-docs-and-decisions`: unit contract suite (`EventContractTest`, `ContractSuiteTest`, `GatewayRouteTableTest`, `LegacyUrlParityReportTest`), Checkstyle on `platform-test` and `gateway`, `bash scripts/ci/verify-contracts.sh main HEAD`, and `git diff --check`.
- Previous S091 full module builds (`170cc70`): `media-service` 4+3, `payment-service` 6+11, `gateway` 16+486 (`RouteMapIT` 358, `LegacyDeprecationIT` 15); Checkstyle 0, SpotBugs 0, JaCoCo met.

## 3. Files touched

- `docs/decisions/open-questions.md`: marked `Q-01` and `Q-134` `ANSWERED`; updated `Q-130` note.
- `scripts/ci/verify-contracts.sh`, `platform/platform-test/src/test/java/dev/khmercraft/test/contract/ContractSuiteTest.java`: removed Pact `TODO(decision)` markers.
- `platform-services/gateway/src/test/java/dev/khmercraft/gateway/config/LegacyUrlParityReportTest.java`, `docs/ops/legacy-url-parity.md`: updated prose for closed `ISS-027` and `ISS-028` and regenerated report.
- `docs/ops/decommission-runbook.md` (new): `P13-T12` written decommission runbook.
- `docs/ops/token-bridge-removal-plan.md` (new): `P13-T13` token bridge removal plan.
- `docs/quality/TEST_STRATEGY.md`, `docs/quality/QUALITY_GATES.md`, `docs/architecture/API_CONTRACT_STRATEGY.md`, `docs/phases/PHASE-P13.md`, `docs/agent/PROGRESS.md`, `docs/agent/SESSION_LOG.md` (S092), this file.

## 4. Open decisions (defaults applied)

- **Q-130 (deprecation/sunset dates):** stays `OPEN` and off by default (`GATEWAY_DEPRECATION_ENABLED=false`) until the owner supplies real launch dates.
- **Q-127…Q-129, Q-131…Q-133:** route table, body limits, retries/breakers, aggregated docs (off), system/dev `simulate` routes (`Q-132`), §20 alignment (`Q-133`).
- **Closed:** `Q-01` / `Q-134` (no Pact broker), `ISS-027` (seller finance), `ISS-028` (`/api/v1` aliases on media/payment).

## 5. Known broken / partial

- Every service now has a distinct default port (`media-service` `8089`, `review-service` `8097`).
- Staging tasks pending: `P13-T9`, `P13-T10`, `P13-T12` rehearsal drill, `P13-T14`, `P13-T15`; plus `P12-T14` backfill, G5 Mailpit evidence, support ETL, `Q-83`, POS ETL.
- No open defects in `BUGS.md`.

## 6. Do not touch

- `.kilo/` (never `git add` it), `deploy/compose/.env`, `edl-*` containers, applied migrations, the spec, `D:\khmer-craft-share` (read-only; do not run it).
- Do not hand-edit `gateway-routes.yml` or `docs/ops/legacy-url-parity.md`; regenerate via test flags.

**Owner working rules:** push and squash-merge each finished, verified task branch to `main` without asking; do not wait for CI (watch it in the background, report only failures); never ask the owner to run `gh auth login`; report in plain, simple language.

## 7. Environment notes

- **JDK:** `/c/Program Files/Eclipse Adoptium/jdk-21.0.13.10002-hotspot`. Run `.\mvnw.cmd` (PowerShell) or `./mvnw` (Git Bash with `JAVA_HOME`).
- **Docker Desktop** must be running for Testcontainers.
- **Docker Compose full stack:** `docker compose -f deploy/compose/docker-compose.dev.yml --profile services up -d --build --wait` starts all 5 infra + 16 domain services + `api-gateway` (pass `GATEWAY_PORT=8079` if `:8080` is busy).
- **Local stack (host JVMs):** run `.\mvnw.cmd -B -DskipTests package`, then `.\scripts\dev\start-local.ps1` (gateway on `:8080` or `-GatewayPort 8079`, all 16 services `:8082`–`:8097`), `.\scripts\dev\smoke-local.ps1`, and `.\scripts\dev\stop-local.ps1`.
- **Parity report:** rerun `PARITY_REPORT_EXPORT=true ./mvnw -B -pl platform-services/gateway test -Dtest=LegacyUrlParityReportTest` after any contract or §20 change.
- **Contracts:** `bash scripts/ci/verify-contracts.sh main HEAD` (ensure Node on PATH on Windows).
