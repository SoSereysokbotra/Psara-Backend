# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S088 · 2026-12-23 · Branch: `feat/p13-legacy-url-parity-t8` (ready to squash-merge into `main` from `0e36a2c`)

## 1. Phase state

- **Current phase:** P13 (gateway), started under exception `ISS-023` at the owner's request; the P12 gate (and P5–P11 gates) are still open.
- **Last completed work:**
  - P13-T1/T2/T3 external (`b56eec0`), P13-T4 (`2838e80`), P13-T5 (`991ba21`), P13-T11 (`3668ea9`), P13-T6 (`b673519` / `0e36a2c`), main CI green.
  - **P13-T8 (S088):** Generated `docs/ops/legacy-url-parity.md` and `LegacyUrlParityReportTest` comparing all 164 Express routes in `D:\khmer-craft-share` and 199 §20.1–§20.16 targets against all 372 operations across the 16 `contracts/openapi/*.yaml` files. Logged `ISS-028`, `Q-132`, `Q-133`.
- **Next exact action:**
  1. **P13-T7:** Contract suite in CI (`PHASE-P13.md` §2.2, §5; `scripts/ci/verify-contracts.sh`). Inspect what already runs (OpenAPI lint/diff + AsyncAPI validate) vs what is missing (golden response fixtures + internal fixtures + Pact/Q-01 handling), add the CI checks that run without staging, and log `TODO(decision)` / `open-questions.md` for unresolved Pact pairs (`Q-01`).
  2. T9, T10, T12 and T14 need staging and the owner.
  3. Owner decisions waiting: deprecation/sunset dates (`Q-130`), seller finance route (`ISS-027`), `/api/v1` aliases on `media-service` & `payment-service` (`ISS-028`), gateway system paths (`Q-132`), and §20 table alignment (`Q-133`).

## 2. Verification status

- `./mvnw -B -pl platform-services/gateway clean verify -Dfailsafe.runOrder=reversealphabetical`: BUILD SUCCESS, 16 unit + 467 IT, JaCoCo coverage met, Checkstyle 0 violations, SpotBugs 0 bugs.
- `bash scripts/ci/verify-contracts.sh main HEAD`: exited 0.
- Full reactor not run locally (gateway-only + docs/contracts verification run; CI runs reactor on `main`).

## 3. Files touched

- `docs/ops/legacy-url-parity.md` (new): Full legacy URL & spec §20 parity report (164 legacy Express, 199 §20 union, 372 OpenAPI ops).
- `platform-services/gateway/src/test/java/dev/khmercraft/gateway/config/LegacyUrlParityReportTest.java` (new): Generates (`PARITY_REPORT_EXPORT=true`) and verifies `docs/ops/legacy-url-parity.md` and cross-checks `D:\khmer-craft-share\apps\api\src\` when present locally.
- `docs/agent/ISSUES.md` (`ISS-028`), `docs/decisions/open-questions.md` (`Q-132`, `Q-133`), `docs/phases/PHASE-P13.md`, `docs/agent/PROGRESS.md`, `docs/agent/SESSION_LOG.md` (S088), this file.

## 4. Open decisions (defaults applied)

- **Q-127…Q-131:** Route table exact-path matching, body limits (6 MB / 25 MB), GET/HEAD retries & breakers, deprecation headers (off), aggregated docs from committed contracts (off).
- **ISS-027:** `GET /api/sellers/my-stores/{storeId}/finance` has no service, stays on legacy.
- **ISS-028:** `media-service` (4 paths) and `payment-service` (11 paths / 12 ops) have no `/api/v1` aliases yet.
- **Q-132:** Legacy `/`, `/health`, `/ready`, `/api-docs`, `/api-docs.json` and dev-only `simulate` routes omitted from OpenAPI; Actuator & `Q-131` docs replace health/docs, `/` falls through to legacy.
- **Q-133:** Four P6/P7 endpoints in OpenAPI without §20 table rows stay in OpenAPI for P13-T15 reconciliation.

## 5. Known broken / partial

- Finance endpoint missing (`ISS-027`); `media-service` and `payment-service` lack `/api/v1` aliases (`ISS-028`).
- Media and review services both default to port 8089.
- P13-T7, T9, T10, T12–T15 not started; P12-T14 backfill, G5 Mailpit evidence, support ETL, Q-83, POS ETL still open.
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
