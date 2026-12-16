# HANDOFF — KhmerCraft (rewritten each session, AGENTS.md §7)

> **Session:** S058 · 2026-12-16 · Agent: Claude Code · Branch: `main`

## 1. Phase state

- **Current phase:** none in progress. P3 is `DONE` (2026-12-16) and on `main` as `cb7bff6`; P4, cart, is `READY` but not started.
- **Last completed task:** P3-T17 and the P3 exit gate.
- **Next exact action:** start P4 when the owner says so: claim it in `PROGRESS.md`, then read `PHASE-P4.md`.
- G2 is NOT MET: it also needs the media part of P7.

## 2. Verification status

- 681 tests, 0 failures/errors/skips, in two runs on the same code: `./mvnw clean verify -fae` passed 13 of 14 modules; in store-service the test database did not start in time on a busy machine, and `./mvnw clean verify -pl services/store-service -am` then passed, coverage check included. store-service 71, catalog-service 118. CI then passed the full build in one run on Linux: run 49737469936 on `cb7bff6`.
- Store migration on the legacy demo data: 25 of 25 documents, 24 of 24 totals equal, 0 changes on the second run.
- Comparison with the legacy application: 96 reads, 0 mismatches; fails as it should when two values are changed.
- Contracts: auth-service and catalog-service 0 changes; store-service and AsyncAPI valid. Gitleaks on the change: no leaks. `git diff --check`: clean.
- The Linux container build before the push did not finish: Docker was overloaded by another project and restarted. The owner asked to merge without waiting; CI did that check afterwards.
- **Not run:** any production data.

## 3. Files touched

- `services/store-service/`: the new service, and its entry in the root `pom.xml`.
- `services/catalog-service/`: two internal endpoints; imports of the moved classes.
- `platform/platform-common/`: five classes from catalog-service, `LegacyMedia`, error code `COLLECTION_NOT_FOUND`.
- `platform/platform-security/`: `ServiceTokens`, `ServiceTokenAutoConfiguration`, and the rule for `/internal/**`.
- `platform/platform-test/`: a service-token secret for tests.
- `contracts/`: store-service OpenAPI, fixtures `store/` and `internal/`, `store.created.v1`.
- `docs/`: see the completion report in `PHASE-P3.md` §9.

## 4. Open decisions

- TD-014 / Q-50: the owner views of store-service accept a signed-out or suspended user's token for up to 15 minutes. Decide before a gateway route leads there.
- ISS-019: route catalog and store through the gateway now, behind a switch, or in P13.
- ADR-0025: signed service tokens for internal calls; confirm, or choose mTLS before production.
- Q-66 second store of one person, Q-67 two schema differences, Q-68 suspended sellers in the directory, Q-69 drafts in collections, Q-70 unknown store. Defaults are applied.
- Still open from P2: Q-62, Q-63, Q-65, ISS-021.

## 5. Known broken / partial

- Nothing known is broken.
- The two comparison jobs have no automated test (TD-015).
- Opening hours have a table but no endpoint (TD-016).
- The gateway has no route to catalog-service or store-service (ISS-019).

## 6. Do not touch

- `.kilo/`: untracked, not part of this work; leave untouched.
- `D:\khmer-craft-share`: read only. Copy it before running anything.
- Applied migrations and the specification.
- Commits, merges and pushes need the owner's approval.

## 7. Environment notes

- JDK: Temurin 21 at `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`; set `JAVA_HOME`, the default Java is older.
- Docker Desktop must run. Containers named `edl-*` belong to another project of the owner.
- catalog-service and store-service need `SERVICE_TOKEN_SECRET` (at least 32 bytes, the same value in both). store-service listens on 8085.
- Build one service with `-am`, and do not use `-rf` after a platform change; otherwise Maven uses an outdated platform jar (MIS-020).
- Contract export: `API_CONTRACT_STRATEGY.md` §6; run `scripts/ci/verify-contracts.sh` right after it.
- `deploy/compose/.env` holds local secrets. Do not print it, and do not run a plain recursive `grep` over `deploy/`.
- No service or container of S058 is still running.
