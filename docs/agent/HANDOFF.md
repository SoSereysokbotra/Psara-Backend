# HANDOFF — Psara (formerly KhmerCraft; rewritten each session, AGENTS.md §7)

> **Session:** S064 · 2026-12-17 · Agent: Claude · Branch: `main` (no phase work; the P4 details below are from S061/S062)

## 1. Phase state

- **Current phase:** P4 — Cart, `DONE`. P4-T1…T11 and the P4 exit checks are complete and published (S062).
- **Last completed work:** S064 published two owner-approved changes to `main`: the public name Psara (ADR-0027, commit `3e0f8b2`) and the decision to build a new Next.js website (ADR-0028, the S063 documents), in the commit that carries this handoff.
- **Website:** a separate project, `D:\Psara\Psara-Frontend`, with its own `AGENTS.md`. No website code exists in this repository.
- **Next exact action:** wait for the owner, either to authorize P5 or to approve the gateway changes the website needs (§4). Start neither without approval.
- G3 remains open and is joint with P5 and P6.

## 2. Verification status

- S064, before committing: `.\mvnw.cmd -B clean verify` with Java 21 on the combined working copy (rename + S063 documents) — exit 0, **BUILD SUCCESS**, 19:08; 716 reactor tests, 0 failures/errors/skips. That is P4's 715 plus one new `ShadowComparatorTest` case for `AcceptedDifference.PUBLIC_NAME`. Coverage, Checkstyle and SpotBugs passed. The rename commit's code is identical to what was built; the second commit is documents only.
- S064: `git diff --check` — exit 0, no whitespace errors.
- S064: the rename patch from `D:\psara-rename` applied cleanly on its own (`git apply --cached --check`). Every rename change was found in `main`'s working copy; the only lines unique to the rename copy were old Angular wording that S063 replaced.
- GitHub Actions CI run `49992891935` for `8c1910c` (both S064 commits) — success: build, tests, coverage and static analysis; OpenAPI and AsyncAPI validation; reference image build and scan; secret scan; whitespace. Dependency review was skipped for the push event.
- P4 (S061/S062): cart suite 34 tests green; full build 715 tests green; contract checks passed; packaged readiness `UP`; CI runs `49767505194` and `49769671987` green.

## 3. Files touched

- Commit `3e0f8b2` (ADR-0027): `docs/decisions/ADR-0027-public-name-psara.md`, `ADR-INDEX.md`, `AGENTS.md`, `README.md`, `docs/README.md`, architecture wording, `scripts/seed/dev/README.md`, OpenAPI titles (auth, catalog, store, cart) and their contract tests, store fixtures, AsyncAPI title, four Grafana dashboards, the OAuth default user name, catalog demo descriptions, the verified-store text, `AcceptedDifference.PUBLIC_NAME` with its comparator and test, and notification migration `V3__public_name_psara.sql`.
- Website commit (ADR-0028, S063 work): `docs/decisions/ADR-0028-new-nextjs-frontend.md`, `ADR-INDEX.md` (ADR-0008 superseded), `AGENTS.md` §1, spec §19.1 D8 (owner-approved), `SYSTEM_ARCHITECTURE.md`, `INFRASTRUCTURE_AND_DEPLOYMENT.md`, `API_CONTRACT_STRATEGY.md`, `USER_FLOWS.md`.
- S064 records: `HANDOFF.md`, `SESSION_LOG.md`, `PROGRESS.md`.

## 4. Open decisions

- Needed by the website: gateway routes for catalog, store and cart (ISS-019); the allowed origin for Next.js (the default is still `http://localhost:4200`); and a per-address request limit that works when Next.js loads data on the server (otherwise all visitors share one limit). Nothing has been changed.
- Emails still come from `no-reply@khmercraft.dev` until the owner has a domain for Psara (ADR-0027); then set `SMTP_FROM`.
- Q-71 default is applied: if catalog data is unknown, line prices and cart totals are null; item count remains available.
- The owner accepted the existing 15-minute revoked-token window for P4 writes (TD-014).

## 5. Known broken / partial

- Nothing is broken. G3 remains open until P5/P6.
- The AsyncAPI validator reports one informational version recommendation (no errors).

## 6. Do not touch

- `.kilo/` (untracked).
- `D:\khmer-craft-share`; read-only and do not run the legacy app.
- Applied migrations and the specification (except owner-approved amendments).
- P5 or later phases; do not start P5 without the owner's approval.
- Never stop or alter `edl-*` containers; do not open `deploy/compose/.env`.

## 7. Environment notes

- The repository moved from `D:\Java + Microservice` to `D:\Psara\Psara-Backend` (no spaces in the path any more). With the owner's approval, the `D:\psara-rename` worktree and its branch `chore/rename-to-psara` were deleted after S064; their changes are on `main` in `3e0f8b2`.
- `origin` is now `https://github.com/SoSereysokbotra/Psara-Backend.git` (GitHub renamed the repository).
- Windows; use `JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`. `mvn` is not on PATH; use `.\mvnw.cmd`.
- Docker 29.5.2 was available; the full build's Testcontainers were cleaned up by the build.
- `core.autocrlf=true`: files are stored with LF and checked out with CRLF.
- Always use `-am` for the one-service build. Do not use `-rf` after platform changes (MIS-020).
