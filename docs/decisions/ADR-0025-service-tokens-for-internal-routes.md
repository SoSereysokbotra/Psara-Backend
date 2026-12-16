# ADR-0025 — Internal calls carry a short-lived signed service token

> **Status:** Accepted (agent default, for the owner to confirm) · **Date:** 2026-12-16
> **Deciders:** P3 implementation (S058) · **Supersedes:** nothing · **Superseded by:** —
> **Affects:** `platform-security`, catalog-service, store-service and every later service with `/internal/**`; `SECURITY_ARCHITECTURE.md` §6

## Context

`/internal/**` requires a service identity, "mTLS or short-lived internal token" (`ENGINEERING_STANDARDS.md` §9, `SECURITY_ARCHITECTURE.md` §1). Nothing implemented either. P3 brings the first internal endpoints: store-service reads products and sales numbers from catalog-service (ISS-020), and offers two endpoints of its own.

## Options considered

| Option | Pros | Cons | Chosen? |
|---|---|---|---|
| Rely on the gateway and the network | No code | Anyone inside the network can call; the standard asks for an identity | No |
| mTLS | Strong, per-service key | Needs a certificate authority, rotation and a mesh; none exists, and v1 runs without Kubernetes | Not now |
| auth-service issues client tokens | One key per service, central control | Every internal call depends on auth-service; a token endpoint that no specification names (A-1) | No |
| Each service signs its own token with a shared secret | Small, no extra call, works in a local run | Whoever holds the secret can pose as any service | Yes |

## Decision

1. A caller sends `X-Service-Token`: an HS256 JWT with its own service name as issuer, the called service as the only audience, and a lifetime of 60 seconds. The called service accepts 30 seconds of clock difference.
2. The secret comes from `SERVICE_TOKEN_SECRET`, at least 32 bytes. A service that configures it fails at startup when it is missing or short. A service that does not configure it refuses every internal call.
3. `platform-security` decides `/internal/**` before any rule of a service, so a service cannot open the path by mistake. No service token is `401`; a user token is `403`, whatever its role.
4. User tokens stay RS256 only. The two kinds use different keys, headers and code, so neither can pass as the other.

## Consequences

- **Positive:** every later phase gets internal security without extra work.
- **Negative:** the secret is shared. If one service leaks it, replace it in all services at once; a call with an old token fails for that moment.
- **Reversibility:** easy. mTLS can be added under it, or replace the one class `ServiceTokens`.

## Compliance

`ServiceTokensTest` and `InternalRoutesIntegrationTest` in `platform-security`; `InternalCatalogIT` and `StoreResponseContractIT` check the real endpoints. The gateway answers `404` for `/internal/**` (P0-T12).

## Notes

Before production, decide again between this and mTLS (G6 security review).
