# HANDOFF — KhmerCraft (rewritten each session, AGENTS.md §7)

> **Session:** S052 (S045–S051 the same day) · 2026-12-15 · Agent: Claude Code · Branch: `main`, pushed

## 1. Phase state

- **Current phase:** none in progress. P1 is **DONE, G1 MET**; P2 — Catalog read path is **READY**.
- **Last completed task:** P1 merged to `main` (`de4d47d`, `a779ce1`), CI green, phase closed.
- **Next exact action:** when the owner asks to start P2, read `PHASE-P2.md`, claim it in `PROGRESS.md`, branch from `main`, and begin with P2-T1 (catalog Flyway migrations in a new `services/catalog-service`). P2-T4, P2-T14 and the G2 comparison need the legacy application or a product export; ask the owner for them early. Before any push to `main`, run the build in Linux and the gitleaks scan (MIS-015).

## 2. Verification status (exact commands, real results — S051/S052)

- `./mvnw verify` (full reactor, 13:31 min) -> **BUILD SUCCESS**, 454 tests, 0 failures/errors/skips; gateway 52, auth-service 197, notification-service 17. [CI run 49525983738](https://github.com/SoSereysokbotra/java-microservice/actions/runs/49525983738) on `a779ce1`: all jobs green. The same build also passed in a Linux container before the push.
- `npx @asyncapi/cli@6.2.2 validate contracts/asyncapi/khmercraft-events.yaml` -> valid, 0 errors, 0 warnings, 1 note (AsyncAPI 3.1.0 exists).
- `npx @redocly/cli@2.87.0 lint contracts/openapi/auth-service.yaml` -> valid, 86 warnings (S045; contract unchanged since) (72 `operation-4xx-response`, TD-012; 12 `operation-2xx-response`, the OAuth routes that only redirect).
- G1 drills on live services from packaged jars, through the real auth route (S049, not repeated in S050): 49 of 49 checks passed. Four G1 boxes ticked in `PHASE-P1.md` §6.

## 3. Files touched (S045–S052)

- S052: `User`, `UserTest` (BUG-020), `AuthJwtConfigurationTest` (scanner false alarm), P1 closing records.

- S051: `GatewayErrorHandler`, `ErrorCode`, `UpstreamFailureIT`, gateway POM (BUG-019); `RegistrationIT` (AUTH-3); ADR-0023 and the gate documents; `USER_FLOWS.md` committed separately.

- S050: `JwtPrecheckFilter`, `JwtPrecheckFilterTest`, `UpstreamFailureIT` (BUG-018); `contracts/asyncapi/khmercraft-events.yaml`, `EventContract` + test in `platform-test`, `EventContractIT`, `EmailRequestedConsumerIT`, `ReferenceServiceIT`, root and `platform-test` POMs (TD-010).

- S049, all in the gateway: `ClientAddressResolver`, `ClientAddressHeadersFilter`, `GlobalRateLimitFilter`, `GatewayProperties` (BUG-017); `GatewaySecurityHeadersFilter` (BUG-015); `GatewayConfiguration`, `AuthRouteProperties` (P1-T22); tests `ClientAddressIT`, `TrustedProxyClientAddressIT`, `AuthRouteIT`, `AuthRouteDisabledIT`, `GatewayTestSupport`.

- S048: `EmailVerificationService`, `EmailVerificationCode`, `EmailVerificationIT` (BUG-010/011); `GatewaySecurityHeadersFilter`, `GatewayRouteIT` (BUG-012); `SmtpMailSender`, `InertMailSender`, `MailSendFailedException`, `MailSenderLoggingTest` (BUG-013); three platform-service POMs + `PackagedJarIT` (BUG-014); `OAuthStateServiceTest`, `OAuthIT` (BUG-016).
- Earlier the same day:

- `platform-observability`: `DatabaseErrorDetailPolicy` + `META-INF/spring.factories` + test (BUG-009); leak assertion in `SellerRegistrationIT`.
- `.../auth/service/SellerRegistrationService.java` (new) — create or upgrade, seller intent, session.
- `.../auth/service/AccountCreator.java` (new) — account creation shared with `RegistrationService.java`.
- `.../auth/api/RegistrationController.java`, `RegisterSellerRequest`, `RegisterSellerResponse`, `TrimmedStringDeserializer` — endpoint and bodies.
- `.../auth/domain/StoreSlug.java` (new), `User.java` (`upgradeToSeller`).
- Tests: `SellerRegistrationIT`, `StoreSlugTest` new; `AuthResponseContractIT`, `OpenApiContractIT` extended.
- `contracts/openapi/auth-service.yaml`, `contracts/fixtures/auth/register-seller-response.json`.
- Docs: `open-questions.md`, `EVENT_AND_SAGA_DESIGN.md`, `SERVICE_CATALOG.md`, `API_CONTRACT_STRATEGY.md`, `PHASE-P1.md`, and the `docs/agent/` registers.

## 4. Open decisions

- **Q-58 (confirm before P3):** auth-service assigns the store id and a provisional slug; store-service must honour the id and may change the slug. Other seller-registration defaults are listed there.
- **Q-59 (before deploying behind a proxy):** `TRUST_PROXY=true` supports exactly one proxy. **Q-60 (P13):** auth paths pass through the gateway without a rewrite.
- **Q-50 (decide again before the first protected endpoint outside auth-service):** for P1 the owner accepted that other services honour a revoked token until it expires, at most 15 minutes (TD-014).
- **Identity cutover (ADR-0023, TD-013):** the three legacy checks must pass before `GATEWAY_AUTH_ROUTE_ENABLED` is turned on for real users. The user migration has no task yet. G2 also compares against the legacy app, so P2 can be built without it but not closed.
- Unchanged, recorded in `open-questions.md`: Q-26, Q-44…Q-46, Q-48, Q-53, Q-55…Q-57.

## 5. Known broken / partial

- No open bugs.
- The auth route is off by default; do not turn it on in a shared environment before the legacy app accepts auth-service tokens and users are migrated. ISS-017: a second instance of a service cannot connect to the database.
- **ISS-015:** a registered seller has an account but no store until P3 builds the consumer, and P3 has no task for it yet.
- TD-012: contract errors are prose only.
- Gateway JWT pre-check is disabled by default; its tests use a stub decoder (the S047–S049 drills ran with it on and real tokens). Single signing key, no rotation overlap. `notification-service` is not in the dev compose file.

## 6. Do not touch

- `.kilo/` — untracked folder that no session of this agent created; leave it out of commits.
- Normative files: `spring-boot-microservices-migration.md` §19–§23, `ENGINEERING_STANDARDS.md`, applied Flyway migrations (forward-only).
- `main`/remote: no push or merge without the owner's explicit ask (ADR-0022).

## 7. Environment notes

- JDK: Temurin 21 — `JAVA_HOME=/c/Program Files/Eclipse Adoptium/jdk-21.0.13.10002-hotspot` (export before `mvnw` in Git Bash).
- Docker Desktop must be running before any `verify` (Testcontainers Postgres/RabbitMQ/Redis).
- The full reactor takes about 13 minutes: run it in the background with a log file.
- Re-export the contract after an API change: `OPENAPI_CONTRACT_EXPORT=true ./mvnw -pl services/auth-service -am verify -Dit.test=OpenApiContractIT -Dtest=NoSuchUnitTest -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true`, then review the diff.
- Seed accounts (spec §22.3, local fixtures only) exist only under the `dev` profile.
