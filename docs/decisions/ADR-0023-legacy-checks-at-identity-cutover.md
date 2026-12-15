# ADR-0023 — The legacy checks of G1 move to the identity cutover

> **Status:** Accepted · **Date:** 2026-12-15
> **Deciders:** User (project owner) · **Supersedes:** nothing · **Superseded by:** —
> **Affects:** `docs/phases/PHASE-P1.md` §6, `docs/phases/PHASE-P13.md` §6, `docs/quality/QUALITY_GATES.md` §5, `docs/roadmap/ROADMAP.md` §6, TD-013

## Context

G1 contains three checks that need the legacy application or its data:

1. the legacy application accepts a token minted by auth-service;
2. a scripted login replay succeeds for 100% of migrated users (anonymised hashes);
3. login p95 is not worse than the legacy baseline.

Neither the legacy application nor its user data is in this repository, so the checks cannot run here. All P1 tasks are done, and the parts that do not need the legacy application are proven: an independent verifier accepts a real token using only the published JWKS (`TokenBridgeIT`), and login latency was measured (p95 366 ms on a developer laptop, S048).

The gateway sends no traffic to auth-service unless `GATEWAY_AUTH_ROUTE_ENABLED` is on, and it is off by default. The risk these checks guard against, existing users losing access, therefore starts when that switch is turned on and not when P1 closes.

## Options considered

| Option | Pros | Cons | Chosen? |
|---|---|---|---|
| Keep the checks in G1 | Follows the original plan | P1 stays open, and P2 blocked, until the legacy application is supplied | No |
| Drop the checks | Simple | Existing users could be locked out at cutover with no warning | No |
| Move them to the moment the switch is turned on | P2 can start; the risk stays guarded | A defect in the bridge or the user migration is found later | Yes |

## Decision

1. G1 closes without the three checks.
2. They become a precondition for setting `GATEWAY_AUTH_ROUTE_ENABLED=true` in any environment that has real users or migrated data. All three must pass first, with the evidence pasted into the phase file current at that time.
3. G6 cannot be met while any of them is open.
4. `GATEWAY_AUTH_ROUTE_ENABLED` stays off by default until then.

## Consequences

- **Positive:** P2 is not blocked by an application this repository does not have.
- **Negative:** a token-bridge or user-migration problem is found later, when it costs more to fix. The user migration itself has no task yet; it must be planned before the checks can run.
- **Neutral:** the G2 shadow comparison also needs the legacy application; this ADR does not change G2.
- **Reversibility:** full. Run the checks as soon as the legacy application is available.

## Compliance

The three boxes are in `PHASE-P13.md` §6. TD-013 tracks them. `AuthRouteDisabledIT` fails if the route becomes active by default.

## Notes

Approved by the owner on 2026-12-15 ("yes to all", S051).
