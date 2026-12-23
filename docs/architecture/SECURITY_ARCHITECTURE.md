# Security Architecture

> **Status:** ACTIVE · **Owner:** Security + Architecture · **Last reviewed:** P0 planning
> **Source:** spec §8, §12.8, §19.3, §19.7 · Normative on conflict: spec §19–§23
> **Audience:** every agent, mandatory for auth / payment / payout / admin / upload work

---

## 1. Trust boundaries

```text
[ Internet ] ── TLS ──► Edge (WAF, TLS, static)
                           │  untrusted input stops being trusted here
                           ▼
                     api-gateway        ← the only public surface; rate limits; JWT verification
                           │  trusted headers injected AFTER verification
                           ▼
                 ┌─────────┴──────────┐
                 │  service mesh      │  services re-validate tokens (defence in depth)
                 │  /internal/** only │  service identity required (mTLS or signed token)
                 └─────────┬──────────┘
                           ▼
                     PostgreSQL (schema-per-service, role-per-schema, least privilege)
```

| Boundary | Rule |
|---|---|
| Browser → gateway | everything untrusted: headers, cookies, body, query, filename, `Idempotency-Key` |
| Gateway → service | only gateway-injected `X-User-*` headers are trusted, and only from the gateway network |
| Service → service | `/internal/**` requires service identity: the header `X-Service-Token`, a 60-second signed token for one called service (ADR-0025). No service token is `401`, a user token `403`. Never reachable from the internet (`404` at the edge). A route that starts a session also checks *which* service called: auth's `POST /internal/users/{id}/seller-onboarding` answers only store-service and is `404` to every other caller (BUG-043, Q-126) |
| Service → database | dedicated role per service; no cross-schema grants; no superuser at runtime |
| Service → provider | outbound TLS with timeouts; credentials from the secret manager only |

---

## 2. Token design (D4)

| Token | Format | Lifetime | Storage | Invalidation |
|---|---|---|---|---|
| Access | JWT **RS256**, claims `sub, role, ver, iss, aud, iat, exp, jti` | 15 min | httpOnly cookie `khmercraft_access` + `Bearer` accepted + body `token`/`accessToken` for legacy clients | `ver` mismatch (`token_version`), expiry, `jti` denylist on logout |
| Refresh | opaque, 48 random bytes base64url | 7 days | httpOnly cookie `khmercraft_refresh`; **SHA-256 hash** in `refresh_tokens` | rotation, logout, reuse detection, suspension |
| Password reset | opaque | 30 min | hash in `password_reset_tokens` | single use |
| Email verification | 6-digit code | 10 min, 5 attempts | hash in `email_verification_codes` | use or re-issue |

**Verification rules (non-negotiable)**

- Algorithm pinned to RS256 — `alg: none` and algorithm confusion are rejected.
- `iss`, `aud`, `exp`, `sub`, `role`, `ver` all validated; a failure is `401`.
- `token_version` mismatch returns `401 TOKEN_STALE` on the next request (AUTH-9).
- Refresh reuse (a token whose hash is already revoked/rotated) revokes **the entire family** (AUTH-8).
- Logout revokes the presented refresh token family and denylists the access `jti` until expiry. Denylist contract (P1-T7): Redis key `khmercraft:auth:denylist:jti:<jti>`, value `1`, TTL = the token's remaining lifetime; only the id is stored, never the token. Any verifier that enforces the denylist reads this key. If Redis is unavailable at logout, the refresh family is still revoked and logout succeeds; the access token then lives at most its 15-minute TTL (Q-43).
- Spring Security is stateless; there is no server session.

**Cookie attributes:** `HttpOnly`, `Path=/`, `SameSite=Lax` (dev) / `Strict` (prod), `Secure` in production. Cookie names are part of the contract and never change (C-2, spec §7.2).

**CSRF:** because state-changing requests are cookie-authenticated, `SameSite` plus an origin check (own origin or CORS allowlist) are enforced; if cross-site clients are ever required, enable the double-submit token (`XSRF-TOKEN` → `X-XSRF-TOKEN`). Never "disable CSRF" as an undocumented default.

---

## 3. Authorisation: two layers, always

1. **Route layer** — `@PreAuthorize("hasRole('SELLER')")` etc. Blocks the wrong role with `403`.
2. **Resource layer** — the application service proves the caller owns the resource; a mismatch is `404` (A-7).

| Capability | Guest | Buyer | Seller | Admin |
|---|---|---|---|---|
| Browse catalog, stores, categories, search | ✅ | ✅ | ✅ | ✅ |
| Register / login / refresh / logout | ✅ | ✅ | ✅ | ✅ |
| Own profile, addresses, wishlist, password | — | ✅ | ✅ | ✅ |
| Cart, checkout, own orders, reviews | — | ✅ | ✅ | ✅ |
| Apply to become a seller | — | ✅ | ✅ | ✅ |
| Own store, products, categories, collections, warehouses | — | — | ✅ | ✅ |
| Own store orders, customers, analytics, payouts, POS | — | — | ✅ | ✅ |
| Admin surfaces (users, sellers, products, orders, payouts, settings, reports) | — | — | — | ✅ |

**Ownership checkpoints** (each returns `404`, each has a test):
`store_id ∈ caller's stores` for seller routes; `order.buyer_id = caller` for buyer order reads; `order.items contain seller_user_id = caller` for seller order reads; `review.store_id` for reply/flag; `payout.store_id` for payout detail; `pos.register.store_id` for POS; `support_case.store_id`/`buyer_user_id` for cases; `address.user_id`, `wishlist.user_id`.

Admins bypass ownership **only** where §20 says so, and every bypass writes an audit row.

---

## 4. Credentials and account protection

- **Hashing:** BCrypt cost 12 (Argon2id permitted with rehash-on-login; legacy BCrypt hashes migrate verbatim — never a forced reset).
- **Policy:** 8–72 chars, lower + upper + digit, common-password rejection, reject reuse of the last 3 hashes. Implemented in P1-T9 (`PasswordReusePolicy`): change-password rejects the current password and the 3 previous ones (`password_history`, Q-47); reset records the outgoing hash but does not enforce the rule. Common-password rejection is not yet implemented (no list is specified).
- **Enumeration resistance:** constant-time verification for unknown emails; `forgot-password` and `resend-code` always return success; `expectedRole` mismatch is reported as `401 INVALID_CREDENTIALS`, never as a role disclosure (AUTH-6).
- **Lockout:** 5 consecutive failures → 15 minutes (`423 ACCOUNT_LOCKED`), counters in the database so they survive restarts.
- **Suspension:** sets status, bumps `token_version`, revokes all refresh tokens, publishes `user.suspended.v1`; the next request from the user fails immediately (ADMIN-1).
- **Password change/reset:** bump `token_version`, revoke other sessions, keep the current session alive where the flow allows. Change-password (P1-T9) revokes every refresh token and issues the caller a fresh session through the cookies (body stays `{message}`, Q-48); it also checks the caller's `ver` against `token_version` itself (`401 TOKEN_STALE`, AUTH-9) until T11 makes that check platform-wide.
- **Reset tokens (P1-T8):** 48 random bytes base64url, stored as SHA-256 hex only, 30 minutes (`RESET_TOKEN_EXPIRES_IN_MINUTES`), single use under a row lock. A successful reset spends every other outstanding reset token of the user, revokes **all** refresh tokens across families, bumps `token_version` and starts no session (re-login). The raw token travels only inside the `email.requested.v1` payload (outbox → notification) and is never logged or returned — the legacy dev-only `resetToken` echo is not reproduced (Q-45).
- **Forgot-password timing (AUTH-11):** both the known-email path (two inserts) and the unknown-email path are padded to a 250 ms floor after the transaction commits, so response time does not reveal whether an account exists. The body and status are identical (`200 {message}`, Q-44).

---

## 5. Rate limiting (Redis-backed, shared across replicas)

| Group | Limit | Key |
|---|---|---|
| Global API | 300 / 15 min | IP |
| Login | 5 / 15 min | IP + email |
| Registration | 10 / hour | IP |
| Password reset / resend code | 5 / 15 min | IP + email |
| Payment checkout | 10 / hour | user id |
| Search | 60 / min | IP |
| Webhook | provider-defined | IP + signature |

`429` with `Retry-After` and `code: RATE_LIMITED`. If Redis is unavailable, degrade to a **conservative** per-instance limit — never to unlimited (fail closed on security).

**Implementation (P1-T16, S065 SSR forwarding).** The gateway owns the shared global limit; auth-service enforces the credential groups above as defense in depth. Each request atomically increments a Redis fixed window (`INCR` + `PEXPIRE` in one Lua script) under `khmercraft:auth:rate:<group>:<client-ip>|<sha256-16(email)>` — only a truncated hash of the normalised email is stored. Login is 5 / 15 min per IP + email, registration 10 / hour per IP, password reset/resend 5 / 15 min per IP + email (`reset-password` carries only a token, so it is keyed by IP alone). The client IP is the first `X-Forwarded-For` entry with the socket peer as fallback. The gateway sets that header itself and drops a caller-supplied one (BUG-017, `ClientAddressIT`); a forged header can only weaken the caller's own per-service budget. For Next.js SSR traffic (`GATEWAY_SSR_FORWARDING_ENABLED=true`, off by default), `ClientAddressResolver` accepts `X-Psara-Client-IP` (literal IPv4/IPv6 only) **only** when the TCP peer is in `SSR_TRUSTED_IPS` and `X-Psara-Proxy-Secret` matches `SSR_PROXY_SECRET` in constant time; missing config fails startup (A-17), and `ClientAddressHeadersFilter` strips both SSR headers before proxying (`CorsAndSsrProxyIT`, `SsrProxyPropertiesTest`). The BR-51 lockout wins over the login budget: an already locked account answers `423 ACCOUNT_LOCKED` while the budget still stops further guessing once the lock expires. On a Redis outage the limiter logs a warning and uses a finite per-instance window with the same limits. Details and the open interpretations are Q-57; proven by `RateLimitIT` and `RateLimiterTest`.

---

## 6. Payment security (ABA PayWay / KHQR)

Merchant is **KHQR-only**: a purchase returns a QR payload, never a redirect flow (spec §19.7).

| Control | Rule |
|---|---|
| Signature | `hash = Base64(HMAC-SHA512(field values in fixed order, API_KEY))`; field order is part of the protocol and is asserted by a known-vector test |
| Amount integrity | amount is taken from the **order in the database**, never from the client |
| `tran_id` | unique per attempt, ≤ 20 chars; unique index in the database |
| Webhook | excluded from JWT auth, but verified (`X-PayWay-HMAC-SHA512` over the body values in the alphabetical order of their keys, Q-136, and always `check-transaction-2`), idempotent, answers `200` even when the lookup fails; only a wrong signature is `400` (PAY-5) |
| Settlement | only from `check-transaction-2`'s `payment_status_code`; a `PENDING` lookup never cancels an order |
| Replay | duplicate callbacks cause no second settle and no second event |
| Logging | never log merchant credentials, full request signatures, raw card data or the API key |
| Refunds | validated against paid-minus-refunded; separate record; provider reference stored |
| Reconciliation | daily settlement diff against the provider statement; a non-zero diff pages finance |

Dev-only endpoints (`/simulate`) must be **absent** (404) outside the dev profile (PAY-12, POS-12).

---

## 7. Webhook and callback surface

| Endpoint | Auth | Controls |
|---|---|---|
| `POST /api/payments/aba-payway/callback` | none (public) | signature/verification, IP allowlist where available, idempotency, always `200`, never leaks whether a `tran_id` exists |
| `POST /api/sellers/my-stores/{id}/pos/khqr/check/{tranId}` | seller owner | store scoping, rate limited |
| OAuth callbacks | none | signed, expiring `state` with a safe `returnUrl` (must start with `/` and not `//`) |

A public callback that returns `4xx` causes provider retries and duplicate investigation; it must always answer `200` and log the anomaly.

---

## 8. Secrets and configuration

- Nothing sensitive in Git, images, YAML defaults or logs. Sources: environment variables injected from the secret manager (Vault / cloud KMS).
- Required-at-boot: JWT signing key/keystore, `PAYWAY_API_KEY`, `PAYWAY_MERCHANT_ID`, SMTP credentials, DB credentials, OAuth secrets, `SERVICE_TOKEN_SECRET` (at least 32 bytes, the same value in every service that makes or takes internal calls). Missing security-critical config **fails startup** (A-17).
- Rotation: JWT keys 90 days, DB credentials 90 days, gateway/provider keys 30 days, with an overlap window so no request fails mid-rotation.
- Bank account details and payout proofs are encrypted at rest (KMS-managed key) and masked in responses (`•••• 1234`) except in the owner's full view.
- Per-environment separation: a dev key can never validate a production token (`iss`/`aud` differ per environment).

---

## 9. Input, output and file safety

- Bean Validation on every DTO per §19.5; unknown-field rejection where the legacy schema was strict (mass-assignment control).
- Server-derived fields rejected, not merely ignored: `role`, `sellerId`, `sellerUserId`, `verifiedPurchase`, `totalAmount`, `subtotal`, `deliveryFee`, plan price, status.
- All queries parameterised (`@Query`, `Specification`); search input is escaped so it is never a regex or SQL pattern (SEC-1, CAT-4).
- Output encoding is the view's job; the API never returns rendered HTML except the noindex share pages, which escape all interpolated values.
- Uploads: MIME allowlist (JPEG/PNG/WebP; PDF for payout proof), 5 MB cap, dimension limits, SVG rejected, EXIF stripped, filename never used as a path, checksum stored, virus-scan hook reserved.
- Security headers at the edge: HSTS, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, CSP, `Referrer-Policy: no-referrer` (share pages), no server banner.

---

## 10. Audit and privacy

**Audited actions** (one `admin_audit_log` row, written in the same transaction as the change): user suspend/reactivate, seller approve/reject/suspend, product unpublish/archive, payout create/mark-paid/cancel, settings change (commission, hold days, schedule), promotion slide review, dispute resolution, refund approval.

Each row records actor (id + email), action, entity type/id, before/after JSON, reason, IP, user agent, timestamp.

As built (P12-T13, Q-124): the owning service appends `admin.action.performed.v1` to its outbox in the change's own transaction, and admin-service stores it once per event id; the actor's email comes from auth-service, the IP is the gateway's `X-Forwarded-For` client address (forwarded by admin-service when it delegates). Built for user suspend/reactivate, seller application review, product status and unpublish, every payout and promotion admin action, and settings (payout settings, plan prices); dispute resolution and refund approval have no admin route yet. The audit log has no read route (§20.13 names none).

**Never exposed or logged:** `password_hash`, `token_version` internals, `failed_login_attempts`, `locked_until`, refresh/reset token values, card data, full account numbers, raw provider signatures, base64 media, full email bodies.

**Redaction** is enforced at the log encoder, not by convention: keys matching `password|token|authorization|cookie|card|account_number|secret`, plus any value longer than 4 KB. Database errors are cleaned at the source: `platform-observability` sets the PostgreSQL driver's `logServerErrorDetail=false` by default, so a constraint violation names the constraint but not the row values (BUG-009). Set `spring.datasource.hikari.data-source-properties.logServerErrorDetail=true` for local debugging only.

**Retention:** refresh tokens 30 days after expiry, email logs 90 days, audit logs 1 year, analytics PII minimised (no phone in aggregates).

---

## 11. Threat model (summary)

| Threat | Control | Verified by |
|---|---|---|
| Credential stuffing | IP+email rate limit, lockout, constant-time compare | SEC-2, AUTH-4 |
| Session hijack via XSS | httpOnly cookies, CSP, no tokens in localStorage | config test |
| Token forgery / `alg:none` | pinned RS256, full claim validation | token tests |
| Tenant data probing (IDOR) | ownership checks → `404`, consistent across services | SEC-4 + per-endpoint tests |
| Privilege escalation via request body | server-derived role/sellerId; strict schemas | STORE-5, REV-6 |
| Stock manipulation / oversell | conditional update + check constraint | ORD-4 |
| Payment replay / double settle | unique `tran_id`, settle only from provider, idempotency | PAY-4, PAY-5 |
| Webhook spoofing | signature/verification, IP allowlist, amount from DB | PAY-5 |
| Double payout | ledger uniqueness + partial unique index | PAYOUT-8 |
| Malicious upload | MIME/size/dimension validation, EXIF strip, no SVG | upload tests |
| Injection | parameterised queries, escaped search, no dynamic SQL | SEC-1 |
| PII leakage in logs | encoder redaction, review checklist | log assertions in tests |
| Supplier compromise | pinned image digests, SBOM, Trivy scan, signed images | CI gate |

---

## 12. Security acceptance checklist (gate)

- [ ] JWT algorithm pinned; `iss`/`aud`/`exp`/`ver` validated; `TOKEN_STALE` on version mismatch.
- [ ] Refresh rotation with reuse detection revokes the family (AUTH-7/8).
- [ ] Suspension and password change invalidate access tokens immediately (AUTH-9, ADMIN-1).
- [ ] Lockout and Redis rate limits verified under burst (AUTH-4, SEC-2).
- [ ] Reset tokens single-use and expiring (AUTH-11); verification codes hashed, 10 min, 5 attempts, single-use, refused for a suspended account (AUTH-10, BUG-010/011).
- [ ] Cross-tenant access returns `404` on every service (SEC-4).
- [ ] Admin routes protected by role and method security (ADMIN-6).
- [ ] Webhook verified and idempotent; always `200` (PAY-3/4/5).
- [ ] No secrets, tokens, hashes, base64 or full account numbers in logs or responses.
- [ ] CORS allowlist and cookie flags correct per environment.
- [ ] `/internal/**` rejected at the gateway; `/simulate` absent outside dev.
- [ ] Dependency and container scans clean of high severity; ZAP baseline passes.
- [ ] Audit rows written for every admin mutation (ADMIN-7).

A phase touching auth, payment, payout or admin cannot exit until every applicable box is ticked and the evidence is recorded in the phase file.

---

## 13. Platform implementation (`platform-security`, P0-T5)

How §2 and §3 are realised for servlet services. Interpretations are marked with their open question.

| Concern | Implementation |
|---|---|
| Configuration | `khmercraft.security.jwt.issuer`, `.audience`, `.jwk-set-uri`, all **required**, with no code defaults (A-17, Q-30). Startup fails if any is missing or blank. `spring.security.oauth2.resourceserver.*` is ignored. |
| Verification | `PlatformJwtDecoders`: Nimbus decoder pinned to **RS256** (rejects `alg: none`, HS256 confusion and other RSA variants). Then `exp`/`nbf` with 60 s skew, exact `iss`, `aud` contains the audience, `sub` a UUID, `role` a non-blank string, `ver` a non-negative integer. JWKS fetch has 2 s connect / 3 s read timeouts. |
| Token sources | `Authorization: Bearer` first, then the `khmercraft_access` cookie (Q-29). |
| HTTP layer | Stateless, no session, no form/basic login. **Permissive:** every route is reachable anonymously, and an unverifiable token leaves the request anonymous instead of failing it (Q-27). |
| Service route rules (P1-T11) | A service may declare **one** `ServiceHttpSecurity` bean: its `authorize(...)` supplies the route rules (ending in `anyRequest()`) and `headers(...)` adds response headers to the platform chain. Two such beans fail startup; none keeps `anyRequest().permitAll()`. The filter stays permissive either way, so a rule that needs a caller answers through the same `401`/`403` writers. auth-service uses it for spec §8.2: public auth routes on `/auth`, `/api/auth`, `/api/v1/auth`, JWKS and actuator health/info/prometheus permitted; `/api/admin/**` and `/api/v1/admin/**` need `ADMIN`; everything else `authenticated()`; CSP `default-src 'self'`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer` (Q-51). No CORS in the service: the gateway owns it. |
| Route layer (§3.1) | `@RequireRole("SELLER", …)` on a method or type (method overrides type); `@PreAuthorize` also enabled. Anonymous → `401`, wrong role → `403`. |
| Resource layer (§3.2) | `OwnershipGuard.requireOwner(ownerId, caller, <404 code>, <not-found message>)`; refuses non-404 codes. |
| Caller | `CurrentUser(id, role, tokenVersion)` as a controller parameter (anonymous → `401`) or `CurrentUsers.current()`. |
| Errors | `401 INVALID_CREDENTIALS` + `WWW-Authenticate: Bearer`, `403 FORBIDDEN` (Q-28), both through the ADR-0019 dual envelope. |
| CSRF | Synchronizer token disabled by design; cookie-authenticated mutations require an `Origin` or `Referer` at the gateway that is either the gateway's own origin or on the `CORS_ALLOWED_ORIGINS` allowlist (BUG-012), with SameSite cookie settings as defense in depth. A request that names neither answers `403`. Covered by `GatewayRouteIT`. The check runs when either session cookie is present (BUG-015). |
| Live token status (P1-T10) | Optional `AccessTokenStatusCheck` beans run after signature/claims verification. `STALE` → request continues anonymously and a route that needs a caller answers `401 TOKEN_STALE` (request attribute read by `SecurityErrorResponseWriter`); `REVOKED` → treated like an unverifiable token (`401 INVALID_CREDENTIALS` where a caller is required). Public routes never fail because of a stale or revoked cookie (Q-27, Q-49). auth-service supplies `AuthAccessTokenStatusCheck`: denylisted `jti` → `REVOKED`; account gone or `ver` ≠ `users.token_version` → `STALE` (BR-53, AUTH-9). |
| JWKS (P1-T10) | auth-service publishes `GET /.well-known/jwks.json` (public key only, `use: sig`, `alg: RS256`, `Cache-Control: public, max-age=300`) and verifies its own tokens in-process with the same key through `PlatformJwtDecoders.fromPublicKey`. Other services point `khmercraft.security.jwt.jwk-set-uri` at it. |
| API docs exposure (P1-T20) | `/v3/api-docs` and Swagger UI are non-production only (spec §20.14) and **off by default** (`API_DOCS_ENABLED`, `SWAGGER_UI_ENABLED`). `/v3/api-docs/**` stays on the §8.2 permit list and answers `404` while off; `SecurityChainIT` pins the default. The gateway's aggregated copy (P13-T6) is off by default too (`GATEWAY_API_DOCS_ENABLED`, Q-131), and the gateway never routes a service's own docs. |
| Token bridge (P1-T18) | A consumer outside auth-service (the legacy stack, the gateway, another service) validates an access token with **no shared secret and no auth-service database access**: fetch `GET /.well-known/jwks.json` (public RS256 key + `kid`, `Cache-Control: public, max-age=300`, never any private parameter), pin `RS256`, select the key by `kid`, and validate `iss`/`aud`/`exp`/`nbf` (60 s skew), `sub` (UUID), `role` and `ver` — exactly `PlatformJwtDecoders.fromJwkSetUri` (2 s connect / 3 s read timeouts). Proven by `TokenBridgeIT`: a token minted by a real login verifies through a decoder built only from the published JWKS document over HTTP, and a foreign key under the same `kid`, an unknown `kid`, and a tampered payload are all rejected. The legacy Express code is not in this repository, so this proof is at the independent-verifier contract level; it does not execute legacy code. The bridge proves signature + claims acceptance only — it is **not** live `ver`/denylist enforcement outside auth-service, which stays open as Q-50 (decide by G1; the 15-minute TTL bounds exposure). One key is active today; overlap publishing for rotation is future work — on an unknown `kid`, refetch honouring the cache. The gateway's reactive pre-check mirrors these validations but is disabled by default (`GATEWAY_JWT_PRECHECK_ENABLED=false`) and is **not** proven by `TokenBridgeIT`. |
| Not yet (P1–P4) | `ver` and denylist enforcement **outside auth-service**: other services cannot read `users.token_version` (A-5), so they need a shared source. The owner accepted the at-most-15-minute access-token window for P1 and confirmed it also applies to P4 cart writes (Q-50, TD-014). No gateway route was approved. Repay the debt before cart writes are routed to production. The P0 optional pre-check is RS256-pinned and tolerant: invalid tokens remain anonymous while legacy is upstream. (The consumer-side bridge contract itself is documented + tested, P1-T18.) |

**Rule for service web advice:** a service's `@RestControllerAdvice` must not catch `AccessDeniedException` or `AuthenticationException` (for example via a catch-all `Exception` handler). If it does, `401`/`403` become `500`. Let them propagate to the security filter chain.

---

*Threat-model updates and any new security control require an ADR. Suspected vulnerabilities are logged in [`../agent/ISSUES.md`](../agent/ISSUES.md) with severity and are fixed before the phase gate.*
