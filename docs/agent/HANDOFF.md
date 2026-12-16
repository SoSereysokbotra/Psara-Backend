# HANDOFF — KhmerCraft (rewritten each session, AGENTS.md §7)

> **Session:** S057 · 2026-12-16 · Agent: Copilot · Branch: `main`

## 1. Phase state

- **Current phase:** none in progress. P2 is `DONE` (2026-12-16, ADR-0024); P3, store read path, is `READY` but not started.
- **Last completed task:** published P2 to `main` and verified GitHub Actions run 49709861044 green on `d3768e2`.
- **Next exact action:** settle ISS-015 and ISS-020 with the owner before claiming P3; do not start P3 until explicitly authorized.
- G2 is NOT MET: it also needs P3 and the media part of P7.

## 2. Verification status

- S056 local `./mvnw clean verify` -> BUILD SUCCESS, 585 tests, 0 failures/errors/skips, 19:17 min; catalog-service 128. This preceded the final bean removal; the contract tests were rerun after it.
- LF Linux/JDK 21 container `./mvnw verify` -> Maven exit 0; 585 tests, 0 failures/errors/skips across 99 reports. The outer output wrapper exited 1 and did not capture the BUILD line.
- Gitleaks: no leaks. `bash scripts/ci/verify-contracts.sh 9bf3752 4e2aaadc982dc2fdf8c02ee71721282e0dc33119`: auth-service 0 major changes (132 minor, 2 patch); OpenAPI and AsyncAPI valid.
- GitHub Actions run 49709861044 on `d3768e2605b16b987da853439c1c90fb0e6bd8c5`: success; full Maven reactor, secret scan, contracts, image scan, and whitespace check passed.
- Migration on the legacy demo data: 154 of 154 products, nine of nine totals equal, 0 changes on the second run.
- Shadow comparison: 834 reads, 0 mismatches; fails as it should after a one-cent change.
- Production data remains untested by design; ADR-0024 moves that check to the cutover.

## 3. Files touched

- `docs/agent/PROGRESS.md` — recorded P2 verification, publication, and unchanged G2 status.
- `docs/agent/HANDOFF.md` — recorded the completed publication and P3 hold conditions.
- `docs/agent/SESSION_LOG.md` — appended the S057 publication record.
- `docs/phases/PHASE-P2.md` — recorded the final verification and green CI result.

## 4. Open decisions

- ISS-015 and ISS-020: two gaps in the P3 plan, to settle before it starts.
- ISS-019: route the catalog through the gateway now, behind a switch, or in P13.
- Q-62 response shapes, Q-63 who may list drafts, Q-64 computed ids (P3 must use the same calculation), Q-65 Khmer names in filters. Defaults are applied.
- ISS-021: two P1 message texts differ from the legacy API.

## 5. Known broken / partial

- Nothing known is broken.
- `CatalogShadowHarness` and `ShadowCorpus` have no automated test (TD-015).
- The review consumer is off until P8 publishes its event.
- The gateway has no catalog route (ISS-019).

## 6. Do not touch

- `.kilo/`: untracked, not part of this work; leave untouched.
- `D:\khmer-craft-share`: read only. Copy it before running anything.
- Applied migrations and the specification.
- P3 implementation: ISS-015 and ISS-020 must be settled, and the owner must explicitly authorize starting P3.
- Further commits or pushes to `main` require owner authorization.

## 7. Environment notes

- JDK: Temurin 21 at `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`; set `JAVA_HOME`, the default Java is older.
- Docker Desktop must run. The project's own compose stack is stopped.
- The legacy API needs a MongoDB and listens on 3001. No long-running service was started during S057, and no unrelated containers were stopped.
- Build one service with `-am`; without it Maven uses an outdated platform jar and the contract test fails.
- Contract export: see `API_CONTRACT_STRATEGY.md` §6, with `services/catalog-service` as the module.
- `deploy/compose/.env` holds local secrets. Do not print it, and do not run a plain recursive `grep` over `deploy/`.
