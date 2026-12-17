# ADR-0028 — A new Next.js website replaces the Angular app

> **Status:** Accepted · **Date:** 2026-12-16
> **Deciders:** project owner · **Supersedes:** ADR-0008 (D8) · **Superseded by:** —
> **Affects:** spec §19.1 D8, `AGENTS.md`, the separate `Psara-Frontend` project

## Context

D8 said to reuse the existing Angular app. That app belongs to another person's project. The owner wants Psara to be original, so its website must not be a copy. A new website needs a framework, because reuse was the main reason for Angular.

## Options considered

| Option | Pros | Cons | Chosen? |
|---|---|---|---|
| Reuse the Angular app | Pages already exist | Not original; not the owner's work | No |
| New app in Angular | Strict structure | Harder to learn; nothing left to reuse | No |
| New app in Next.js + TypeScript + Tailwind CSS | Server-rendered product pages (search engines, shared links); large community | Every page is built from zero; needs a Node.js server | **Yes** |

## Decision

1. The Psara website is a new Next.js (App Router) application in TypeScript with Tailwind CSS, in its own project, `Psara-Frontend`, separate from this repository.
2. The website's rules live in that project: `AGENTS.md` and `FRONTEND_STANDARDS.md`. It keeps copies of `contracts/openapi/*.yaml`; the originals stay here.
3. No code, layout, text or image from the Angular app is copied or ported. Where the specification or another document describes Angular pages, it describes *which features* exist, not how Psara's pages look.
4. The website calls the gateway on `/api/v1` and uses only endpoints in `contracts/openapi/`.
5. The backend contract does not change. Legacy paths, shapes and error bodies (D3, D12, D13, A-2, A-3) stay until a separate decision removes them.
6. Website work is its own track. It is not bundled into a backend phase (P0–P13), and it starts only when the owner says so.

## Consequences

- **Positive:** an original website; better product pages for search and sharing.
- **Negative:** all pages are new work, not yet planned or estimated. Production needs a Node.js process instead of static files only. Contract copies must be refreshed in the website project when an API changes.
- **Neutral:** the legacy API paths lose their planned user, but remain in place under rule 5.
- **Reversibility:** easy now, because no website code exists; costly after pages are built.

## Compliance

Review checks rule 3. The automatic checks in the website project's `FRONTEND_STANDARDS.md` §11 are set up before the first real page.

## Notes

Changed with this ADR: spec §19.1 D8, `ADR-INDEX.md`, `AGENTS.md` §1, and the client labels in `SYSTEM_ARCHITECTURE.md`, `INFRASTRUCTURE_AND_DEPLOYMENT.md`, `USER_FLOWS.md` and `API_CONTRACT_STRATEGY.md`. The public name Psara is ADR-0027.
