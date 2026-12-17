# ADR-0027 — The marketplace is called Psara; the code keeps `khmercraft`

> **Status:** Accepted · **Date:** 2026-12-16
> **Deciders:** User (project owner) · **Supersedes:** nothing · **Superseded by:** —
> **Affects:** everything a person reads: emails, API titles, dashboards, documents

## Context

The owner chose a new name, Psara, from the Khmer word for market. The old name is in texts that people read, and also in package names, cookie names, Redis keys, event schema names, database names and addresses, which other software depends on.

## Options considered

| Option | Pros | Cons | Chosen? |
|---|---|---|---|
| Rename everything | One name | Breaks the web client (cookie names are a fixed contract, C-2), running sessions, stored keys and every import | No |
| Rename what people read | Safe, small | Two names: one for people, one inside the code | Yes |

## Decision

1. People see **Psara**: emails, API document titles, the text on a verified store, the default name of a user without one, demo product descriptions, dashboards and the main documents.
2. These keep `khmercraft`: Java packages, Maven ids and module names, configuration keys, cookies, Redis keys, metric and file names, databases, error type addresses, and the `khmercraft.dev` and `khmercraft.com` addresses.
3. The specification, the session log and applied migrations are not edited. "KhmerCraft" there means this project.
4. The stored email templates change through a new migration, not by editing the old one.

## Consequences

- **Positive:** no client, session or stored data is affected.
- **Negative:** the legacy API still says "KhmerCraft" on verified stores. The store comparison accepts exactly that replacement and counts it (`AcceptedDifference.PUBLIC_NAME`).
- **Open:** emails still come from `no-reply@khmercraft.dev` until the owner has a domain for Psara; then set `SMTP_FROM`.
- **Reversibility:** full.

## Compliance

`EmailRequestedConsumerIT` checks the name in both emails, and `ShadowComparatorTest` checks that no other text difference is accepted.
