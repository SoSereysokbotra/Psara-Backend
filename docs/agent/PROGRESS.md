# Progress Board

> **Status:** LIVE — updated at the end of every session · **Owner:** current agent · **Last updated:** 2026-12-18 (S067) — P0 to P4 closed; G0 and G1 MET; G2 and G3 remain open. P5 is IN_PROGRESS on `feat/p5-order-service-foundation` (uncommitted); exit gate not met.
> **Rule:** this file describes what actually happened. When it disagrees with the roadmap, this file is right and the roadmap gets corrected.

---

## 1. Current state

| Field | Value |
|---|---|
| Project status | `IN PROGRESS` |
| Current phase | P5 — Orders |
| Phase status | P5 `IN_PROGRESS` (S067, 2026-12-18; endpoints, tests and docs corrected; exit gate not met) |
| Last completed phase | P3 — Store read path (2026-12-16). G2 also needs P7-media |
| Current milestone | M3 (P4 to P6); M2 closes with P7-media |
| Next milestone gate | G3; G2 stays open until P7-media |
| Blocking issues | None for P4; `ISS-019` closed in S065 (off-by-default switches); `TD-014` open before production routing of cart writes or store owner reads; `ISS-012` mitigated |

---

## 2. Phase status

Legend: `NOT STARTED` · `READY` (dependencies met) · `IN_PROGRESS` · `BLOCKED` (dependency red) · `DONE` (gate passed) · `DEFERRED`

| Phase | Name | Status | % | Gate | Verification command | Last verified |
|---|---|---|---:|---|---|---|
| P0 | Foundation and platform | DONE | 100 | G0 | `docker compose up` + `./mvnw -q verify` | 2026-12-09 (S024): 169 tests, 0 failures/errors/skips; G0 runtime drills green — trace gateway->service->DB in Tempo, deliberate 500 fired `High5xxErrorRate` with runbook, one-command rollback 18.5 s, 429 burst with `Retry-After` |
| P1 | Edge and identity (`auth-service`) | DONE | 100 | G1 | `./mvnw -q -pl services/auth-service -am verify` (`test` skips `*IT`; use `verify`) | 2026-12-15 (S051): full reactor `./mvnw verify` 454 tests, 0 failures/errors/skips; gateway 52, auth-service 197, notification-service 17; BUILD SUCCESS; CI green on `a779ce1` |
| P2 | Catalog read path | DONE | 100 | G2 | `./mvnw -q -pl services/catalog-service -am verify` | 2026-12-16 (S057): Linux/JDK 21 `./mvnw verify` Maven exit 0; 585 tests, 0 failures/errors/skips; CI green on `d3768e2`, run 49709861044; demo-data reconciliation 154/154, 834 reads, 0 mismatches |
| P3 | Store read path | DONE | 100 | G2 | `./mvnw -q -pl services/store-service -am verify` | 2026-12-16 (S058): local, 681 tests, 0 failures/errors/skips, in two runs (`PHASE-P3.md` §6); migration 25/25, 96 reads compared, 0 mismatches; CI green on `cb7bff6`, run 49737469936 |
| P4 | Cart | DONE | 100 | G3 | `.\mvnw.cmd clean verify` | 2026-12-16 (S061/S062): BUILD SUCCESS, 715 tests, 0 failures/errors/skips; cart 34 tests green; contract checks passed; packaged readiness UP; CI green on `1763a1a` (run `49767505194`) |
| P5 | Orders | IN_PROGRESS | 90 | G3 | `.\mvnw.cmd -pl services/order-service -am verify` | 2026-12-18 (S067): corrected paths, store ownership, ORD-1…ORD-14 tests, compensation, ETL and contracts; see `PHASE-P5.md` §6 and `HANDOFF.md` §2. Exit gate not met (payment-service does not exist until P6) |
| P6 | Payments and subscriptions | IN_PROGRESS | 90 | G3 | `.\mvnw.cmd -pl services/payment-service -am verify` | 2026-12-21 (S068): `payment-service` full verify green (unit + 5 ITs, JaCoCo, Checkstyle 0, SpotBugs 0); OpenAPI & AsyncAPI verified. Exit gate G3 awaits 7-day sandbox reconciliation & live sandbox E2E. S097 (2026-12-23): PayWay adapter checked against the live sandbox; BUG-045…BUG-048 fixed (28 tests); live purchase blocked by ABA code 21, the merchant's API access has ended |
| P7 | Store writes and media | IN_PROGRESS | 90 | G2/G4 | `.\mvnw.cmd -pl services/catalog-service,services/store-service,services/media-service -am verify` | 2026-12-22 (S069): `catalog-service` (`P7-T5`–`P7-T10`, `P7-T14`, `P7-T15`, 172 ITs + 52 unit) & `store-service` (`P7-T11`–`P7-T14`, 57 ITs + unit) full verify green; JaCoCo, Checkstyle 0, SpotBugs 0; OpenAPI & AsyncAPI verified. Exit gate awaits live legacy base64 import & reconciliation. S080: BUG-043 fixed, store creation (`P7-T11`) now calls a real auth route, `POST /internal/users/{id}/seller-onboarding`, before its transaction (Q-126) |
| P8 | Reviews | IN_PROGRESS | 90 | G4 | `.\mvnw.cmd -B clean verify` | 2026-12-22 (S069): `review-service` (`P8-T1`–`P8-T11`, `REV-1`–`REV-8`) + `store-service` `ReviewAggregateUpdatedConsumer` implemented under exception `ISS-023`; `.\mvnw.cmd -pl services/review-service -am verify` and full 19-module `.\mvnw.cmd -B clean verify` green (BUILD SUCCESS, 17m41s) |
| P9 | Payouts | IN_PROGRESS | 85 | G4 | `.\mvnw.cmd -pl services/order-service,services/payout-service -am verify` | 2026-12-22 (S070): `payout-service` (`P9-T1`–`P9-T11`, `P9-T13`; `P9-T12` partial) under exception `ISS-023`; `PAYOUT-1`–`PAYOUT-12` green; order-service COD fix `BUG-040`. Gate open: bank reconciliation of legacy payouts (`Q-83`) |
| P10 | Promotions and discounts | IN_PROGRESS | 90 | G4 | `.\mvnw.cmd -pl services/payment-service,services/order-service,services/promotion-service -am verify` (`test` skips `*IT`) | 2026-12-22 (S071): `promotion-service` (`P10-T1`–`P10-T14`) under exception `ISS-023`; `PROMO-1`–`PROMO-11` green; payment-service slide payments (`V3`), order-service ignores slide `payment.succeeded`. Gate open: staging slide payment through the PayWay sandbox |
| P11 | POS | IN_PROGRESS | 90 | G4 | `.\mvnw.cmd -pl services/pos-service,services/payment-service,services/catalog-service -am verify` (`test` skips `*IT`) | 2026-12-22 (S072): `pos-service` (`P11-T1`–`P11-T13`) under exception `ISS-023`; `POS-1`–`POS-12` green, full simulated shop day reconciles to the cent; payment-service POS KHQR (`V4`), catalog restocks from `pos.refund.completed.v1`. Gate open: legacy POS ETL run on the production copy |
| P12 | Support, notifications, analytics, share, admin | IN_PROGRESS | 85 | G5 | `.\mvnw.cmd -pl services/support-service,services/notification-service,services/analytics-service,services/share-service,services/admin-service -am verify` (`test` skips `*IT`) | 2026-12-22 (S073): started under exception `ISS-023`, one branch per service. `support-service` built (`P12-T1`, most of `P12-T2`): seller, buyer and admin cases, status machine, numbering, replies by role, three events, legacy ETL; `SUPPORT-1`–`SUPPORT-4`, `STORE-13`, `STORE-14` green. 2026-12-22 (S074): `notification-service` in-app, SSE, seller feed and event-driven email (`P12-T3`, `P12-T4`); `NOTIF-1`–`NOTIF-4` green; `P12-T5` preferences not built (Q-115); auth-service `GET /internal/users/{id}`. 2026-12-22 (S075): `analytics-service` facts, dims, rollups, 17-type consumer, seller analytics (legacy + v1), seller dashboard, admin overview, report jobs with signed downloads (`P12-T6`–`P12-T10`); `ANA-1`–`ANA-6` green; `P12-T14` backfill not built; order-service internal order gained `lines`. 2026-12-22 (S076): `share-service` product and store Open Graph pages (`P12-T11`), generic `404`, no data leak (Q-122). Not started: admin S077: admin-service overview and sellers list (P12-T12 without settings, Q-123) composed from five services' internal routes; BUG-044 fixed (store follows `subscription.paid.v1`). S078: admin settings (`GET|PUT /api/admin/settings`, payout + plan prices, Q-125) completes P12-T12; P12-T13 admin audit: `admin_audit_log` filled from `admin.action.performed.v1` appended by six owners in their own transactions (Q-124); ADMIN-1 audit row and ADMIN-7 green; main's red `e01ac45` fixed (ISS-026, closed). S079: P12-T5 notification preferences per category, `GET|PUT /api/notifications/preferences` (not in §20.16, built at the owner's request, Q-115). Left: P12-T14 backfill, P12-T15 fixtures, G5 Mailpit evidence. |
| P13 | Gateway rewrites and cutover rehearsal | IN_PROGRESS | 60 | G6 | `./mvnw -B -pl platform-services/gateway clean verify -Dfailsafe.runOrder=reversealphabetical` + parity report | 2026-12-22 (S083): started under exception `ISS-023` at the owner's request. P13-T1/T2/T3 (external half): route table generated from the 16 contracts, one off-by-default switch per service (Q-127); gateway 11 unit + 439 IT green. `GET /api/sellers/my-stores/{id}/finance` served by no service (ISS-027). Merged `b56eec0`, main CI green. 2026-12-23 (S084): P13-T4 request body limits (6 MB / 25 MB, `413 FILE_TOO_LARGE`, Q-128); gateway 11 unit + 444 IT green; merged `2838e80`, main CI green. S085: P13-T5 per-route circuit breakers and GET-only retries (Q-129); gateway 11 unit + 449 IT green; merged `991ba21`, main CI green. S086: P13-T11 `Deprecation`/`Sunset` headers on legacy paths, off by default (Q-130); gateway 14 unit + 463 IT green; merged `3668ea9`, main CI green. S087: P13-T6 aggregated docs from the committed contracts, off by default (Q-131); gateway 14 unit + 467 IT green; merged `b673519`. S088: P13-T8 legacy URL parity report (`docs/ops/legacy-url-parity.md`, `LegacyUrlParityReportTest`, merged `d3be946`, main CI green). S089: P13-T7 CI contract suite (`verify-contracts.sh`, `ContractSuiteTest`, `active-slides-response.json`, merged `2135f28`, main CI green). S090: `ISS-027` closed (`payout-service` finance endpoint, merged `15cd89f`). S091: `ISS-028` closed (`/api/v1` aliases on `media-service` + `payment-service`; 0 missing business endpoints, 0 missing `/api/v1` twins, 390 OpenAPI ops; `media-service` 4+3, `payment-service` 6+11, `gateway` 16+486 green). S092: closed `Q-01`/`Q-134` (no Pact broker; OpenAPI diff + fixtures + AsyncAPI), updated `LegacyUrlParityReportTest` prose, wrote `docs/ops/decommission-runbook.md` (`P13-T12` written half) and `docs/ops/token-bridge-removal-plan.md` (`P13-T13`). S093: pinned explicit `operationId`s on 7 media/payment endpoints (`5e3ade2`; Redocly diff vs `15cd89f` 0 major); manual full-reactor `CI #63` (`51245879873`) passed build/tests/coverage/static analysis, reference image/Trivy, secret scan, and whitespace. Staging tasks not started |

---

## 3. Milestone gates

| Gate | Milestone | Status | Evidence location | Signed by / date |
|---|---|---|---|---|
| G0 | M0 Foundation | MET | `PHASE-P0.md` §6 | Buffy, 2026-12-09 (S024) |
| G1 | M1 Identity | MET | `PHASE-P1.md` §6 (legacy checks moved to the cutover, ADR-0023) | Claude Code, 2026-12-15 (S052) |
| G2 | M2 Read parity | NOT MET | `PHASE-P2.md` / `PHASE-P3.md` | — |
| G3 | M3 Money safe | NOT MET | `PHASE-P5.md` / `PHASE-P6.md` | — |
| G4 | M4 Seller complete | NOT MET | `PHASE-P9.md` §6 | — |
| G5 | M4 Admin complete | NOT MET | `PHASE-P12.md` §6 | — |
| G6 | M5 Decommission-ready | NOT MET | `PHASE-P13.md` §6 | — |

---

## 4. Active tasks

| Phase | Task id | Description | Status |
|---|---|---|---|
| P0 | P0-T1, P0-T2 | Repository layout and parent POM / Java Enforcer / P0 reactor | complete |
| P0 | P0-T1 … P0-T3 | Repository scaffold, Maven reactor, and platform-common primitives | complete |
| P0 | P0-T1 … P0-T4 | Repository scaffold, Maven reactor, platform-common primitives, and dual error rendering | complete |
| P0 | P0-T5 | `platform-security` RS256-pinned resource-server config (permissive) | complete |
| P0 | P0-T6 | `platform-messaging` outbox, relay, envelope, consumer base | complete |
| P0 | P0-T9 | dev compose stack | complete: 5 services healthy (MinIO via `pgsty/minio`, Q-33) |
| P0 | P0-T7 | `platform-observability`: JSON logging, redaction test, Micrometer common tags, outbox backlog gauge | complete (Codex S010; full reactor green) |
| P0 | P0-T10 | PostgreSQL schemas, per-service roles/grants, extensions and isolation test | complete (Codex S011; full reactor green) |
| P0 | P0-T8 | `platform-test`: container base class, JWT factory, fixtures, ArchUnit rules, H2 ban | complete (Codex S012; full reactor green) |
| P0 | P0-T11 | `discovery-server` Eureka, Git-backed `config-server`, and config repository layout | complete (S015; full reactor green) |
| P0 | P0-T12 | Reactive gateway skeleton, CORS, same-origin CSRF guard, Redis/Bucket4j rate limits, correlation id and optional JWT pre-check | complete (S016; 5 integration + 1 unit test green) |
| P0 | P0-T13 | Reference service end-to-end harness | complete (S017; 169 full-reactor tests green) |
| P0 | P0-T14 | CI pipeline with path filters and all gates | complete (S020/S021 verification): PR #3 merged to `main` (`1b4514e`), CI run 48218074125 green; scoped waiver ADR-0021/TD-011 active |
| P0 | P0-T15 | Dashboards + three alerts + runbooks scaffolded | complete (S021): merged to `main` (`cb38a99`), CI 48239920479 green; runtime rules/dashboards verified; alert-fire drill still open under G0 |
| P0 | P0-T16 | Seed script skeleton (idempotent, dev-profile gated) | complete (S022): `scripts/seed/dev/*` added; gated+idempotent; applied twice against local Postgres |
| P0 | P0-T17 | `docs/agent/PROGRESS.md` initialised with all phases | complete (S023): `docs/agent/PROGRESS.md` lists P0-P13 with gate/verification columns; P0 marked `IN_PROGRESS`. |
| P0 | P0-T15 (G0 evidence) | dashboards, alerts, runbooks exercised | complete (S024): alert fired with runbook link; trace and rollback evidence captured |
| P1 | P1-T1 | Flyway migrations for the 7 auth tables + outbox | complete (S025): `V2__auth_schema.sql` applies §6.2 DDL on platform `V1`; `AuthSchemaIT` green |
| P1 | P1-T2 | `User` entity, enums, BCrypt(12) encoder | complete (S025): `UserTest` + `AuthConfigurationTest` green |
| P1 | P1-T3 | Buyer registration: validation, normalisation, `409 EMAIL_IN_USE`, code issue, `user.registered.v1` | complete (S026): `RegistrationIT` 7 tests green; `201 {message,email}`, no session |
| P1 | P1-T4 | Email verification: hashed code lookup, 10 min, 5 attempts, session start | complete (S028): `EmailVerificationIT` 7 tests green; `200 {message,user,token,accessToken}` + both cookies, `400 INVALID_CODE`, `user.verified.v1` |
| P1 | P1-T5 | Login: lockout counters, constant-time compare, `expectedRole`, cookies + body token alias | complete (S029): `LoginIT` 12 + `LoginLockoutTest` 3 green; `200 {message:"Signed in successfully",user,token,accessToken}` + cookies, AUTH-4 `423 ACCOUNT_LOCKED`, AUTH-5 `403 ACCOUNT_INACTIVE`, AUTH-6 `401 INVALID_CREDENTIALS` |
| P1 | P1-T6 | Refresh rotation with reuse detection revoking the family | complete (S030): `RefreshIT` 7 green; `200 {message,user}` + rotated cookies (no body token), AUTH-7 rotation, AUTH-8 reuse revokes the `replaced_by` chain, all negatives `401 INVALID_REFRESH_TOKEN` |
| P1 | P1-T7 | Logout: family revoke + `jti` denylist (Redis) | complete (S031): `LogoutIT` 8 + `AccessTokenDenylistTest` 3 + `LogoutServiceTest` 2 green; `200 {message}` + both cookies cleared, presented family revoked, `khmercraft:auth:denylist:jti:<jti>` with TTL = remaining lifetime; denylist enforcement lands in T11 |
| P1 | P1-T8 | Forgot/reset password: hashed single-use token, `token_version` bump, revoke sessions | complete (S032): `PasswordResetIT` 9 green; forgot `200 {message}` identical for unknown emails with a 250 ms timing floor (AUTH-11; Q-44 keeps 200 over 202), 30-min single-use hashed token + `password-reset` email; reset bumps `token_version`, revokes every refresh token, spends other reset tokens, publishes `user.password.changed.v1`; `TOKEN_STALE` enforcement (AUTH-9) lands with T10/T11 |
| P1 | P1-T9 | Change password: current-password check, reuse-of-last-3 rejection, other sessions revoked | complete (S033): `ChangePasswordIT` 9 green; `password_history` table added (owner decision, Q-47); `400 WRONG_PASSWORD` added to `ErrorCode`; caller keeps a fresh cookie session, all other sessions revoked; AUTH-9 `401 TOKEN_STALE` proven on this endpoint; BUG-006 fixed |
| P1 | P1-T10 | `JwtService`: RS256 sign/verify, claims, pinned algorithm, `ver` check, JWKS endpoint | complete (S034): `GET /.well-known/jwks.json`; in-process RS256 decoder; platform `AccessTokenStatusCheck` hook + `AuthAccessTokenStatusCheck` enforce `ver` (`401 TOKEN_STALE`, AUTH-9) and the logout denylist on every authenticated auth route; `JwksIT` 3, `AccessTokenStatusIT` 6, `AuthJwtConfigurationTest` 2, `AuthAccessTokenStatusCheckTest` 4, platform-security +5 |
| P1 | P1-T12 | `/auth/me`, `PATCH /api/auth/me`, address book CRUD + default handling | complete (S036): `V4__profile_and_address_book.sql` (users `locale`/`avatar_media_id`; addresses `label`/`deleted_at`); `GET /auth/me` + `PATCH /me` on all three auth prefixes returning `{user}` and publishing `user.profile.updated.v1`; `/api/addresses` + `/api/v1/addresses` CRUD, max 20 (`409 ADDRESS_LIMIT`), one default, default-first list, soft delete with default promotion, foreign/missing `404 ADDRESS_NOT_FOUND`; `ProfileIT` 6 + `AddressIT` 8 green; auth-service 111 tests, full reactor 292 green |
| P1 | P1-T13 | Wishlist CRUD + idempotent merge | complete (S037): `GET /api/wishlist` (+ `/api/v1/wishlist`, `/api/v1/users/me/wishlist`), `POST` `{productId}` → `201 {added:true}`, `DELETE /{productId}` → `204`, `POST /merge` (≤200) → `200 {merged:number}`; conflict-safe insert makes add/merge idempotent, merge dedupes and counts new entries, remove is idempotent, lists are caller-scoped and newest first; Q-53 defers the §19.6 product summary to P2; `WishlistIT` 8 green; auth-service 119 tests, full reactor 300 green |
| P1 | P1-T14 | Admin user list + status change with audit hook | complete (S038): `GET /api/admin/users` (+ `/api/v1/admin/users`) with search/role/status filters, 1-based paging (default 20, max 100) and `{users,total,page,limit,totalPages}`; `PATCH /api/admin/users/{userId}/status` suspends/reactivates, bumps `token_version`, revokes every refresh family and publishes `user.suspended.v1 {userId,reason,byUserId}`; repeat status is a no-op; unknown id `404 USER_NOT_FOUND`; ADMIN-only (anonymous `401`, BUYER `403`); `AdminUserIT` 6 green; auth-service 125 tests, full reactor 306 green; ADMIN-1 audit-row half deferred to P12 |
| P1 | P1-T15 | OAuth Google (authorization code, signed state) and Telegram (OIDC/JWKS cache 1 h) | complete (S039): `GET /auth/google|/google/callback|/telegram|/telegram/callback` on all three prefixes; HMAC-signed expiring state with provider binding and safe `returnUrl`; `503 OAUTH_NOT_CONFIGURED` when a provider is off; Google code+userinfo with verified-email linking; Telegram code exchange or direct `id_token` verified against a 1 h JWKS cache (one refetch on failure), linked by `telegram_id`; new accounts are verified BUYERs with a random password hash + `user.registered.v1`; success redirects to `${WEB_URL}${returnUrl}` with both cookies, any failure to `/login?oauthError=<provider>`; suspended accounts refused; Q-55 records the open details; `OAuthIT` 13 + `OAuthNotConfiguredIT` 2 + `OAuthStateServiceTest` 6 green; auth-service 146 tests, full reactor 327 green |
| P1 | P1-T11 | `SecurityFilterChain` per spec §8.2 + legacy-shaped `AuthenticationEntryPoint` | complete (S035): platform `ServiceHttpSecurity` hook (one bean per service; route rules + headers); auth-service `AuthHttpSecurity` permits the §8.2 public routes on all 3 prefixes + JWKS/actuator, `ADMIN` on `/api/admin/**`, `authenticated()` otherwise; CSP/frame/referrer headers; entry point = platform dual-envelope writer; BUG-007 fixed; `SecurityChainIT` 6, `ServiceRulesIntegrationTest` 5, `PlatformSecurityAutoConfigurationTest` +2; full reactor 278 green |
| P1 | P1-T16 | Redis rate limits on public auth routes + `POST /auth/resend-code` | complete (S040): Redis fixed-window Lua limiter (`khmercraft:auth:rate:<group>:<ip>\|<sha256-16(normalised email)>`, only a truncated email hash stored) — login 5/15 min per IP+email, registration 10/h per IP, forgot/resend 5/15 min per IP+email, reset-password per IP; exceeded budget → `429 RATE_LIMITED` + `Retry-After` (SEC-2); guard runs after Bean Validation so malformed requests don't spend budget; client IP = first `X-Forwarded-For` entry, socket-peer fallback; BR-51 lockout wins over the login budget (`423 ACCOUNT_LOCKED` preserved, AUTH-4); Redis outage → warning + finite per-instance window, never unlimited (fail closed, Q-57); missing §20.1 `POST /auth/resend-code` implemented (BUG-008): uniform `200` message, fresh hashed 6-digit code replacing the previous one, `email.requested.v1` (`verify-email`) in the same transaction, no code/email for unknown or already-verified addresses (Q-56); no new dependency (hand-rolled limiter over the existing Redis starter; gateway keeps Bucket4j); test profile inflates budgets to 10000 so ITs sharing one loopback IP/container don't trip each other; `RateLimiterTest` 5 + `RateLimitIT` 4 + `ResendCodeIT` 4 green; auth-service 159 tests, full reactor 340 green |
| P1 | P1-T17 | `notification-service` minimal: `email.requested.v1` consumer, Thymeleaf templates, `email_logs` | complete (S041): idempotent consumer on `notification.email-requested` (claim+send+log in one transaction, `(eventId, templateCode)`; unknown type skipped, unknown template/malformed = poison → retry ×5 → DLQ); DB-row templates rendered with Thymeleaf (`verify-email`, `password-reset` seeded per §21.7; `th:href` for the reset URL in the anchor attribute); `V2__notification_email.sql` (`email_templates` §21.7 verbatim widths + `body_text NOT NULL`, `email_logs` §6.2, no FK); SMTP via starter-mail (Mailpit in dev), inert sender with an observable log line when `SMTP_HOST` is unset; codes/tokens never logged (A-16); Q-39 answered (async emit + `201`, no sync `503`); inherited uncommitted code had a red baseline (2 IT errors + 1 checkstyle) — all fixed pre-commit, `V2` never applied to a shared DB; `EmailDeliveryServiceTest` 5 + `EmailRequestedConsumerIT` 8 green; notification-service 13 tests, full reactor 353 green |
| P1 | P1-T18 | Token bridge: legacy stack validates the new RS256 public key; documented + tested | complete (S042): `TokenBridgeIT` 4 tests — a real login token verifies through `PlatformJwtDecoders.fromJwkSetUri` built only from the published `/.well-known/jwks.json` over HTTP (`CurrentUsers.fromJwt` id/role/ver, exact iss, aud, exp>iat); foreign key under same kid, unknown kid, and tampered `role: ADMIN` payload each rejected (`JwtException`); contract written in `SECURITY_ARCHITECTURE.md` §13 (fetch JWKS, pin RS256, kid selection, iss/aud/exp/nbf/sub/role/ver, refetch on unknown kid); legacy Express code is not in this repo so proof is independent-verifier level and the §6 gate box stays unticked (G1 NOT MET); bridge ≠ live ver/denylist (Q-50 still open), gateway pre-check (disabled by default) not proven by this IT; no production code changed; auth-service 163 tests green |
| P1 | P1-T19 | Seed users (spec §22.3) dev-profile gated, idempotent | complete (S043): `SeedUsers` (`@Profile("dev")` `CommandLineRunner`) seeds the 4 §22.3 accounts verified+ACTIVE with BCrypt(12) hashes, UUIDv7 ids, idempotent by case-insensitive email; stores/products deferred to owning services (A-4/A-5); `SeedUsersIT` 3 + `SeedUsersGatingIT` 1 green; auth-service 167 tests green |
| P1 | P1-T20 | OpenAPI export + contract fixtures | complete (S044): `contracts/openapi/auth-service.yaml` exported and drift-tested (`OpenApiContractIT` 2), 14 fixtures in `contracts/fixtures/auth/` (`AuthResponseContractIT` 7); wrong exported success statuses corrected, JWKS `use: sig`, API docs off by default; TD-012 logged |
| P1 | P1-T21 | Seller registration `POST /auth/register-seller` (AUTH-12 role/session half) | complete (S045): `SellerRegistrationIT` 8, `StoreSlugTest` 2, fixture + contract re-export; `user.registered.v1` carries `sellerIntent`; Q-58; ISS-014 closed. Store row awaits P3 (ISS-015) |
| P1 | P1-T22 | Gateway route to auth-service behind `GATEWAY_AUTH_ROUTE_ENABLED` | complete (S049): `AuthRouteIT` 23, `AuthRouteDisabledIT` 5; live drill through the route 49/49; Q-60; ISS-016 closed. Off by default |
| P2 | P2-T1, P2-T2, P2-T3 | Catalog Flyway schema, dev seed, and JPA entities | complete (S053): `V2__catalog_schema.sql`, six seed products, categories, product/images/variants entities |
| P2 | P2-T5, P2-T6, P2-T7, P2-T8, P2-T9, P2-T10, P2-T12 | Catalog list/search/filter/sort/detail/image/category responses | complete (S056): reworked against the legacy source; ten defects fixed (BUG-025 to BUG-034) |
| P2 | P2-T13, P2-T15 | Review aggregate consumer skeleton and OpenAPI | complete (S056): consumer bound to `kc.events` and tested, event documented; contract passes the lint, with typed errors (TD-012 in part) |
| P2 | P2-T4, P2-T14 | Legacy Mongo ETL and shadow-read harness | complete and run on the legacy application with demo data (S056, `PHASE-P2.md` §6); production-data run moved to the cutover (ADR-0024) |
| P2 | P2-T11 | `/api/sellers` directory projection | moved to P3-T13 (Q-15, ISS-020), done |
| P3 | P3-T1 … P3-T17 | Store schema, migration, reads, seller directory, registration consumer, service tokens, comparison | complete (S058): evidence in `PHASE-P3.md` §6 |
| P4 | P4-T1 … P4-T11 | Cart schema, API, pricing, catalog enrichment, cache, event consumer, contract, legacy-data rehearsal | complete (S061): full clean verify, contract validation, packaged-service readiness, and P4 exit checks green |
| P2 | P2-T16 | Gateway route for catalog read paths behind `GATEWAY_CATALOG_ROUTE_ENABLED` (`ISS-019`) | complete (S065): `WebsiteRoutesEnabledIT`, `WebsiteRoutesDisabledIT` green |
| P3 | P3-T18 | Gateway route for store read paths behind `GATEWAY_STORE_ROUTE_ENABLED` (`ISS-019`) | complete (S065): `WebsiteRoutesEnabledIT`, `WebsiteRoutesDisabledIT` green |
| P4 | P4-T12 | Gateway route for cart paths behind `GATEWAY_CART_ROUTE_ENABLED` (`ISS-019`) | complete (S065): `WebsiteRoutesEnabledIT`, `WebsiteRoutesDisabledIT` green |

---

## 5. Completion reports

Append one block per closed phase, using the `AGENTS.md` §9 format. Newest last.

```text
Phase: P0 — Foundation and Platform
Endpoints: 1 reference endpoint (not a product endpoint) + 1 reference-profile-only failure-drill endpoint
BRs covered: none (platform only)
Tests: 169 added, green (`./mvnw -q verify`)
Test IDs green: n/a — infrastructure evidence listed in PHASE-P0.md §6
Migrations: platform outbox_events, idempotency_keys, processed_events; reference_pings
Events published: platform.reference.pinged.v1 (proves the outbox)
Events consumed: reference consumer (proves the base class)
Deviations: Q-01 Pact provider checks deferred to P6; Q-27…Q-32 defaults applied; Q-33 pgsty/minio; Q-37 + ADR-0021 scoped Trivy waiver
Contract diff: n/a — no product API yet
Docs updated: PHASE-P0.md, PROGRESS.md, HANDOFF.md, SESSION_LOG.md, OBSERVABILITY_AND_SLO.md, INFRASTRUCTURE_AND_DEPLOYMENT.md, deploy-rollback.md, BUGS.md, LESSONS_LEARNED.md, MISTAKES.md
Verification: docker compose up (infra + observability + reference) + ./mvnw -q verify -> all profiles healthy; 169 tests, 0 failures/errors/skips; G0 drills green
Handoff written: yes
```

```text
Phase: P1 — Edge and Identity (auth-service)
Endpoints: 27 product endpoints + JWKS, 72 operations with their path prefixes —
  POST /auth/register, /auth/register-seller, /auth/verify-email, /auth/resend-code, /auth/login, /auth/refresh, /auth/logout,
       /auth/forgot-password, /auth/reset-password; PATCH /auth/change-password
  GET /auth/google, /auth/google/callback, /auth/telegram, /auth/telegram/callback, /auth/me; PATCH /auth/me
  GET, POST /api/addresses; PATCH, DELETE /api/addresses/{id}; POST /api/addresses/{id}/default
  GET, POST /api/wishlist; DELETE /api/wishlist/{productId}; POST /api/wishlist/merge
  GET /api/admin/users; PATCH /api/admin/users/{userId}/status; GET /.well-known/jwks.json
BRs covered: BR-50 … BR-56
Tests: 454 in the reactor (169 at the P0 close), green (`./mvnw verify`); gateway 52, auth-service 197, notification-service 17
Test IDs green: AUTH-1, AUTH-2, AUTH-3, AUTH-4, AUTH-5, AUTH-6, AUTH-7, AUTH-8, AUTH-9, AUTH-10, AUTH-11 (200 instead of 202, Q-44),
  AUTH-12 role and session half only
Migrations: auth V2__auth_schema.sql, V3__password_history.sql, V4__profile_and_address_book.sql; notification V2__notification_email.sql
Events published: user.registered.v1, user.verified.v1, user.password.changed.v1, user.suspended.v1, user.profile.updated.v1, email.requested.v1
Events consumed: email.requested.v1 (notification-service)
Deviations:
  - AUTH-12 store row: deferred to P3 (Q-26); P3 has no task for it yet (ISS-015)
  - legacy token check, login replay, login p95 baseline: not run, moved to the identity cutover (ADR-0023, TD-013)
  - revoked tokens outside auth-service: accepted for up to 15 minutes (Q-50, TD-014)
  - gateway route to auth-service: off by default (P1-T22)
  - admin audit row: P12; a log line until then (Q-54)
  - contract errors are prose only (TD-012, P2); second instance of a service blocked by DB connection limits (ISS-017)
  - defaults applied where the spec is silent: Q-38 … Q-61, see open-questions.md
Contract diff: first export of contracts/openapi/auth-service.yaml; contracts/asyncapi/khmercraft-events.yaml added
Docs updated: PHASE-P1, PHASE-P13, PROGRESS, HANDOFF, SESSION_LOG, TRACEABILITY, TECH_DEBT, BUGS, ISSUES, open-questions, ADR-0023,
  ADR-INDEX, QUALITY_GATES, ROADMAP, TEST_STRATEGY, API_CONTRACT_STRATEGY, SECURITY_ARCHITECTURE, EVENT_AND_SAGA_DESIGN,
  INFRASTRUCTURE_AND_DEPLOYMENT, DATA_MODEL, SERVICE_CATALOG
Verification: ./mvnw verify -> BUILD SUCCESS, 454 tests, 0 failures/errors/skips, 13:31 min (S051, local);
  live drill through the gateway -> 49 of 49 (S049; the event contract and BUG-018/019 fixes came later and have automated tests only)
CI: green on main at a779ce1, GitHub Actions run 49525983738 (2026-12-15); the first run, on de4d47d, failed on BUG-020
Handoff written: yes
```

```text
Phase: P2 — Catalog Read Path (catalog-service)
Endpoints: 4, each on its legacy path and on /api/v1 —
  GET /api/products, GET /api/products/{idOrSlug}, GET /api/products/{idOrSlug}/image, GET /api/categories
BRs covered: BR-38 … BR-45 on the read side; BR-36 consumer behind a flag
Tests: 128 in catalog-service, 585 in the reactor (454 at the P1 close), green (`./mvnw clean verify`)
Test IDs green: CAT-1, CAT-2, CAT-3, CAT-4, CAT-5, CAT-6, CAT-7, CAT-8, CAT-9, CAT-10
Migrations: catalog V2__catalog_schema.sql, V3__media_urls_and_read_indexes.sql
Events published: none
Events consumed: review.aggregate.updated.v1 (off until P8)
Deviations:
  - compared with the legacy application on demo data; the production-data run moved to the cutover (ADR-0024)
  - GET /api/sellers moved to P3-T13 (Q-15, ISS-020)
  - gateway route to catalog-service: none yet (ISS-019)
  - defaults applied where the spec is silent: Q-62, Q-63, Q-64, Q-65
  - the comparison job itself has no automated test (TD-015)
Contract diff: first export of contracts/openapi/catalog-service.yaml; auth-service.yaml gained typed error responses,
  nothing removed and no breaking change (TD-012); review.aggregate.updated.v1 added to the AsyncAPI document
Docs updated: PHASE-P2, PHASE-P3, PHASE-P13, PROGRESS, HANDOFF, SESSION_LOG, TRACEABILITY, TECH_DEBT, BUGS, ISSUES, MISTAKES,
  LESSONS_LEARNED, open-questions, ADR-0024, ADR-INDEX, ROADMAP, API_CONTRACT_STRATEGY, DATA_MODEL, EVENT_AND_SAGA_DESIGN,
  SERVICE_CATALOG, RUNBOOK_INDEX, ops/catalog-migration
Verification: ./mvnw clean verify -> BUILD SUCCESS, 585 tests, 0 failures/errors/skips, 19:17 min (S056, local);
  LF Linux/JDK 21 ./mvnw verify -> Maven exit 0, 585 tests, 0 failures/errors/skips across 99 reports
  (outer output wrapper exited 1 and did not capture the BUILD line); gitleaks found no leaks;
  bash scripts/ci/verify-contracts.sh 9bf3752 4e2aaadc982dc2fdf8c02ee71721282e0dc33119 -> auth-service 0 major changes;
  migration 154 of 154 products, all totals equal; shadow comparison 834 reads, 0 mismatches
CI: green on main at d3768e2 (GitHub Actions run 49709861044; full Maven reactor, secret scan, contract validation, image scan, whitespace check)
Handoff written: yes
```

```text
Phase: P3 — Store Read Path (store-service)
Endpoints: 9 reads, each on its legacy path and on /api/v1 —
  GET /api/sellers, /api/sellers/stores, /api/sellers/stores/{idOrSlug}, /api/sellers/my-stores, /api/sellers/my-stores/{storeId},
      /api/store-categories/stores/{idOrSlug}, /api/store-categories/my-stores/{storeId},
      /api/store-collections/stores/{idOrSlug}, /api/store-collections/stores/{idOrSlug}/{collection}
  internal: store-service GET /internal/stores/{id}, /internal/stores/by-owner/{userId};
      catalog-service POST /internal/products/batch, GET /internal/sellers
BRs covered: BR-31, BR-56
Tests: 71 in store-service, 681 in the reactor (585 at the P2 close), green (two runs, see Verification)
Test IDs green: STORE-1, STORE-2, STORE-4 for reads; AUTH-12 store half. STORE-3 and the write half of STORE-4 belong to P7
Migrations: store V2__store_schema.sql
Events published: store.created.v1
Events consumed: user.registered.v1 (seller intent)
Deviations:
  - compared with the legacy application on demo data; the production-data run is at the cutover (PHASE-P13 §6)
  - store.updated.v1 comes with the first write path (P7); no store handler for review.aggregate.updated.v1 (P8 defines it)
  - pendingPlan is part of the P7 create answer, so it is in no read answer
  - the store_hours order test waits for the first endpoint that returns hours (TD-016)
  - gateway route to store-service: none yet (ISS-019); a revoked token opens the owner views for up to 15 minutes (TD-014)
  - defaults applied where the spec is silent: Q-66, Q-67, Q-68, Q-69, Q-70; ADR-0025, ADR-0026
Contract diff: first export of contracts/openapi/store-service.yaml; auth-service and catalog-service unchanged (0 changes);
  store.created.v1 added to the AsyncAPI document
Docs updated: PHASE-P3, PHASE-P7, PHASE-P8, PHASE-P13, PROGRESS, HANDOFF, SESSION_LOG, TRACEABILITY, TECH_DEBT, ISSUES, MISTAKES,
  LESSONS_LEARNED, open-questions, ADR-0025, ADR-0026, ADR-INDEX, API_CONTRACT_STRATEGY, DATA_MODEL, EVENT_AND_SAGA_DESIGN,
  SECURITY_ARCHITECTURE, INFRASTRUCTURE_AND_DEPLOYMENT, SERVICE_CATALOG, RUNBOOK_INDEX, ops/store-migration, ops/catalog-migration
Verification: 681 tests, 0 failures/errors/skips (S058, local), in two runs on the same code:
  ./mvnw clean verify -fae -> 13 of 14 modules pass; store-service failed, its test database did not start in time on a busy machine;
  ./mvnw clean verify -pl services/store-service -am -> BUILD SUCCESS, coverage check included;
  migration 25 of 25 documents, 24 of 24 totals equal, 0 changes on the second run; comparison 96 reads, 0 mismatches
CI: green on main at cb7bff6 (GitHub Actions run 49737469936, the full build in one run on Linux)
Handoff written: yes
```

```text
Phase: P4 — Cart (cart-service)
Endpoints: 12 operations — 5 public endpoints on legacy and /api/v1 paths; 2 internal endpoints
  GET /api/cart, POST /api/cart/items, PATCH /api/cart/items/{itemId},
  DELETE /api/cart/items/{itemId}, DELETE /api/cart/clear; internal GET/DELETE /internal/carts/{userId}
BRs covered: BR-02, BR-03, BR-04, BR-13
Tests: 34 in cart-service (8 unit/architecture + 26 integration), green (`.\mvnw.cmd -pl services/cart-service -am verify`)
Test IDs green: CART-1, CART-2, CART-3, CART-4, CART-5, CART-6, CART-7, CART-8
Migrations: V2__cart_schema.sql
Events published: none
Events consumed: product.updated.v1 (consumer tested; publisher starts in P7)
Deviations: Q-71 default applied (unknown catalog data returns UNKNOWN lines, null prices/totals, and retained itemCount); fabricated-data import rehearsal only, production migration/reconciliation at P13 (ISS-022); owner accepted the existing 15-minute revoked-token window (TD-014); no gateway route approved. G3 remains open until P5/P6.
Contract diff: new cart-service.yaml validated; no cart baseline exists on main to diff; auth/catalog/store contracts show 0 major, 0 minor, 0 patch changes; AsyncAPI validates.
Docs updated: PHASE-P4.md, PROGRESS.md, HANDOFF.md, SESSION_LOG.md, ISSUES.md, BUGS.md, TECH_DEBT.md, TRACEABILITY.md, DATA_MODEL.md, EVENT_AND_SAGA_DESIGN.md, SECURITY_ARCHITECTURE.md, open-questions.md, contracts/openapi/cart-service.yaml, contracts/asyncapi/khmercraft-events.yaml, contracts/fixtures/cart/
Verification: .\mvnw.cmd clean verify -> exit 0, BUILD SUCCESS, 715 tests, 0 failures/errors/skips, 20:36; contract validation and packaged-service readiness also passed.
Handoff written: yes
```

---

## 6. Blockers and risks snapshot

| Type | Item | Impact | Reference |
|---|---|---|---|
| Environment | Java 11 is the default; JDK 24 is available and platform-common sources/tests compile with release 21 | use JDK 21 in CI; JDK 24 is the verified local fallback | ISS-001 |
| Dependency | Docker engine reachable; P4 compose dependencies were healthy for verification and stopped afterwards | MinIO is a third-party rebuild (digest-pinned) | ISS-002 (closed for P4), ISS-010 (mitigated) |
| Decision | Q-01 contract tool, Q-02 frontend scope; Q-27…Q-32 security/messaging interpretations (defaults applied) | not blocking P0 | [`../decisions/open-questions.md`](../decisions/open-questions.md) |
| Documented | Spec self-inconsistencies reconciled (ADMIN-8, PROMO-8, SEC-2 vs §8.6) | none — defaults applied | Q-23, Q-24, Q-25 |

Full register: [`ISSUES.md`](ISSUES.md).

---

## 7. Metrics (updated at each phase close)

| Metric | Value |
|---|---:|
| Phases closed | 5 / 14 |
| Milestone gates met | 2 / 7 |
| Acceptance ids green | 32 / ~130 (AUTH-1…12; CAT-1…10; STORE-1, 2; STORE-4 in part; CART-1…8) |
| Services implemented | 4 / 19 (auth-service, read sides of catalog-service and store-service, cart-service; gateway, config-server, discovery-server and notification-service in part) |
| Migrations applied | 8 (platform `V1`; auth `V2`, `V3`, `V4`; catalog `V2`, `V3`; store `V2`; cart `V2`; P4) |
| Events wired | 7 published, 2 consumed, 2 more behind flags / ~40 |
| Open Q-entries | Q-01…Q-18, Q-23…Q-32, Q-34…Q-36, Q-38…Q-71 open; Q-33 and Q-37 answered |
| Open bugs | 0 |
| Technical debt items | 15 open (TD-001…TD-016, TD-010 repaid, TD-012 in part) |

---

## 8. How to update this file

1. Set the phase `IN_PROGRESS` when you claim it (agent id, date, scope) — in §2 and §4.
2. Tick tasks in the phase file, not here; this file carries the phase-level percentage.
3. On completion: status `DONE`, % = 100, gate row updated, completion report appended in §5, metrics in §7 updated.
4. On blocking: status `BLOCKED` + an `ISSUES.md` entry + the blocking id here.
5. Never mark `DONE` without the gate evidence in the phase file.

---

*This board is the project's pulse. A stale board is worse than no board: it causes the next agent to redo work or skip a gate.*
