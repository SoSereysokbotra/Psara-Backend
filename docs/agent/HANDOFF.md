# HANDOFF — KhmerCraft (rewritten each session, AGENTS.md §7)

> **Session:** S056 · 2026-12-16 · Agent: Claude Code · Branch: `feat/p2-catalog-read-path-t1` (nothing committed)

## 1. Phase state

- **Current phase:** none in progress. P2 is `DONE` (2026-12-16, ADR-0024); P3, store read path, is `READY`.
- **Last completed task:** P2 closed on the comparison with the legacy application and its demo data.
- **Next exact action:** commit the P2 work when the owner asks, run the Linux build and the secret scan of MIS-015, push, and check CI. Then settle ISS-015 and ISS-020 and claim P3, starting with P3-T1.
- G2 is NOT MET: it also needs P3 and the media part of P7.

## 2. Verification status

- Baseline before this session's edits: `./mvnw -pl services/catalog-service -am verify` -> BUILD SUCCESS, 215 tests, 34 in catalog-service.
- Final: `./mvnw clean verify` -> BUILD SUCCESS, 585 tests, 0 failures/errors/skips, 19:17 min (S056, local); catalog-service 128.
- Migration on the legacy demo data: 154 of 154 products, nine of nine totals equal, 0 changes on the second run.
- Shadow comparison: 834 reads, 0 mismatches; fails as it should after a one-cent change.
- Contracts: `redocly lint` valid for both services, `asyncapi validate` valid.
- After that build one bean was removed from `PlatformOpenApiAutoConfiguration` (MIS-019). The contract tests pass, and the contract diff against `main` has 0 major changes. The full build has not been repeated since.
- Not run: CI, the Linux build that MIS-015 asks for before a push, production data.

## 3. Files touched

- `services/catalog-service/` — reworked: API shapes, validation, category tree, image endpoint, security, review consumer, seed, migration, shadow comparison, `V3__media_urls_and_read_indexes.sql`, tests. `V2` is unchanged.
- `platform/platform-security/` — `ErrorResponseDocumentation` and `PlatformOpenApiAutoConfiguration`: typed errors in every exported contract (TD-012); springdoc as an optional dependency.
- `contracts/openapi/catalog-service.yaml`, `contracts/openapi/auth-service.yaml` — exported again. `contracts/asyncapi/khmercraft-events.yaml` — `review.aggregate.updated.v1`. `contracts/fixtures/catalog/` — golden responses.
- `docs/` — phase files P2 and P3, registers, architecture documents, open questions, new runbook.
- From S053 to S055, still uncommitted: `pom.xml` (module), `ErrorCode` and `ErrorEnvelopeTest` (two codes).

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

- `.kilo/`: untracked, not part of this work.
- `D:\khmer-craft-share`: read only. Copy it before running anything.
- Applied migrations and the specification.
- `main` and the remote: no commit, push or merge without the owner's explicit request.

## 7. Environment notes

- JDK: Temurin 21 at `C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot`; set `JAVA_HOME`, the default Java is older.
- Docker Desktop must run. The project's own compose stack is stopped.
- The legacy API needs a MongoDB and listens on 3001. The containers and processes of this session were removed.
- Build one service with `-am`; without it Maven uses an outdated platform jar and the contract test fails.
- Contract export: see `API_CONTRACT_STRATEGY.md` §6, with `services/catalog-service` as the module.
- `deploy/compose/.env` holds local secrets. Do not print it, and do not run a plain recursive `grep` over `deploy/`.
