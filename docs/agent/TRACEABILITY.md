# Traceability Matrix — Feature → Service → Phase → Test

> **Status:** ACTIVE (rows pending verification) · **Owner:** QA + Engineering · **Last reviewed:** P0 planning audit
> **Source:** spec §9 (81 features), §20 (endpoints), §19.3 (BRs), §22.2 (acceptance tests)
> **Rule:** a feature is complete only when its row is marked `DONE` with evidence (`DEFINITION_OF_DONE.md` L5). Until then the row is the project's promise, not a claim.

---

## 1. How to use this file

- The **Owner** column is the service that answers for the feature; a feature that needs composition (a BFF or two services) lists both, with the owning service first.
- **Phase** is the phase whose gate must show the feature working.
- **Acceptance** lists the §22.2 ids that prove it. `—` means the proof is a route/E2E assertion, not a numbered acceptance test.
- **Status** starts `NOT STARTED`. Only the agent that closed the phase may set `DONE`, and only with the command and result recorded in that phase's file.

Legend: `NOT STARTED` · `IN PROGRESS` · `DONE` · `WEB ONLY` (Angular, no backend change) · `DEFERRED` (with a `TECH_DEBT.md` id).

---

## 2. Authentication — 14 features → P1

The backend half of these rows is green since the P1 completion report. They stay `IN PROGRESS` until L5 is met: checked against the UI in staging and signed off by the product owner.

| # | Feature | Owner | Phase | Acceptance | Status |
|---:|---|---|---|---|---|
| 1 | Buyer Registration | auth | P1 | AUTH-1, AUTH-2, AUTH-3 | IN PROGRESS |
| 2 | Buyer Login | auth | P1 | AUTH-4, AUTH-5, AUTH-6 | IN PROGRESS |
| 3 | Buyer Logout | auth | P1 | AUTH-7 (family revoke) | IN PROGRESS |
| 4 | Buyer Forgot Password | auth + notification | P1 | AUTH-11 | IN PROGRESS |
| 5 | Buyer Reset Password | auth | P1 | AUTH-9, AUTH-11 | IN PROGRESS |
| 6 | Seller Registration | auth → store | P1 (role/session) · P3 (store row) | AUTH-12 | DONE: role and session (`SellerRegistrationIT` 8), store row (`SellerRegisteredConsumerIT` 8, S058) |
| 7 | Seller Login | auth | P1 | AUTH-6 | IN PROGRESS |
| 8 | Seller Logout | auth | P1 | AUTH-7 | IN PROGRESS |
| 9 | Seller Forgot Password | auth + notification | P1 | AUTH-11 | IN PROGRESS |
| 10 | Seller Reset Password | auth | P1 | AUTH-9 | IN PROGRESS |
| 11 | Admin Login | auth | P1 | AUTH-6, ADMIN-6 | IN PROGRESS: backend green (`LoginIT`, `AdminUserIT`) |
| 12 | Email Verification | auth + notification | P1 | AUTH-1, AUTH-10 | IN PROGRESS |
| 13 | Session and Token Management | auth | P1 | AUTH-7, AUTH-8, SEC-3 | IN PROGRESS |
| 14 | Role Based Access Control | gateway + all | P1 | SEC-4, ADMIN-6 | IN PROGRESS: auth-service green (`SecurityChainIT`, `AdminUserIT`, `AddressIT`); each later service adds its own |

OAuth (Google/Telegram) is a §20.1 identity flow, not a separate §9 feature row; it lands under P1-T15 and is proven by `OAuthIT`, `OAuthNotConfiguredIT` and `OAuthStateServiceTest`. Row 12's resend half (`POST /auth/resend-code`) was missing until P1-T16 (BUG-008) and is now proven by `ResendCodeIT`; verification keeps `EmailVerificationIT`. Row 12's notification half is now consumed: `notification-service` renders/sends/logs `verify-email` and `password-reset` (`EmailRequestedConsumerIT`, P1-T17/S041); rows 4/9 stay `IN PROGRESS` until the phase closes.

---

## 3. Buyer website — 24 features (15–38)

| # | Feature | Owner | Phase | Acceptance | Status |
|---:|---|---|---|---|---|
| 15 | Buyer Homepage | catalog + promotion + store (BFF compose) | P2 | CAT-1, PROMO-7 | NOT STARTED |
| 16 | Product Listing Page | catalog | P2 | CAT-1, CAT-2, CAT-10 | DONE: read side (`CatalogReadIT`, `CatalogResponseContractIT`, S056) |
| 17 | Product Search | catalog | P2 | CAT-3, CAT-4, SEC-1 | DONE: read side (`CatalogReadIT` golden searches, S056) |
| 18 | Product Filtering | catalog | P2 | CAT-7 | DONE: read side (`CatalogReadIT`, `ProductQueryTest`, S056) |
| 19 | Product Sorting | catalog | P2 | CAT-5, CAT-6 | DONE: read side (`CatalogReadIT`, `CatalogSearchServiceTest`, S056) |
| 20 | Category Browsing | catalog | P2 | — | DONE: read side (`CategoryTreeServiceTest`, `CatalogSeedIT`, S056) |
| 21 | Store Directory | store | P3 | STORE-1, STORE-2 | DONE (`StoreReadIT`, S058) |
| 22 | Store Detail Page | store + catalog | P3 | STORE-2 | DONE (`StoreReadIT`, `StorefrontIT`, `StoreResponseContractIT`, S058) |
| 23 | Product Detail Page | catalog (+ review, store) | P2 | CAT-8, CAT-9 | PARTIAL: catalog half done (`CatalogReadIT`, `CatalogResponseContractIT`, S056); store half done (S058); reviews await P8 |
| 24 | Wishlist Management | auth | P1 | — (per-user isolation test; Q-53 for the product summary) | PARTIAL: `WishlistIT` 8 green; §19.6 product summary awaits P2 |
| 25 | Add to Cart | cart + catalog | P4 | CART-2, CART-5 | DONE (S061) |
| 26 | Cart Management | cart | P4 | CART-4, CART-8 | DONE (S061) |
| 27 | Cart Summary Calculation | cart | P4 | CART-1, CART-2, CART-3, CART-7 | DONE (S061) |
| 28 | Checkout Shipping Details | order | P5 | ORD-1, ORD-3 | NOT STARTED |
| 29 | Checkout Payment Method | payment | P6 | PAY-1, PAY-2 | NOT STARTED |
| 30 | Place Order | order | P5 | ORD-1, ORD-2, ORD-4, ORD-13 | NOT STARTED |
| 31 | Order Confirmation Page | order | P5 | ORD-1 | NOT STARTED |
| 32 | My Orders | order | P5 | ORD-14 | NOT STARTED |
| 33 | Buyer Order Detail | order | P5 | ORD-11 | NOT STARTED |
| 34 | Order Cancellation | order | P5 | ORD-8, ORD-9, ORD-10 | NOT STARTED |
| 35 | Submit Product Review | review | P8 | REV-1, REV-2, REV-3, REV-4, REV-5, REV-6, REV-7 | NOT STARTED |
| 36 | Buyer Profile Management | auth (+ media) | P1 | — (unknown-field + ownership tests) | IN PROGRESS: backend green (`ProfileIT` 6) |
| 37 | Buyer Address Book | auth | P1 | — (max 20, one default, 404) | IN PROGRESS: backend green (`AddressIT` 8) |
| 38 | Buyer Change Password | auth | P1 | AUTH-9 | IN PROGRESS |

---

## 4. Seller system — 20 features (39–58)

| # | Feature | Owner | Phase | Acceptance | Status |
|---:|---|---|---|---|---|
| 39 | Become a Seller Landing Page | web only | — | — | WEB ONLY |
| 40 | Seller Onboarding Basic Information | store | P7 | STORE-3, STORE-8 | NOT STARTED |
| 41 | Subscription Plan Selection | payment | P6 | PAY-7, PAY-9 | NOT STARTED |
| 42 | Seller Subscription Payment | payment | P6 | PAY-8, PAY-10 | NOT STARTED |
| 43 | Seller Dashboard Overview | analytics + order + payout + catalog | P12 | ANA-4 (green S075: `AnalyticsFlowIT.theDashboardReadsTheLocalModel`, `.theDashboardIsCachedForThirtySeconds`) | IN PROGRESS (S075: `/api/seller/dashboard` + v1 from the analytics read model; `balance` degraded until payout-service has an internal balance route, Q-120) |
| 44 | View Products | catalog | P7 | — (seller scoping) | NOT STARTED |
| 45 | Add Product | catalog + media | P7 | STORE-5 | NOT STARTED |
| 46 | Edit Product | catalog | P7 | STORE-6 | NOT STARTED |
| 47 | Delete Product | catalog (+ order query) | P7 | STORE-7 | NOT STARTED |
| 48 | Stock Management | catalog | P7 | ORD-4, ORD-9 | NOT STARTED |
| 49 | View Store Orders | order | P5 | ORD-12 | NOT STARTED |
| 50 | Seller Order Detail | order | P5 | ORD-12 | NOT STARTED |
| 51 | Update Order Status | order | P5 | ORD-7, ORD-8 | NOT STARTED |
| 52 | Store Profile Management | store | P7 | STORE-8 | NOT STARTED |
| 53 | Store Information Settings | store | P7 | STORE-8 | NOT STARTED |
| 54 | Store Image Upload | media | P7 | MEDIA-* (upload matrix) | NOT STARTED |
| 55 | Sales Report | analytics | P12 | STORE-16, ANA-4 (green S075: `AnalyticsFlowIT.legacyAnalyticsShowOnlyTheStore`, `.anotherSellersStoreIsNotFound`, `.theV1AnalyticsTakeADateRange`; facts ANA-1/2/3 `.orderBecomesOneFactPerLine`, `.replaysAddNothing`, `.refundUpdatesFactsAndRollups`) | DONE (S075; legacy `period` route and v1 `from`/`to`, Q-119) |
| 56 | Payout History | payout | P9 | STORE-15, PAYOUT-10 | NOT STARTED (S083: `GET /api/sellers/my-stores/{id}/finance` has no service, ISS-027) |
| 57 | Seller Review Management | review | P8 | REV-8 | NOT STARTED |
| 58 | Seller Account Settings | auth + payout | P1 · P9 | PAYOUT-11 | NOT STARTED |

---

## 5. Admin system — 11 features (59–69)

| # | Feature | Owner | Phase | Acceptance | Status |
|---:|---|---|---|---|---|
| 59 | Admin Dashboard Overview | admin + analytics | P12 | ANA-5 (green S075: `AnalyticsFlowIT.adminOverviewMatchesTheTables`) | IN PROGRESS (S075: analytics `GET /api/v1/admin/analytics` built; admin-service BFF not started) |
| 60 | User Management | auth | P1 | ADMIN-1 (audit row: `AdminUserIT` asserts `admin.action.performed.v1` in the suspension's transaction; `AdminAuditIT` stores it, S078) | DONE (S078; audit row via the owner's outbox, Q-124) |
| 61 | Seller Management | store + analytics | P12 | ADMIN-2 | NOT STARTED |
| 62 | Seller Approval | store | P7 | ADMIN-2, ADMIN-3 | NOT STARTED |
| 63 | Admin Product Management | catalog | P7 | ADMIN-4 | NOT STARTED |
| 64 | Category Management | catalog | P7 | STORE-10, STORE-11 | NOT STARTED |
| 65 | Order Monitoring | order | P5 | — (read-only, cross-store) | NOT STARTED |
| 66 | Platform Reports | analytics | P12 | ANA-6 (green S075: `AnalyticsFlowIT.reportRequestsAreValidated`, `.aJsonReportIsAnsweredAtOnce`, `.aCsvExportIsAJobWithASignedDownload`) | DONE (S075; JSON and CSV, no XLSX, files in `report_files` behind signed links, Q-121) |
| 67 | Dispute Handling | support | P12 | SUPPORT-1, SUPPORT-2, SUPPORT-3, SUPPORT-4 (green S073: `SupportFlowIT`, `SupportStatusPolicyTest`) | IN PROGRESS (cases built; dispute saga waits for an endpoint, Q-10) |
| 68 | Payout Approval | payout | P9 | PAYOUT-8, PAYOUT-9, PAYOUT-12 | NOT STARTED |
| 69 | System Settings | admin (+ config) | P12 | ADMIN-5 (payout re-settling, P9 `PayoutFlowIT`), ADMIN-7 (S078: `PayoutFlowIT.settingsThroughAdminService`, `InternalAdminPaymentIT.planPrices…`, `AdminFlowIT` settings tests, `AdminAuditIT`) | DONE (S078; payout settings + plan prices, no delivery fee or feature flags, Q-125) |

---

## 6. Shared system — 12 features (70–81)

| # | Feature | Owner | Phase | Acceptance | Status |
|---:|---|---|---|---|---|
| 70 | Global Navigation and Header | web only | — | — | WEB ONLY |
| 71 | Global Footer | web only | — | — | WEB ONLY |
| 72 | Responsive Layout | web only | — | — | WEB ONLY |
| 73 | Email Notification Service | notification | P1 (templates) · P12 (full) | NOTIF-4 (green S074: `NotificationFlowIT.emailFailureIsIsolatedAndRetried`, `.anEmailThatKeepsFailingIsGivenUpAfterFiveAttempts`) | IN PROGRESS (all 14 templates seeded and sent from events; preferences S079, Q-115, green `NotificationFlowIT.turnedOffChannelsAreSkipped`, `.criticalEmailIgnoresPreferences`; Mailpit evidence for G5 not yet taken) |
| 74 | In App Notifications | notification | P12 | NOTIF-1, NOTIF-2, NOTIF-3 (green S074: `NotificationFlowIT.orderPlacedNotifiesTheBuyer`, `.duplicateEventNotifiesOnce`, `.markReadIsIdempotentAndPrivate`; SSE resume `.streamDeliversAndResumesWithoutDuplicates`) | DONE (S074; list, read, read-all, SSE, seller feed) |
| 75 | Image Upload Service | media | P7 | upload matrix (MIME, size, dimensions) | NOT STARTED |
| 76 | Payment Gateway Integration | payment | P6 | PAY-1, PAY-3, PAY-4, PAY-5, PAY-6 | NOT STARTED |
| 77 | Input Validation and Error Handling | gateway + all | P0 (framework) · every phase (use) | SEC-1, ADR-0019 fixtures | NOT STARTED |
| 78 | API Documentation with Swagger | all + gateway | P0 | — (non-production only) | PARTIAL: auth-service exports `contracts/openapi/auth-service.yaml` (`OpenApiContractIT`); other services and gateway aggregation pending |
| 79 | Logging and Monitoring | all | P0 (baseline) · every phase | redaction test, G0 trace | NOT STARTED |
| 80 | Security Hardening | gateway + all | P0 · P1 | SEC-1, SEC-2, SEC-3, SEC-4 | PARTIAL: gateway global limit (P0) + auth-service credential limits with `Retry-After` (`RateLimitIT` 4, `RateLimiterTest` 5, S040); remaining hardening items land with their services |
| 81 | Multi Language Support | web + catalog + store | P2 · P3 | — (`Accept-Language`) | NOT STARTED |

---

## 7. Roll-up

| System | Features | Phases | Not started |
|---|---:|---|---:|
| Authentication | 14 | P1 | 0 |
| Buyer website | 24 | P1–P8 | 12 |
| Seller system | 20 | P1–P12 | 19 |
| Admin system | 11 | P1–P12 | 10 |
| Shared system | 12 | P0–P12 | 7 |
| **Total** | **81** | | **48** |

A feature shared across phases is credited to the **later** phase for the purpose of completion, and to the earlier phase for the purpose of its first working slice.

---

## 8. Maintenance rules

1. The row is updated in the same change that completes the feature — never in a later "bookkeeping" session.
2. Row changes to `DONE` require the phase file's gate evidence.
3. A feature that cannot be completed is set `DEFERRED` **with** a `TECH_DEBT.md` id; a silent blank is a false report.
4. New features do not exist (A-1). If §9 gains a row, this table gains a row in the same change.

---

*Every feature ends in exactly one row. A feature with no row is a feature nobody owns.*
