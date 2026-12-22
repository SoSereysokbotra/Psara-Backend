# Technical Debt Register

> **Status:** LIVE · **Owner:** current agent · **Rule:** accepted debt is recorded with an owner and a **repayment phase**. Debt that nobody owns is a defect wearing a disguise.

---

## 1. Entry format

| Field | Meaning |
|---|---|
| **ID** | `TD-nnn` |
| **Type** | `SHORTCUT`, `DEFERRED-FEATURE`, `DEFERRED-QUALITY`, `PLATFORM` |
| **Why accepted** | the constraint that forced it (scope, phase order, external dependency) |
| **Repayment phase** | the phase by which it must be gone, or `NEVER` with a reason |
| **Trigger** | the signal that makes repayment urgent |

`NEVER` is legitimate only for a decision that is genuinely out of scope (for example multi-currency). Everything else needs a phase.

---

## 2. Register

| ID | Type | Debt | Why accepted | Repayment phase | Trigger |
|---|---|---|---|---|---|
| TD-001 | DEFERRED-QUALITY | `TRACEABILITY.md` rows are mapped by service and phase but not yet verified feature-by-feature against a running system. | No code exists; a "verified" row would be a false claim. | Rows are completed as each phase closes (L5 in `DEFINITION_OF_DONE.md`). | Any phase gate. |
| TD-002 | DEFERRED-QUALITY | Runbook content starts as a template (symptom → dashboards → first checks → decision tree → escalation) for eight runbooks; only the structure is reviewable at P0. | No incidents, dashboards or alerts exist yet to write real steps against. | Filled and exercised in the phase that introduces each service; exercised end-to-end at G5. | First paging alert or G5, whichever is earlier. |
| TD-003 | SHORTCUT | Consumer-driven contract testing is deferred (OpenAPI diff + golden fixtures only) until the `order → catalog/cart/payment` pairs stabilise. | Pact broker infrastructure and provider verification are not justified before those contracts exist. | P6 (Q-01). | A breaking change reaching staging undetected, or P6. |
| TD-004 | DEFERRED-FEATURE | Discount `usage_count` never increments; cart/checkout do not redeem discount codes. | Redemption is a new rule set (stacking, proration, refund handling) and needs its own BRs and ADR. | Post-v1, or a new phase (Q-08). | Product asks for redemption. |
| TD-005 | DEFERRED-FEATURE | POS is online-only; no local queue or conflict resolution. | D15 — an offline POS needs its own design. | Post-v1 (Q-03). | A pilot store reports connectivity loss during trading hours. |
| TD-006 | SHORTCUT | `POST /promotions/slides/:id/pay` keeps the legacy "mark paid without charging" behaviour on the legacy path. | Client compatibility; the production flow settles through payment-service (BR-47). | P10 must ship the settled path; the legacy shortcut is sunset with the path (ADR-0003). | Any slide marked paid without a `payment.succeeded` reference in production. |
| TD-007 | PLATFORM | `inventory_reservations` and `order_sagas` tables are optional in v1; the recovery job may rely on outbox replay alone. | Spec §21.9 marks them optional; the orderId-keyed recovery path covers the failure. | P5, if the chaos test shows the replay path is insufficient. | A reservation leak found outside the recovery window. |
| TD-008 | PLATFORM | `share-service` renders noindex preview pages only; no rich social metadata pipeline. | Out of the §20 scope beyond the two preview endpoints. | Post-v1. | Marketing asks for OG image generation. |
| TD-009 | PLATFORM | [P0-T12 implemented] `platform-security` disables synchronizer-token CSRF; cookie-authenticated mutations now require matching `Origin`/`Referer` and request origin at the gateway. SameSite remains defense in depth. | Repaid by `GatewaySecurityHeadersFilter`; keep the regression test and revalidate with P1 cookie mutations. | Recheck during P1 auth endpoint work. | Any P1 state-changing endpoint reachable with only the `khmercraft_access` cookie. |
| TD-010 | DEFERRED-QUALITY | **[REPAID in P1, S050]** No AsyncAPI document or JSON Schema existed for the Appendix A envelope and the event payloads. | P0 published no business event; a schema with no producer would have been untested. | P1 — repaid: `contracts/asyncapi/khmercraft-events.yaml` covers the envelope and all 7 events published today; producer, consumer and document tests hold the code to it (`EVENT_AND_SAGA_DESIGN.md` §13). | Keep: every new event adds its schema and tests. |
| TD-011 | PLATFORM | The reference image ships two `CRITICAL` Spring Framework advisories, `CVE-2026-47884` (`XsltView` path limitation) and `CVE-2026-47890` (SSE stream corruption), waived under ADR-0021 until 2027-06-30. | Both affect `spring-webmvc` `>= 6.2.0, <= 6.2.19` with no `first_patched_version` on the 6.2 line (Q-37a); the only fix is Spring Framework 7.0.9 / Boot 4.2, and Q-37 mandates Boot 3.5.x. The affected features are absent from the codebase today. | P13, before G6: adopt Spring Boot 4.x through its own ADR and delete the waiver entries in the same change. | Any `XsltView`, `SseEmitter`, `text/event-stream` or view-resolver usage reaching a service; a Boot 3.5 patch shipping these fixes; or the 2027-06-30 waiver expiry, whichever is first. |
| TD-012 | DEFERRED-QUALITY | **[Error responses REPAID in P2, S056: `ErrorResponseDocumentation` in `platform-security`, applied to auth-service and catalog-service. Still open: `@NotBlank` fields are not `required` in the export. Listing them is nine major changes for the CI contract diff, although the server already rejects a blank value, so it needs an ADR and the `breaking-api` route; next repayment phase P13]** `contracts/openapi/auth-service.yaml` documents error codes only as prose in each operation's description: no `4xx`/`5xx` response objects or error-envelope schema, and string fields validated with `@NotBlank` are not listed as `required`. CI's Redocly lint passes with 86 warnings, 72 of them `operation-4xx-response`. `API_CONTRACT_STRATEGY.md` §8 asks for error codes with examples. | Found while closing P1-T20. The runtime envelopes are pinned by `contracts/fixtures/auth/error-*.json`; the machine-readable form should be one shared platform helper driven by `ErrorCode`, not 69 hand-written blocks in one service. | P2 — build the helper with catalog-service, the second exporter, and apply it to auth-service in the same change. | A generated client needs typed errors, or a second service exports a contract. |
| TD-013 | DEFERRED-QUALITY | Three G1 checks have not run: the legacy app accepts auth-service tokens, login replay for 100% of migrated users, login p95 against the legacy baseline. The user migration they depend on has no task yet. | The legacy application and its data are not in this repository (S056: the application is in `D:\khmer-craft-share`, so the token check and the baseline can now be run with demo data); the owner accepted the deferral on 2026-12-15 (ADR-0023). | Before `GATEWAY_AUTH_ROUTE_ENABLED` is turned on where real or migrated users exist; G6 at the latest. | The legacy application or a user export becomes available, or anyone plans to turn the switch on. |
| TD-014 | DEFERRED-QUALITY | Outside auth-service nothing checks `token_version` or the logout denylist, so a revoked token is accepted there for up to 15 minutes (§8.1 asks for the check). | Owner confirmed on 2026-12-16 (Q-50) that P4 cart writes may use the already accepted 15-minute token lifetime; on 2026-12-17 (S065) owner accepted the same window behind off-by-default gateway switches (`GATEWAY_STORE_ROUTE_ENABLED`, `GATEWAY_CART_ROUTE_ENABLED`) for local/dev website integration. | Before production routing of cart writes or store owner reads; design a shared live revocation source before then. | Any cart write or protected store-owner read is routed to production. *(S056: catalog admin reads have the same bounded exposure.)* *(S058: store owner reads also have this exposure.)* *(S083: since P13-T1 every service has a switch and a switch moves writes with reads, so each switched-on service carries the same window.)* |
| TD-015 | DEFERRED-QUALITY | `CatalogShadowHarness`, `StoreShadowHarness` and the two `ShadowCorpus` classes have no automated test; only the comparators have. | They need a legacy API, which CI does not have. They were proven by the S056 (catalog) and S058 (store) runs, including one that had to fail. | P13, with the parity rehearsal. | The harness is changed, or reused by another service. |
| TD-016 | DEFERRED-QUALITY | `PHASE-P3.md` §5 asks for a test of the order of `store_hours`. The table exists, but no endpoint of §20 returns it and nothing writes it. | There is nothing to order yet. | P7, with the store profile write path. | The first endpoint that returns opening hours. |
| TD-017 | SHORTCUT | promotion-service keeps the legacy no-charge slide payment as `SLIDE_PAYMENT_MODE=LEGACY_NO_CHARGE`: `POST /api/promotions/slides/{id}/pay` then marks the slide paid without charging (BR-47, Q-09). The default is `PAYWAY`, and the service logs a warning at startup in legacy mode. | Q-09 keeps the legacy path for client compatibility in non-production environments. **Never set it in production**: it gives paid homepage placement away. | P13 (remove the mode at legacy decommission) | Any production config that sets `SLIDE_PAYMENT_MODE`, or the legacy client no longer being used. |

---

## 3. Review cadence

- **Every phase gate:** each `TD` whose repayment phase is the phase being closed must be closed or re-owned with a written reason.
- **Every release:** the list is read aloud in the release review; unpaid debt in a money path blocks the release.

---

*A debt register that only grows is a wish list. One that shrinks at each gate is engineering.*
