# ADR-0026 — Five catalog classes move to `platform-common`

> **Status:** Accepted · **Date:** 2026-12-16
> **Deciders:** P3 implementation (S058) · **Supersedes:** nothing · **Superseded by:** —
> **Affects:** `platform-common`, catalog-service, store-service

## Context

store-service has to write times, prices and image addresses exactly as catalog-service does, and has to compute the same migrated ids (Q-64). These classes were in catalog-service, which belongs to a completed phase. `AGENTS.md` §11 allows a change there only with an ADR; `ENGINEERING_STANDARDS.md` §2 says shared code belongs in `platform-common`.

## Options considered

| Option | Pros | Cons | Chosen? |
|---|---|---|---|
| Copy the classes | catalog-service is untouched | Two copies of the id calculation; if they ever differ, products point at stores that do not exist | No |
| Move them | One calculation, one format | A completed phase changes | Yes |

## Decision

- `LegacyTimestamp`, `MoneyResponse`, `MediaUrl`, `LegacyIds` and `DataUriExtractor` (formerly `CatalogDataUriExtractor`) move with their tests. The behaviour is the same.
- The step "decode a photo, store the file, return its address" was inside the catalog migration and is now `LegacyMedia`, used by both migrations.
- `LegacyIds` gains two kinds, store collection and seller application. The existing numbers stay, so ids already computed do not change.
- Only code that a second service needs moves. A class with one user stays in its service.

## Consequences

- **Positive:** later migrations reuse it as it is.
- **Negative:** a change in these classes now affects every service.
- **Reversibility:** full.

## Compliance

`LegacyIdsTest` pins known values. The catalog contract, migration and shadow tests pass unchanged except for their imports.
