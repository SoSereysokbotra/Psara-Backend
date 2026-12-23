# Token Bridge Removal Plan (P13-T13)

> **Status:** Written plan (S092). **Do not execute until legacy traffic is zero for 14 consecutive days.**
> **References:** `SECURITY_ARCHITECTURE.md` §13 (`P1-T18`), `ADR-0023`, `TD-013`, `TD-014`, `docs/phases/PHASE-P13.md` (`P13-T13`), `docs/ops/decommission-runbook.md`

---

## 1. What the token bridge is today

During the strangler-fig migration (`P1-T18`), `auth-service` issues RS256 access tokens (`iss`, `aud`, `sub`, `role`, `ver`, `jti`, `exp`, `iat`) and publishes its public keys at `GET /.well-known/jwks.json`.

Two migration bridges still exist while legacy traffic is possible:

1. **Legacy JWKS consumer contract (`SECURITY_ARCHITECTURE.md` §13):** the legacy Express app fetches `/.well-known/jwks.json` to validate RS256 access tokens issued by `auth-service` (with RS256 pinning, `kid` lookup, and `iss`/`aud`/`exp`/`sub`/`role`/`ver` checks).
2. **Gateway fallback for `/.well-known/jwks.json`:** `GatewayRouteTableTest` keeps `/.well-known/jwks.json` in `KEPT_ON_LEGACY` so legacy-origin JWKS routing stays untouched until `auth-service` is permanently the sole issuer behind the gateway.

Note: as documented in `P1-T18` and `TD-014`, the bridge verifies signature and claims only — it does **not** perform live `ver` / Redis `jti` denylist checks on legacy or non-auth services.

---

## 2. Entry criteria (hard gate)

Do **not** begin removal until every condition holds:

- [ ] Legacy traffic in gateway access logs and metrics is **0 requests/day for 14 consecutive days**.
- [ ] `GATEWAY_AUTH_ROUTE_ENABLED=true` and all other service route switches are `true` in production.
- [ ] No active external client or partner relies on legacy-signed HS256/RS256 tokens.
- [ ] `decommission-runbook.md` Steps 1–4 are complete (legacy frozen, final delta synced, Mongo archive restored & verified, keys rotated).
- [ ] `TD-014` (revocation/denylist propagation outside `auth-service`) is either implemented or formally accepted by the owner for the remaining post-bridge topology.

---

## 3. Removal steps

1. **Cut over `/.well-known/jwks.json` on the gateway:**
   - Remove `/.well-known/jwks.json` from `KEPT_ON_LEGACY` in `platform-services/gateway/src/test/java/dev/khmercraft/gateway/config/GatewayRouteTableTest.java`.
   - Regenerate `platform-services/gateway/src/main/resources/gateway-routes.yml` (`GATEWAY_ROUTES_EXPORT=true`) so `auth-service` serves `GET /.well-known/jwks.json` unconditionally when `GATEWAY_AUTH_ROUTE_ENABLED=true` (and confirm no legacy fallback remains).
   - Verify with `GatewayRouteTableTest` and `RouteMapIT` that `/.well-known/jwks.json` routes to `auth-service` and returns valid RS256 JWKS JSON (`use: sig`).
2. **Retire legacy token verification / bridge code:**
   - In the retired legacy app (read-only reference `D:\khmer-craft-share`), no edits are needed if the deployment itself is shut down. Mark the legacy JWKS verifier notes in `SECURITY_ARCHITECTURE.md` §13 as **retired** with the retirement date.
   - Remove any legacy HS256/shared-secret compatibility env vars or config keys from staging/production deployment manifests and secret managers (keep only `auth-service`'s RS256 keypair config).
   - Review `platform-services/gateway` for any leftover optional pre-check or legacy auth fallback flags and remove them only if unused by Spring Boot services.
3. **Rotate RS256 signing key (if not already done in `decommission-runbook.md` Step 4):**
   - Publish new `kid`, wait > max access-token TTL (15 min) + clock skew (2 min), then drop the previous `kid`.
4. **Update tests and contracts:**
   - Keep `JwksIT` in `auth-service` (asserts `GET /.well-known/jwks.json` shape and RS256 key metadata).
   - Keep or update `TokenBridgeIT` to confirm `PlatformJwtDecoders.fromJwkSetUri` still validates `auth-service` tokens cleanly (document it as internal JWKS verification rather than legacy-bridge compatibility).
   - Re-run `./mvnw -B -pl platform-services/gateway,services/auth-service clean verify -Dfailsafe.runOrder=reversealphabetical` and `bash scripts/ci/verify-contracts.sh main HEAD`.

---

## 4. Verification after removal

- `GET /.well-known/jwks.json` through the gateway returns `200 OK` from `auth-service` with the active `kid`, `kty: RSA`, `alg: RS256`, `use: sig`.
- Fresh login (`POST /api/v1/auth/login`) returns RS256 tokens accepted by every downstream service (`catalog`, `store`, `cart`, `order`, `payment`, `payout`, `pos`, `review`, `promotion`, `support`, `notification`, `analytics`, `admin`, `media`).
- Tampered token, unknown `kid`, and expired token are all rejected with `401`.
- Logged-out token (`jti` denylisted) and password-changed token (`ver` bumped) are rejected by `auth-service` (`401 TOKEN_STALE` / `401`).
- Zero errors or `404`/`502` responses for `/.well-known/jwks.json` in gateway metrics over 24 h.

---

## 5. Rollback

If an unexpected consumer still fails token validation immediately after removing the bridge:

1. **Before legacy shutdown:** restore the previous `kid` in `auth-service`'s JWKS response and re-enable `/.well-known/jwks.json` fallback to `LEGACY_ORIGIN` only if the legacy app actually needs to serve it.
2. **After legacy shutdown:** roll back only the gateway route/config change while keeping `auth-service` as the sole token issuer; reissue affected sessions by bumping `token_version` or forcing re-login if a secret mismatch occurred.

Never re-introduce a static shared HS256 secret or disable RS256 algorithm pinning (`SEC-1`) as a rollback step.
