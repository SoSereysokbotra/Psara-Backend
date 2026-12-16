# ADR-0024 — P2 closes on demo data; the production-data run moves to the cutover

> **Status:** Accepted · **Date:** 2026-12-16
> **Deciders:** User (project owner) · **Supersedes:** nothing · **Superseded by:** —
> **Affects:** `docs/phases/PHASE-P2.md` §6, `docs/phases/PHASE-P13.md` §6, `docs/roadmap/ROADMAP.md` §6, ISS-018

## Context

The P2 exit gate asks for a comparison of the new catalog with the legacy one, with fewer than 0.1% mismatches. In S056 the real legacy application ran locally with its own demo data plus eight awkward products: 154 of 154 products were migrated with equal totals, and 834 reads gave 0 mismatches.

Production data was not used. None is on the development machine, and it is not known whether a live site with real sellers exists.

The gateway has no route to catalog-service (ISS-019), so no user sees migrated data yet. The risk, a real record that the demo data does not resemble, starts when such a route is turned on.

## Options considered

| Option | Pros | Cons | Chosen? |
|---|---|---|---|
| Keep P2 open until production data is supplied | Finds odd production records early | Blocks the next phases; the run must be repeated at cutover anyway, because products keep changing | No |
| Accept the demo data and drop the production run | Simple | Real products could be rejected or differ at cutover with no warning | No |
| Accept the demo data and move the production run to the cutover | The project continues; the risk stays guarded | An odd record is found later | Yes |

## Decision

1. P2 closes on the S056 evidence.
2. Before catalog-service receives traffic in an environment with real users or migrated data, the migration and the shadow comparison run on that data and pass, following `docs/ops/catalog-migration.md`.
3. G6 cannot be met while that run is open. If no production data exists at the cutover, the owner confirms that in writing and the run is not needed.
4. G2 is not changed: it still needs P3 and the media part of P7.

## Consequences

- **Positive:** P3 can start.
- **Negative:** problems that only real records have are found later. The job rejects and lists such records, and does not skip them silently.
- **Reversibility:** full. Run the two jobs as soon as production data is available.

## Compliance

The box is in `PHASE-P13.md` §6. Both jobs exit with an error when they do not pass.

## Notes

Decided by the owner on 2026-12-16 ("Just use made-up data", S056).
