# KhmerCraft → Java Spring Boot Microservices Migration Blueprint

> **Purpose:** Clone the existing KhmerCraft marketplace into a Java 21 / Spring Boot microservice architecture without losing a feature or silently breaking the Angular client.
>
> **Source system:** Express 5 + TypeScript + MongoDB/Mongoose API (`apps/api`, ~15 modules, 28 Mongoose models) and an Angular 21 SPA (`apps/web`).
>
> **Document status:** Build specification. Sections 1–18 describe the system and the plan; **§19–§23 are normative and self-sufficient** — an agent that has never seen this repository can implement the target from them alone. It covers every feature in `docs/features/khmer-craft-features.csv` (81 features) and every route currently exposed by the API.
>
> **Audited revision:** `2f4623e` — “KhmerCraft: marketplace, seller portal, admin and API”.

---

## Table of Contents

1. [Executive summary](#1-executive-summary)
2. [Current system audit](#2-current-system-audit)
3. [Target architecture](#3-target-architecture)
4. [Technology stack and standards](#4-technology-stack-and-standards)
5. [Service-by-service design](#5-service-by-service-design)
6. [Data model and schema design](#6-data-model-and-schema-design)
7. [API design and compatibility](#7-api-design-and-compatibility)
8. [Security architecture](#8-security-architecture)
9. [Feature coverage matrix — all 81 features](#9-feature-coverage-matrix--all-81-features)
10. [Migration roadmap](#10-migration-roadmap)
11. [Project structure and code conventions](#11-project-structure-and-code-conventions)
12. [Testing strategy](#12-testing-strategy)
13. [Observability and operations](#13-observability-and-operations)
14. [DevOps and deployment](#14-devops-and-deployment)
15. [Risks, assumptions, and mitigations](#15-risks-assumptions-and-mitigations)
16. [Effort estimate and team plan](#16-effort-estimate-and-team-plan)
17. [Definition of done](#17-definition-of-done)
18. [Appendices](#18-appendices)
19. [Build specification (normative)](#19-build-specification-normative)
20. [Endpoint contract catalog](#20-endpoint-contract-catalog)
21. [DDL addendum](#21-ddl-addendum)
22. [Build order, acceptance tests and seed data](#22-build-order-acceptance-tests-and-seed-data)
23. [Agent operating instructions](#23-agent-operating-instructions)

---

## 1. Executive summary

### 1.1 What exists today

KhmerCraft is a **multi-vendor marketplace for Cambodian stores** with three user-facing surfaces:

| Surface | Origin / route | Main capabilities |
|---|---|---|
| Marketplace | `/` | Home, product listing/search, categories, stores, cart, wishlist, checkout, ABA PayWay, buyer orders/profile |
| Seller portal | `seller.localhost` (local) / separate origin (deployed) | Landing, pricing, onboarding, dashboard, products, orders, store profile, POS, promotions, payouts, analytics |
| Admin | `/admin` | Dashboard, buyers, sellers, stores, products, categories, reviews, payments, payouts, promotions, subscriptions, reports, complaints, activity logs, settings |

The backend is a **single Express process** with MongoDB. It is well structured internally (`modules/<name>/{routes,controller,service,validation}`) but has no service boundaries, no message broker, no service discovery, and no independent deployability.

### 1.2 What the target must be

A set of independently deployable Spring Boot services behind a single Spring Cloud Gateway, each owning its data and publishing domain events. The Angular client should keep working through the gateway during the migration (strangler-fig), then optionally move to a versioned API.

### 1.3 Recommended approach

1. **Do not do a big-bang rewrite.** Put a gateway in front of the existing API first, then extract one bounded context at a time.
2. **Start with six deployable services**, not fifteen. The full target is documented, but the first release should be: `auth`, `store`, `catalog`, `cart`, `order`, `payment`, plus `notification` and the platform services. Add POS, payouts, promotions, reviews, support, media, and analytics in later phases.
3. **Preserve the API contract** at the gateway for the Angular app. Introduce `/api/v1` internally and as an alias, then retire legacy paths only after the frontend is updated.
4. **Use PostgreSQL per service** (recommended baseline) for transactional domains, with OpenSearch for catalog search and S3/MinIO for media. This removes the base64-image and cross-document consistency problems in the current design. A MongoDB-per-service alternative is documented in §4.2 for teams that want zero data migration.
5. **Make invariants explicit and test them.** The current backend relies on several non-obvious rules (DB-priced orders, atomic stock reservation, 404-not-403 for cross-tenant access, refresh-token reuse detection, payout double-pay prevention). These become distributed-system rules and must be encoded in the new services, not lost in translation.

### 1.4 Document conventions

- **Legacy** = current Express/MongoDB implementation.
- **Target** = Spring Boot microservice implementation.
- **Phase** numbers refer to §10.
- Currency is USD unless stated otherwise; the current PayWay merchant only accepts USD.
- IDs in examples are UUIDs; legacy Mongo ObjectIds are retained in a `legacy_id` column during migration.

---

## 2. Current system audit

### 2.1 Repository layout

```text
khmer-craft-share/
├── apps/
│   ├── api/                    Express 5 + Mongoose 9 + TypeScript
│   │   ├── models/             28 Mongoose schemas
│   │   ├── src/
│   │   │   ├── app.ts          createApp(): middleware + route mounting
│   │   │   ├── index.ts        env -> assertEnv -> dbConnect -> listen
│   │   │   ├── config/env.ts   all environment access
│   │   │   ├── middleware/     authenticate, authorize, validate, security, error-handler
│   │   │   ├── modules/        auth, catalog, cart, orders, payments, payouts,
│   │   │   │                   promotions, reviews, sellers, store-categories,
│   │   │   │                   store-collections, subscriptions, warehouses,
│   │   │   │                   admin, share
│   │   │   ├── utils/          email, image, jwt, khqr, password, slugify
│   │   │   └── docs/openapi.ts hand-maintained OpenAPI document
│   │   ├── scripts/            seed, migrate, admin creation, demo data
│   │   └── tests/              Vitest integration/security suites
│   └── web/                    Angular 21 SPA (marketplace + seller + admin)
├── gateway/                    Nginx reverse proxy
├── docs/                       architecture, features, deployment
├── docker-compose.yml          gateway + web + api + MongoDB
├── render.yaml                 Render blueprint (3 services)
└── vercel.json
```

### 2.2 Current runtime topology

```text
Browser
   │  http(s)
   ▼
Nginx gateway :80
   ├── /api/*  ──────────────► Express API :3001  ──► MongoDB :27017
   └── /*      ──────────────► Angular static :80
```

- One API process serves every domain.
- One MongoDB database holds all collections.
- Authentication is a JWT in an httpOnly cookie (`khmercraft_access`) plus a rotating refresh cookie (`khmercraft_refresh`).
- Images are stored as **base64 data URIs inside MongoDB documents** and resized with Jimp. This is the biggest performance problem in the current app (`/api/products` can return ~3.9 MB).
- Rate limiting is in-process (`express-rate-limit`), not shared across instances.
- There is no broker, no outbox, no idempotency key, and no distributed transaction.

### 2.3 Backend module inventory

| Module | Responsibility | Key models | Current route prefix |
|---|---|---|---|
| `auth` | Buyer/seller registration, login, logout, refresh rotation, password reset/change, email verification, Google/Telegram OAuth, `/me` | User, RefreshToken, PasswordResetToken, EmailVerificationCode | `/auth`, `/api/auth` |
| `catalog` | Product list/detail/search/filter/sort, seller product CRUD, image endpoint, taxonomy | Product | `/api/products` |
| `taxonomy` | Marketplace category tree and seller directory | Product, Store | `/api/categories`, `/api/sellers` |
| `cart` | One server cart per user, add/update/remove/clear, summary calculation | Cart, Product | `/api/cart` |
| `orders` | Checkout, stock reservation, buyer/seller order lists, status lifecycle | Order, Product, Cart | `/api/orders` |
| `payments` | ABA PayWay checkout, status polling, webhook callback | Order, PayWay gateway | `/api/payments` |
| `subscriptions` | Seller plans (Starter/Standard/Premium), plan checkout, renewal, payment history | Store, SubscriptionPayment | `/api/subscriptions` |
| `reviews` | Verified-purchase reviews, product review list, rating aggregates | Review, Order, Product, Store | `/api/reviews`, `/api/products/:id/reviews` |
| `sellers` | Store directory/detail, onboarding, store profile, applications, seller orders/reviews, customers, POS, promotions, support, finance, notifications, analytics, KHQR | Store, SellerApplication, Review, Order, POS models, Promotion, SupportCase | `/api/sellers` |
| `store-categories` | Seller-owned category tree (separate from marketplace taxonomy) | StoreCategory | `/api/store-categories` |
| `store-collections` | Seller-curated product collections | StoreCollection | `/api/store-collections` |
| `warehouses` | Physical stock locations per store | Warehouse | `/api/warehouses` |
| `promotions` | Homepage hero/brand-ad slides, campaigns, seller applications, admin review | PromotionCampaign, PromotionSlide | `/api/promotions` |
| `payouts` | Seller payout accounts, commission settings, payout creation/approval/marking paid | PayoutAccount, SellerPayout, PlatformSetting, Order, Store | `/api/payouts` |
| `admin` | Platform overview, seller list, subscription payments, user suspension | User, Store, Order, SubscriptionPayment | `/api/admin` |
| `share` | Public server-rendered Open Graph preview pages | Product, Store | `/api/share` |

### 2.4 Data model inventory

| Model | Collection | Key fields | Target owner |
|---|---|---|---|
| `User` | `users` | name, email, password_hash, phone, telegram_id, role, status, email_verified, token_version, failed_login_attempts, locked_until | auth-service |
| `RefreshToken` | `refreshtokens` | user_id, token_hash, expires_at | auth-service |
| `PasswordResetToken` | `passwordresettokens` | user_id, token_hash, expires_at, used_at | auth-service |
| `EmailVerificationCode` | `emailverificationcodes` | user_id, code_hash, expires_at, attempts | auth-service |
| `Store` | `sellers` | userId, storeName, slug, description, appearance, theme, featuredProductIds, avatar/cover, plan, planExpiresAt, paymentMethod, onboardingStatus, location, phone, verificationStatus, category, posKhqr, rating, reviewCount | store-service |
| `SellerApplication` | `sellerapplications` | userId, name, phone, province, primaryCategory, status, reviewedBy/At, rejectionReason, adminNotes | store-service |
| `StoreCategory` | `storecategories` | storeId, name, slug, description, imageUrl, visible, sortOrder, embedded subcategories | store-service |
| `StoreCollection` | `storecollections` | storeId, name, slug, description, coverImage, productIds, visible, sortOrder | store-service |
| `Warehouse` | `warehouses` | storeId, name, type, province/district/commune, addressLine, notes, contact, openingHours, isDefault, isActive | store-service |
| `Product` | `products` | name, slug, description, price, compareAtPrice, category/subcategory, storeCategoryId/subcategoryId, sellerId/sellerUserId, sellerName, storeName, location, image/images/variants/thumbnail, rating/reviewCount, stock, warehouseId, soldCount, status | catalog-service |
| `Cart` | `carts` | userId (unique), items[{productId, quantity}] | cart-service |
| `Order` | `orders` | orderNumber, buyerId/name/phone, items snapshot, deliveryInfo, paymentMethod/Status/TranId, orderStatus, subtotal/deliveryFee/total, channel, POS fields, discount/tax, void/refund, statusHistory | order-service |
| `SubscriptionPayment` | `subscriptionpayments` | storeId, userId, plan, amount, currency, status, tranId, periodStart/End, paidAt | payment-service |
| `PayoutAccount` | `payoutaccounts` | storeId (unique), userId, method, bankName, accountName/Number, phone, khqrImage, status, verification fields | payout-service |
| `SellerPayout` | `sellerpayouts` | payoutNumber, storeId/name, userId, amount, currency, commissionRate, grossSales, commissionTotal, lines[], orderIds[], account snapshot, status, reference/proof, paidAt/By, cancel fields | payout-service |
| `PlatformSetting` | `platformsettings` | key ('platform'), commissionRate, payoutSchedule/Weekday, holdDays, minimumPayout, updatedBy | payout-service (or admin settings) |
| `Discount` | `discounts` | storeId, sellerUserId, name, code, type, value, appliesTo, productIds, dates, status, usageCount | promotion-service |
| `PromotionCampaign` | `promotioncampaigns` | title, theme, kicker, description, bannerImage, dates, isFree, freeDays, dailyRate, status | promotion-service |
| `PromotionSlide` | `promotionslides` | isHouse, placement, sortOrder, store/seller, campaign, theme/badge/title/subtitle/image, target, dates/days/pricing/payment, status, review fields | promotion-service |
| `Review` | `reviews` | buyerId/name, sellerId, productId/name, orderId, orderItemProductId, rating, comment, images, verifiedPurchase, moderationStatus, sellerResponse, isFlagged | review-service |
| `PosRegister` | `posregisters` | storeId, name, registerNumber, location, status, currentShiftId/cashierId, settings | pos-service |
| `PosShift` | `posshifts` | storeId, sellerUserId, registerId/Name, cashier, status, opened/closed, cash/khqr/total sales, cash in/out, refunds/returns/voids, expected/actual cash, variance, movements, orderIds | pos-service |
| `PosRefund` | `posrefunds` | storeId, orderId/Number, refundNumber, register/shift, cashier, items, total, reason, method, status | pos-service |
| `SupportCase` | `supportcases` | storeId, sellerUserId, caseNumber, subject, category, description, priority, status, messages[] | support-service |

> **Note:** `Discount` **is** exposed, through the seller-scoped store-promotion endpoints (`GET/POST/DELETE /api/sellers/my-stores/:storeId/promotions`, §20.9). The cart and checkout do not apply discount codes in v1, so `usageCount` never increments; that is a documented gap, not an invitation to invent pricing. Do not merge `Discount` with advertising `Promotion`: discounts are checkout price rules, promotions are homepage advertising.

### 2.5 Complete API inventory

All paths are as mounted in `apps/api/src/app.ts`. `Auth` is mounted **twice**: `/auth` and `/api/auth`.

#### Auth

| Method | Path | Access | Target service |
|---|---|---|---|
| POST | `/auth/register` | public | auth-service |
| POST | `/auth/register-seller` | public | auth-service + store-service |
| GET | `/auth/google` | public | auth-service |
| GET | `/auth/google/callback` | public | auth-service |
| GET | `/auth/telegram` | public | auth-service |
| GET | `/auth/telegram/callback` | public | auth-service |
| POST | `/auth/verify-email` | public | auth-service |
| POST | `/auth/resend-code` | public | auth-service |
| POST | `/auth/login` | public | auth-service |
| POST | `/auth/refresh` | public (refresh cookie) | auth-service |
| POST | `/auth/logout` | public | auth-service |
| POST | `/auth/forgot-password` | public | auth-service + notification |
| POST | `/auth/reset-password` | public | auth-service |
| PATCH | `/auth/change-password` | BUYER, SELLER | auth-service |
| GET | `/auth/me` | authenticated | auth-service |

#### Catalog and taxonomy

| Method | Path | Access | Target service |
|---|---|---|---|
| GET | `/api/products` | public | catalog-service |
| GET | `/api/products/mine` | SELLER, ADMIN | catalog-service |
| GET | `/api/products/:id/image` | public | catalog-service |
| GET | `/api/products/:id` | public | catalog-service |
| GET | `/api/products/:id/reviews` | public | review-service (via gateway/BFF) |
| POST | `/api/products` | SELLER, ADMIN | catalog-service |
| PATCH | `/api/products/:id` | SELLER, ADMIN | catalog-service |
| DELETE | `/api/products/:id` | SELLER, ADMIN | catalog-service |
| GET | `/api/categories` | public | catalog-service |
| GET | `/api/sellers` | public | store-service |

#### Cart

| Method | Path | Access | Target service |
|---|---|---|---|
| GET | `/api/cart` | authenticated | cart-service |
| POST | `/api/cart/items` | authenticated | cart-service |
| PATCH | `/api/cart/items/:itemId` | authenticated | cart-service |
| DELETE | `/api/cart/items/:itemId` | authenticated | cart-service |
| DELETE | `/api/cart/clear` | authenticated | cart-service |

#### Orders

| Method | Path | Access | Target service |
|---|---|---|---|
| POST | `/api/orders` | authenticated | order-service |
| GET | `/api/orders/my-orders` | authenticated | order-service |
| GET | `/api/orders/seller` | SELLER, ADMIN | order-service |
| GET | `/api/orders/:id` | authenticated (owner) | order-service |
| PATCH | `/api/orders/:id/status` | buyer/seller/admin per lifecycle | order-service |

#### Payments and subscriptions

| Method | Path | Access | Target service |
|---|---|---|---|
| POST | `/api/payments/aba-payway/checkout` | authenticated | payment-service |
| GET | `/api/payments/aba-payway/status/:orderId` | authenticated | payment-service |
| POST | `/api/payments/aba-payway/callback` | public webhook | payment-service |
| POST | `/api/subscriptions/checkout` | authenticated | payment-service |
| POST | `/api/subscriptions/upgrade` | authenticated | payment-service |
| GET | `/api/subscriptions/payments/:paymentId/status` | authenticated | payment-service |
| POST | `/api/subscriptions/payments/:paymentId/simulate` | dev only | payment-service (profile-gated) |
| GET | `/api/subscriptions/:storeId` | authenticated (owner) | payment-service + store-service |
| GET | `/api/subscriptions/:storeId/payments` | authenticated (owner) | payment-service |

#### Reviews

| Method | Path | Access | Target service |
|---|---|---|---|
| POST | `/api/reviews` | authenticated | review-service |

#### Sellers, stores, POS, promotions, support

| Method | Path | Access | Target service |
|---|---|---|---|
| GET | `/api/sellers/stores` | public | store-service |
| GET | `/api/sellers/stores/:storeId` | public | store-service |
| GET | `/api/sellers/my-stores` | authenticated | store-service |
| POST | `/api/sellers/my-stores` | authenticated | store-service |
| GET | `/api/sellers/my-stores/:storeId` | authenticated (owner) | store-service |
| PUT | `/api/sellers/my-stores/:storeId/profile` | authenticated (owner) | store-service |
| GET | `/api/sellers/my-stores/:storeId/orders` | authenticated (owner) | order-service |
| GET | `/api/sellers/my-stores/:storeId/reviews` | authenticated (owner) | review-service |
| POST | `/api/sellers/my-stores/:storeId/reviews/:reviewId/reply` | authenticated (owner) | review-service |
| POST | `/api/sellers/my-stores/:storeId/reviews/:reviewId/flag` | authenticated (owner) | review-service |
| GET | `/api/sellers/my-stores/:storeId/customers` | authenticated (owner) | order-service |
| GET | `/api/sellers/my-stores/:storeId/customers/:customerId` | authenticated (owner) | order-service |
| GET | `/api/sellers/my-stores/:storeId/pos/registers` | authenticated (owner) | pos-service |
| POST | `/api/sellers/my-stores/:storeId/pos/registers` | authenticated (owner) | pos-service |
| PATCH | `/api/sellers/my-stores/:storeId/pos/registers/:registerId` | authenticated (owner) | pos-service |
| GET | `/api/sellers/my-stores/:storeId/pos/shift` | authenticated (owner) | pos-service |
| POST | `/api/sellers/my-stores/:storeId/pos/shift/open` | authenticated (owner) | pos-service |
| POST | `/api/sellers/my-stores/:storeId/pos/shift/close` | authenticated (owner) | pos-service |
| POST | `/api/sellers/my-stores/:storeId/pos/shift/cash-movement` | authenticated (owner) | pos-service |
| GET | `/api/sellers/my-stores/:storeId/pos/shifts` | authenticated (owner) | pos-service |
| POST | `/api/sellers/my-stores/:storeId/pos/orders` | authenticated (owner) | pos-service |
| GET | `/api/sellers/my-stores/:storeId/pos/orders` | authenticated (owner) | pos-service |
| POST | `/api/sellers/my-stores/:storeId/pos/orders/:orderId/refund` | authenticated (owner) | pos-service |
| POST | `/api/sellers/my-stores/:storeId/pos/orders/:orderId/void` | authenticated (owner) | pos-service |
| GET | `/api/sellers/my-stores/:storeId/pos/refunds` | authenticated (owner) | pos-service |
| GET | `/api/sellers/my-stores/:storeId/pos/reports` | authenticated (owner) | pos-service |
| GET | `/api/sellers/my-stores/:storeId/pos/khqr/settings` | authenticated (owner) | pos-service |
| PUT | `/api/sellers/my-stores/:storeId/pos/khqr/settings` | authenticated (owner) | pos-service |
| POST | `/api/sellers/my-stores/:storeId/pos/khqr/generate` | authenticated (owner) | pos-service |
| GET | `/api/sellers/my-stores/:storeId/pos/khqr/check/:tranId` | authenticated (owner) | pos-service |
| POST | `/api/sellers/my-stores/:storeId/pos/khqr/simulate/:tranId` | dev only | pos-service |
| GET | `/api/sellers/my-stores/:storeId/promotions` | authenticated (owner) | promotion-service |
| POST | `/api/sellers/my-stores/:storeId/promotions` | authenticated (owner) | promotion-service |
| DELETE | `/api/sellers/my-stores/:storeId/promotions/:promotionId` | authenticated (owner) | promotion-service |
| GET | `/api/sellers/my-stores/:storeId/support-cases` | authenticated (owner) | support-service |
| POST | `/api/sellers/my-stores/:storeId/support-cases` | authenticated (owner) | support-service |
| POST | `/api/sellers/my-stores/:storeId/support-cases/:caseId/reply` | authenticated (owner) | support-service |
| GET | `/api/sellers/my-stores/:storeId/finance` | authenticated (owner) | payout-service + order-service |
| GET | `/api/sellers/my-stores/:storeId/notifications` | authenticated (owner) | notification-service |
| GET | `/api/sellers/my-stores/:storeId/analytics` | authenticated (owner) | analytics-service |
| POST | `/api/sellers/apply` | authenticated | store-service |
| GET | `/api/sellers/apply` | ADMIN | store-service |
| PATCH | `/api/sellers/apply/:applicationId` | ADMIN | store-service |

#### Store categories

| Method | Path | Access | Target service |
|---|---|---|---|
| GET | `/api/store-categories/stores/:storeId` | public | store-service |
| GET | `/api/store-categories/my-stores/:storeId` | authenticated (owner) | store-service |
| POST | `/api/store-categories/my-stores/:storeId` | authenticated (owner) | store-service |
| PATCH | `/api/store-categories/my-stores/:storeId/reorder` | authenticated (owner) | store-service |
| PATCH | `/api/store-categories/my-stores/:storeId/:categoryId` | authenticated (owner) | store-service |
| DELETE | `/api/store-categories/my-stores/:storeId/:categoryId` | authenticated (owner) | store-service |
| POST | `/api/store-categories/my-stores/:storeId/:categoryId/subcategories` | authenticated (owner) | store-service |
| PATCH | `/api/store-categories/my-stores/:storeId/:categoryId/subcategories/reorder` | authenticated (owner) | store-service |
| PATCH | `/api/store-categories/my-stores/:storeId/:categoryId/subcategories/:subcategoryId` | authenticated (owner) | store-service |
| DELETE | `/api/store-categories/my-stores/:storeId/:categoryId/subcategories/:subcategoryId` | authenticated (owner) | store-service |

#### Store collections

| Method | Path | Access | Target service |
|---|---|---|---|
| GET | `/api/store-collections/stores/:storeId` | public | store-service |
| GET | `/api/store-collections/stores/:storeId/:collectionId` | public | store-service |
| GET | `/api/store-collections/my-stores/:storeId` | authenticated (owner) | store-service |
| POST | `/api/store-collections/my-stores/:storeId` | authenticated (owner) | store-service |
| PATCH | `/api/store-collections/my-stores/:storeId/:collectionId` | authenticated (owner) | store-service |
| DELETE | `/api/store-collections/my-stores/:storeId/:collectionId` | authenticated (owner) | store-service |

#### Warehouses

| Method | Path | Access | Target service |
|---|---|---|---|
| GET | `/api/warehouses/my-stores/:storeId` | SELLER, ADMIN | store-service |
| POST | `/api/warehouses/my-stores/:storeId` | SELLER, ADMIN | store-service |
| PATCH | `/api/warehouses/my-stores/:storeId/:warehouseId` | SELLER, ADMIN | store-service |
| DELETE | `/api/warehouses/my-stores/:storeId/:warehouseId` | SELLER, ADMIN | store-service |

#### Promotions

| Method | Path | Access | Target service |
|---|---|---|---|
| GET | `/api/promotions/active` | public | promotion-service |
| GET | `/api/promotions/campaigns` | public | promotion-service |
| POST | `/api/promotions/slides/apply` | authenticated | promotion-service |
| GET | `/api/promotions/slides/my` | authenticated | promotion-service |
| PATCH | `/api/promotions/slides/:id` | authenticated (owner) | promotion-service |
| POST | `/api/promotions/slides/:id/submit` | authenticated (owner) | promotion-service |
| DELETE | `/api/promotions/slides/:id` | authenticated (owner) | promotion-service |
| POST | `/api/promotions/slides/:id/pay` | authenticated (owner) | promotion-service + payment-service |
| POST | `/api/promotions/campaigns` | ADMIN | promotion-service |
| PATCH | `/api/promotions/campaigns/:id` | ADMIN | promotion-service |
| GET | `/api/promotions/admin/slides` | ADMIN | promotion-service |
| PATCH | `/api/promotions/admin/slides/:id/review` | ADMIN | promotion-service |
| PUT | `/api/promotions/admin/slides/reorder` | ADMIN | promotion-service |
| POST | `/api/promotions/admin/slides` | ADMIN | promotion-service |
| PATCH | `/api/promotions/admin/slides/:id` | ADMIN | promotion-service |
| PATCH | `/api/promotions/admin/slides/:id/status` | ADMIN | promotion-service |
| DELETE | `/api/promotions/admin/slides/:id` | ADMIN | promotion-service |

#### Share

| Method | Path | Access | Target service |
|---|---|---|---|
| GET | `/api/share/product/:id` | public | share-service (or catalog BFF) |
| GET | `/api/share/store/:idOrSlug` | public | share-service (or store BFF) |

#### Admin

| Method | Path | Access | Target service |
|---|---|---|---|
| GET | `/api/admin/overview` | ADMIN | admin-service / analytics |
| GET | `/api/admin/sellers` | ADMIN | store-service (admin view) |
| GET | `/api/admin/subscription-payments` | ADMIN | payment-service (admin view) |
| PATCH | `/api/admin/users/:userId/status` | ADMIN | auth-service |

#### Payouts

| Method | Path | Access | Target service |
|---|---|---|---|
| GET | `/api/payouts/settings` | authenticated | payout-service |
| GET | `/api/payouts/my-stores/:storeId` | authenticated (owner) | payout-service |
| PUT | `/api/payouts/my-stores/:storeId/account` | authenticated (owner) | payout-service |
| GET | `/api/payouts/admin/balances` | ADMIN | payout-service |
| PUT | `/api/payouts/admin/settings` | ADMIN | payout-service |
| GET | `/api/payouts/admin/accounts` | ADMIN | payout-service |
| PATCH | `/api/payouts/admin/accounts/:accountId` | ADMIN | payout-service |
| GET | `/api/payouts/admin/payouts` | ADMIN | payout-service |
| POST | `/api/payouts/admin/payouts` | ADMIN | payout-service |
| POST | `/api/payouts/admin/payouts/run-due` | ADMIN | payout-service |
| POST | `/api/payouts/admin/payouts/:payoutId/paid` | ADMIN | payout-service |
| POST | `/api/payouts/admin/payouts/:payoutId/cancel` | ADMIN | payout-service |
| GET | `/api/payouts/:payoutId` | owner or admin | payout-service |

#### System

| Method | Path | Purpose |
|---|---|---|
| GET | `/` | Service name/status |
| GET | `/health` | Liveness (does not touch the DB) |
| GET | `/ready` | Readiness (Mongo connection state) |
| GET | `/api-docs` | Swagger UI (non-production) |
| GET | `/api-docs.json` | OpenAPI document |

### 2.6 Frontend surfaces

The Angular app is route-split by origin (`marketplace`, `seller`, `shared`) and lazy-loads every page.

**Marketplace:** `/` (home), `/products`, `/product/:id`, `/categories`, `/categories/:slug`, `/stores`, `/stores/:id`, `/cart`, `/wishlist`, `/checkout`, `/checkout/pay/:orderNumber`, `/order-success`, `/about`, `/profile`, `/orders`.

**Seller portal:** `/` (landing), `/explore`, `/pricing`, `/guide`, `/faq`, `/about`, `/seller/login`, `/seller/onboarding`, `/seller/dashboard`, `/seller/orders`, `/seller/plan/pay`, `/seller/store-ready`, `/seller/billing` (redirect to dashboard billing view).

**Admin:** `/admin/login`, `/admin/dashboard`, `/admin/buyers`, `/admin/sellers`, `/admin/subscriptions`, `/admin/slides`, `/admin/stores`, `/admin/pos`, `/admin/products`, `/admin/categories`, `/admin/reviews`, `/admin/payments`, `/admin/transactions`, `/admin/payouts`, `/admin/promotions`, `/admin/analytics`, `/admin/reports`, `/admin/complaints`, `/admin/activity-logs`, `/admin/notifications`, `/admin/settings`.

**Shared:** `/login`, `/register`, `/signup` (redirect), `/forgot-password`, `/verify-email`, `/reset-password`, `/account/change-password`, `/help`, `/contact`, `/shipping`, `/terms`, `/privacy`, `**` (404).

### 2.7 Non-functional baseline

| Concern | Current state | Target requirement |
|---|---|---|
| Scale | Single instance; Render free tier sleeps | Horizontal scale per service; stateless |
| Availability | One process = one failure domain | Independent failures; circuit breakers; graceful degradation |
| Data | One MongoDB; no transactions across documents | Database per service; local transactions + sagas |
| Search | Mongo text index | OpenSearch/Postgres FTS with typo tolerance |
| Media | Base64 in Mongo; Jimp resize | S3/MinIO + CDN; image service; no base64 in list responses |
| Security | JWT cookie, in-memory rate limit | Shared Redis rate limit, gateway validation, mTLS/internal tokens |
| Observability | Console logs | Structured logs, traces, metrics, dashboards, alerts |
| Deployment | One Docker image | One image per service, independent CI/CD |
| API docs | Hand-maintained OpenAPI | springdoc per service + aggregated gateway docs |

### 2.8 Domain invariants that must survive the rewrite

These are the rules the current code enforces. They are the acceptance criteria for “feature parity”.

1. **Prices are always read from the database, never trusted from the request.** Order lines snapshot price/name/image/seller at order time; cart lines store only `productId` + `quantity`.
2. **Stock reservation is atomic.** The current `findOneAndUpdate({ stock: { $gte: qty } }, { $inc: { stock: -qty, soldCount: qty } })` guarantees two buyers cannot both buy the last item. The target must use a conditional SQL update (`UPDATE ... WHERE stock >= :qty`) or a reservation aggregate with TTL.
3. **Order lifecycle is a state machine.**
   - `PENDING → CONFIRMED` (seller/admin)
   - `PENDING → CANCELLED` (buyer/seller/admin)
   - `CONFIRMED → SHIPPED` (seller/admin)
   - `CONFIRMED → CANCELLED` (seller/admin only)
   - `SHIPPED → DELIVERED` (seller/admin)
   - `DELIVERED` and `CANCELLED` are terminal.
   - Cancelling releases stock. COD becomes `PAID` on delivery. A paid cancelled order becomes `REFUNDED`.
4. **Cross-tenant access returns 404, not 403.** A buyer cannot probe another buyer’s order id; a seller cannot probe another seller’s order. Implement this consistently in every service.
5. **Reviews require a delivered order containing that product, one per buyer/order/product.** `verifiedPurchase` is computed server-side.
6. **Refresh tokens rotate with reuse detection.** Reusing a rotated token revokes the user’s remaining refresh sessions. `token_version` is bumped on password change/reset/suspension to invalidate access tokens.
7. **Account lockout** after `MAX_FAILED_LOGINS` (default 5) for `ACCOUNT_LOCK_MINUTES` (default 15).
8. **Email verification codes** are hashed, expire in 10 minutes, max 5 attempts; password reset tokens are hashed and single-use.
9. **Payouts never pay the same order twice.** An order belongs to at most one `PENDING` or `PAID` payout; cancelling releases the orders back to the balance.
10. **A lapsed plan reads as STARTER at read time.** No scheduler downgrade is required; `effectivePlan()` checks `planExpiresAt` on every read.
11. **Store ownership is checked in the service, not only the route.** Admins may bypass for support; buyers may create a store (becoming a seller).
12. **Payment webhooks are idempotent.** PayWay may retry; a duplicate callback must not double-settle an order or double-extend a plan.
13. **Seller plan prices are server-side constants**, never request values.
14. **Rate limits key on IP + email for credential endpoints**, not IP alone.
15. **Public share pages are `noindex`, `no-referrer`, short-cached, and reveal nothing about missing/archived products.**

---

## 3. Target architecture

### 3.1 Architecture principles

1. **Bounded context per service.** A service owns its data and exposes behavior, not tables.
2. **Database per service.** No service reads another service’s schema. Cross-service data arrives via API or events.
3. **API first.** Every service publishes an OpenAPI contract; the gateway aggregates docs.
4. **Asynchronous by default for side effects.** Email, notifications, search indexing, rating aggregates, analytics, and payout accrual are event-driven.
5. **Synchronous only for user-blocking reads/writes.** Checkout price/stock checks are synchronous because the buyer is waiting.
6. **Idempotency everywhere.** Commands carry an idempotency key; consumers deduplicate by event id.
7. **Fail closed on security, fail open on non-critical enrichment.** A broken recommendation widget must not block checkout.
8. **Observable by construction.** Every request has a correlation id; every service exposes health, metrics, and traces.
9. **Strangler-fig migration.** The old API stays reachable until each capability is proven.

### 3.2 Context diagram

```mermaid
flowchart TB
    subgraph Clients
        WEB[Angular marketplace]
        SELLER[Angular seller portal]
        ADMIN[Angular admin]
    end

    WEB --> GW
    SELLER --> GW
    ADMIN --> GW

    GW[Spring Cloud Gateway<br/>routing • CORS • rate limit • JWT pre-check]

    subgraph Platform
        DISC[Eureka Discovery]
        CFG[Config Server]
        REDIS[(Redis)]
        MQ[(RabbitMQ / Kafka)]
        OBS[Prometheus • Grafana • Loki • Tempo]
    end

    subgraph Core services
        AUTH[auth-service]
        STORE[store-service]
        CAT[catalog-service]
        CART[cart-service]
        ORDER[order-service]
        PAY[payment-service]
        NOTIF[notification-service]
    end

    subgraph Growth services
        REVIEW[review-service]
        PROMO[promotion-service]
        POS[pos-service]
        PAYOUT[payout-service]
        SUPPORT[support-service]
        MEDIA[media-service]
        ANALYTICS[analytics-service]
        ADMIN_SVC[admin-service]
        SHARE[share-service]
    end

    GW --> AUTH & STORE & CAT & CART & ORDER & PAY & REVIEW & PROMO & POS & PAYOUT & SUPPORT & MEDIA & NOTIF & ANALYTICS & ADMIN_SVC & SHARE

    AUTH --- AUTHDB[(auth DB)]
    STORE --- STOREDB[(store DB)]
    CAT --- CATDB[(catalog DB)]
    CAT --- SEARCH[(OpenSearch)]
    CART --- CARTDB[(cart DB)]
    ORDER --- ORDERDB[(order DB)]
    PAY --- PAYDB[(payment DB)]
    REVIEW --- REVIEWDB[(review DB)]
    PROMO --- PROMODB[(promotion DB)]
    POS --- POSDB[(pos DB)]
    PAYOUT --- PAYOUTDB[(payout DB)]
    SUPPORT --- SUPPORTDB[(support DB)]
    NOTIF --- NOTIFDB[(notification DB)]
    ANALYTICS --- ANALYTICSDB[(analytics DB)]
    MEDIA --- S3[(S3 / MinIO)]
    ADMIN_SVC --- ADMINDB[(admin/read models)]

    AUTH & STORE & CAT & CART & ORDER & PAY & REVIEW & PROMO & POS & PAYOUT & SUPPORT & NOTIF --> MQ
    MQ --> NOTIF & ANALYTICS & CAT & STORE & ORDER & PAYOUT
    AUTH & STORE & CAT & CART & ORDER & PAY --> REDIS
    Core services --> DISC
    Core services --> CFG
    Core services --> OBS
```

### 3.3 Service catalog

The table below is the **full target**. The “Phase 1” column marks the recommended first release.

| # | Service | Bounded context | Owns data | Key sync APIs | Publishes | Consumes | Phase 1 |
|---|---|---|---|---|---|---|---|
| 1 | `api-gateway` | Edge | Route config, rate-limit keys | All public routes | — | — | ✅ |
| 2 | `discovery-server` | Platform | Registry | Eureka | — | — | ✅ |
| 3 | `config-server` | Platform | Config repo | `/actuator/env` | — | — | ✅ |
| 4 | `auth-service` | Identity & access | users, refresh_tokens, password_reset_tokens, email_verification_codes, oauth_accounts, user_addresses, wishlists | register, login, refresh, logout, me, change/reset password, verify email, OAuth, admin user status | `user.registered`, `user.verified`, `user.password.changed`, `user.suspended`, `user.profile.updated` | `order.delivered` (for address book stats, optional) | ✅ |
| 5 | `store-service` | Seller/store | stores, seller_applications, store_categories, store_subcategories, store_collections, store_collection_products, warehouses, store_settings | store directory/detail, my-stores, profile, applications, categories, collections, warehouses | `store.created`, `store.updated`, `seller.application.submitted`, `seller.approved`, `seller.rejected`, `store.plan.changed` | `user.registered`, `subscription.paid`, `review.aggregate.updated` | ✅ |
| 6 | `catalog-service` | Catalog & inventory | products, product_variants, product_images, categories, subcategories, inventory_reservations; OpenSearch index | product list/detail/search, seller product CRUD, stock adjustments, reserve/release stock, taxonomy | `product.created`, `product.updated`, `product.archived`, `product.stock.changed`, `inventory.reserved`, `inventory.released` | `review.aggregate.updated`, `order.cancelled` | ✅ |
| 7 | `cart-service` | Cart | carts, cart_items | get cart, add/update/remove/clear | `cart.updated` (optional) | `product.updated` (invalidate stale lines) | ✅ |
| 8 | `order-service` | Ordering | orders, order_items, order_status_history, delivery_info, order_sagas | create order, my orders, seller orders, detail, transition status, admin monitoring, customer list | `order.created`, `order.confirmed`, `order.shipped`, `order.delivered`, `order.cancelled`, `order.refunded` | `payment.succeeded`, `payment.failed`, `inventory.reserved`, `inventory.rejected` | ✅ |
| 9 | `payment-service` | Payments & billing | payment_intents, payment_attempts, payway_transactions, refunds, subscription_payments, plan_prices, pos_khqr_transactions | PayWay checkout/status/callback, subscription checkout/upgrade/history, refunds | `payment.initiated`, `payment.succeeded`, `payment.failed`, `payment.refunded`, `subscription.paid` | `order.created`, `order.cancelled`, `promotion.slide.approved` | ✅ |
| 10 | `notification-service` | Notifications | notifications, email_templates, email_logs, outbox | list in-app notifications, mark read, send email (internal) | `notification.sent`, `notification.failed` | `user.registered`, `user.verified`, `order.*`, `payment.*`, `seller.*`, `payout.*`, `support.*` | ✅ |
| 11 | `review-service` | Reviews | reviews, review_images, review_replies, review_flags | create review, product reviews, seller reviews, reply, flag, moderation | `review.created`, `review.moderated`, `review.replied`, `review.aggregate.updated` | `order.delivered` | ⬜ |
| 12 | `promotion-service` | Advertising | promotion_campaigns, promotion_slides, slide_payments (or payment refs) | active slides, campaigns, seller apply/edit/submit/pay, admin review/reorder/status | `promotion.slide.submitted`, `promotion.slide.approved`, `promotion.slide.rejected`, `promotion.slide.expired` | `payment.succeeded` | ⬜ |
| 13 | `pos-service` | In-store POS | pos_registers, pos_shifts, pos_cash_movements, pos_refunds, pos_khqr_transactions | registers, shifts, cash movements, POS orders, refunds, voids, reports, KHQR | `pos.shift.opened`, `pos.shift.closed`, `pos.order.created`, `pos.refund.created`, `pos.khqr.paid` | `catalog.stock.changed` | ⬜ |
| 14 | `payout-service` | Settlement | payout_accounts, seller_payouts, payout_lines, platform_settings | payout settings, seller summary/account, admin balances/accounts/payouts/run-due/mark-paid/cancel | `payout.created`, `payout.paid`, `payout.cancelled`, `payout.account.verified` | `order.delivered`, `payment.refunded` | ⬜ |
| 15 | `support-service` | Support & disputes | support_cases, support_messages, disputes, dispute_notes | seller cases/replies, admin case queue, dispute workflow | `support.case.created`, `support.case.replied`, `support.case.resolved`, `dispute.opened`, `dispute.resolved` | `order.*`, `payout.*` | ⬜ |
| 16 | `media-service` | Media | media_assets, variants | upload, delete, presigned URL, transform | `media.uploaded`, `media.deleted` | — | ⬜ |
| 17 | `admin-service` | Back office BFF | admin_users, audit_logs, admin_read_models | overview, reports, user/seller/product/order admin views, settings | `admin.action.performed` | all domain events | ⬜ |
| 18 | `analytics-service` | Reporting | fact_sales, fact_orders, dim_store, dim_product, daily_rollups | seller analytics, admin reports, exports | `report.generated` | `order.*`, `payment.*`, `review.*`, `product.*` | ⬜ |
| 19 | `share-service` | Public previews | — (read-only) | `/api/share/product/:id`, `/api/share/store/:idOrSlug` | — | — | ⬜ |

> **Consolidation option (small team):** merge `review` + `promotion` + `support` into an `engagement-service`; merge `pos` into `order-service` as a module; merge `admin` + `analytics` into a `backoffice-service`. Keep the bounded contexts in code even when deployed together. Start with fewer processes and split when scaling or team ownership demands it.

### 3.4 Why these boundaries

- **Auth is separate** because every other service depends on identity and because token/session rules change independently of commerce.
- **Store and catalog are separate** because a store’s profile, onboarding, categories, collections, and warehouses change at a different rate from product listings and search. `Product.sellerId` is a cross-service reference, not a foreign key.
- **Cart is separate** because it is high-write, user-scoped, and disposable. It calls catalog for price/stock validation but never owns product data.
- **Order is separate** because it is the long-lived business record with a state machine and audit history.
- **Payment is separate** because it integrates an external, unreliable provider (ABA PayWay) and has its own retry/idempotency/security requirements.
- **Payout is separate** because money movement has different controls, approvals, and audit needs than checkout.
- **Review/promotion/support are separate growth contexts** that can fail without blocking sales.
- **Notification is separate** because email delivery is slow, retryable, and should never block a request.
- **Admin is a BFF/read-model service**, not a second source of truth. It calls domain services for actions and maintains cross-service read models for dashboards.
- **POS is separate** because in-store registers, shifts, cash drawers, and offline tolerance are a different operational domain from online checkout.

### 3.5 Platform services

| Service | Responsibility | Recommendation |
|---|---|---|
| `api-gateway` | Single entry point, routing, CORS, rate limiting, request logging, JWT pre-validation, OpenAPI aggregation | Spring Cloud Gateway (reactive) |
| `discovery-server` | Service registry | Eureka for VM/Docker; Kubernetes DNS if on K8s |
| `config-server` | Centralized configuration | Spring Cloud Config backed by Git; Vault for secrets |
| `redis` | Rate limits, idempotency keys, cart cache, session/denylist, distributed locks | Redis 7 |
| `rabbitmq` / `kafka` | Domain events, outbox relay, retries, DLQ | RabbitMQ for task-style events; Kafka if analytics/replay is a priority |
| `opensearch` | Product search and faceting | OpenSearch 2.x |
| `minio` / S3 | Product/store/profile images, payout receipts | S3-compatible object storage + CDN |
| `observability` | Metrics, logs, traces, dashboards, alerts | Prometheus + Grafana + Loki + Tempo (or OTel collector) |

### 3.6 Data ownership matrix

| Data | Owner | Readers | How readers get it |
|---|---|---|---|
| User identity, credentials, roles, addresses, wishlist | auth-service | all | JWT claims + `/internal/users/{id}` + events |
| Store profile, application, categories, collections, warehouses | store-service | catalog, order, payout, promotion, admin | `/internal/stores/{id}`, events, cached read model |
| Product, price, stock, taxonomy, images metadata | catalog-service | cart, order, payment, promotion, admin, search | `/internal/products/{id}`, reserve/release API, events |
| Cart | cart-service | order | `/internal/carts/{userId}` or checkout command |
| Order, order lines, status history | order-service | payment, payout, review, admin, analytics, notification | `/internal/orders/{id}`, events |
| Payment intent, transaction, refund | payment-service | order, payout, promotion, admin | events + `/internal/payments/{id}` |
| Payout, account, commission settings | payout-service | admin, store, notification | events + admin API |
| Review, rating | review-service | catalog, store, admin | events (`review.aggregate.updated`) |
| Promotion slide/campaign | promotion-service | gateway/home BFF, admin | public API + events |
| Notification | notification-service | seller/admin UI | API |
| Support case | support-service | admin, seller UI | API + events |
| Analytics facts | analytics-service | admin/seller dashboards | API (read-only) |

**Rule:** no service stores another service’s mutable entity as a foreign key. Store the **ID** plus a **snapshot** of the fields needed to render history (e.g., order lines copy product name/price/image). Snapshots are intentional and immutable.

### 3.7 Communication patterns

| Pattern | Use for | Implementation |
|---|---|---|
| Synchronous REST | User-blocking reads and commands (price check, stock reservation, store lookup) | OpenFeign + Resilience4j (timeout, retry, circuit breaker, bulkhead) |
| Asynchronous events | Side effects, projections, notifications, analytics, payout accrual | RabbitMQ/Kafka + Spring Cloud Stream or Spring AMQP; transactional outbox |
| Saga (orchestration) | Checkout, refund, payout | `order-service` orchestrates checkout; `payment-service` orchestrates refund; `payout-service` orchestrates settlement |
| Idempotent consumer | Every event handler | `processed_events(event_id)` table + unique constraint |
| Outbox | Every producer | `outbox` table written in the same local transaction; relay publishes and marks sent |
| Dead-letter queue | Poison messages | DLX per queue with alerting and replay tooling |

**Synchronous call rules**

- Always set connect/read timeouts (e.g., 500 ms / 2 s).
- Never call another service inside a database transaction if the call can be slow; use a saga/compensation.
- Cache reference data (store name, product summary) with short TTLs and invalidate on events.
- Return a degraded response when enrichment fails (e.g., product list without ratings) rather than a 500.

### 3.8 Event catalog

> **Superseded by §19.8.** The table below is the early design sketch. It uses pre-`.v1` names and an `inventory.reserved` model that v1 does not implement. The canonical event names, payload keys and envelope are in **§19.8** and **Appendix A**; where they differ, §19.8 wins.

| Event | Producer | Consumers | Payload highlights |
|---|---|---|---|
| `user.registered` | auth | notification, analytics | userId, email, name, role |
| `user.verified` | auth | notification, store | userId, email |
| `user.password.changed` | auth | notification | userId, at |
| `user.suspended` | auth | store, catalog, order | userId, reason, at |
| `user.profile.updated` | auth | order, review, store | userId, name, phone |
| `seller.application.submitted` | store | notification, admin | applicationId, userId, storeName |
| `seller.approved` | store | auth, notification, catalog | storeId, userId, storeName |
| `seller.rejected` | store | notification | applicationId, reason |
| `store.created` | store | catalog, promotion, payout, notification | storeId, userId, storeName, slug |
| `store.updated` | store | catalog, admin | storeId, changed fields |
| `store.plan.changed` | store | catalog, promotion, notification | storeId, plan, expiresAt |
| `product.created` | catalog | search, promotion, analytics | productId, storeId, sellerUserId, name, price, status |
| `product.updated` | catalog | search, cart, order, analytics | productId, changed fields |
| `product.archived` | catalog | search, cart, order | productId, at |
| `product.stock.changed` | catalog | cart, analytics | productId, stock, soldCount |
| `inventory.reserved` | catalog | order | reservationId, orderId, items, expiresAt |
| `inventory.rejected` | catalog | order | orderId, productId, available, requested |
| `inventory.released` | catalog | order | reservationId, orderId, reason |
| `order.created` | order | payment, notification, analytics, payout | orderId, orderNumber, buyerId, items, totals, paymentMethod |
| `order.confirmed` | order | notification, analytics | orderId, at |
| `order.shipped` | order | notification, analytics | orderId, at |
| `order.delivered` | order | notification, review, payout, analytics | orderId, buyerId, items, deliveredAt |
| `order.cancelled` | order | catalog, payment, notification, analytics | orderId, reason, releasedItems |
| `order.refunded` | order | payment, payout, notification | orderId, amount, refundId |
| `payment.initiated` | payment | order, analytics | paymentId, orderId, method, amount, tranId |
| `payment.succeeded` | payment | order, notification, promotion, analytics | paymentId, orderId/subscriptionId, amount, tranId |
| `payment.failed` | payment | order, notification | paymentId, orderId, reason |
| `payment.refunded` | payment | order, payout, notification | paymentId, orderId, amount |
| `subscription.paid` | payment | store, notification, admin | storeId, plan, periodStart, periodEnd |
| `review.created` | review | catalog, store, notification | reviewId, productId, storeId, rating |
| `review.moderated` | review | catalog, store | reviewId, status, aggregate |
| `review.replied` | review | notification | reviewId, storeId, reply |
| `review.aggregate.updated` | review | catalog, store, search | productId/storeId, rating, reviewCount |
| `promotion.slide.submitted` | promotion | admin, notification | slideId, storeId |
| `promotion.slide.approved` | promotion | notification, gateway/home cache | slideId, placement |
| `promotion.slide.rejected` | promotion | notification | slideId, reason |
| `payout.created` | payout | notification, admin | payoutId, storeId, amount |
| `payout.paid` | payout | notification, analytics | payoutId, storeId, amount, reference |
| `payout.cancelled` | payout | notification | payoutId, reason |
| `pos.order.created` | pos | catalog, analytics | storeId, orderId, items, total |
| `pos.refund.created` | pos | catalog, analytics | storeId, refundId, orderId, amount |
| `support.case.created` | support | admin, notification | caseId, storeId, subject |
| `support.case.replied` | support | admin/seller, notification | caseId, authorRole |
| `dispute.opened` | support | admin, order, payment | disputeId, orderId, reason |
| `dispute.resolved` | support | order, payment, notification | disputeId, resolution |

**Historical envelope sketch — do not implement; Appendix A is canonical**

```json
{
  "eventId": "0193f2c1-7d5a-7b3c-9e10-8a2f5c1d9b44",
  "eventType": "order.created",
  "version": 1,
  "occurredAt": "2026-12-06T10:15:30Z",
  "aggregateId": "8f14e45f-ceea-4d7a-9c1e-2b7a5d0e9f21",
  "correlationId": "req-7f3a...",
  "causationId": "cmd-...",
  "producer": "order-service",
  "payload": { }
}
```

All consumers must be idempotent on `eventId`. Keep events **past tense** and **facts**, not commands.

### 3.9 Checkout saga

```mermaid
sequenceDiagram
    autonumber
    participant B as Buyer (Angular)
    participant G as Gateway
    participant O as order-service
    participant C as cart-service
    participant K as catalog-service
    participant P as payment-service
    participant N as notification-service

    B->>G: POST /api/orders (items or "use my cart")
    G->>O: create order (Idempotency-Key)
    O->>O: create order PENDING + saga record
    alt items omitted
        O->>C: GET /internal/carts/{userId}
        C-->>O: cart lines
    end
    O->>K: POST /internal/inventory/reservations
    K->>K: atomic conditional decrement (stock >= qty)
    alt reservation ok
        K-->>O: reservationId + unit prices/snapshots
        O->>O: persist order items + totals + statusHistory
        O->>C: DELETE /internal/carts/{userId} (if cart checkout)
        alt paymentMethod = COD
            O-->>B: 201 order PENDING (payment PENDING)
        else ABA_PAYWAY
            O->>P: POST /internal/payments (orderId, amount, idempotencyKey)
            P-->>O: paymentId + qrString/qrImage
            O-->>B: 201 order PENDING (payment initiated)
            B->>P: poll /api/payments/aba-payway/status/{orderId}
            P->>P: verify with PayWay, settle once
            P-->>O: event payment.succeeded
            O->>O: mark order PAID (or leave PENDING until confirmed)
            O->>N: order.created / payment.succeeded
        end
    else out of stock / inactive
        K-->>O: 409 INSUFFICIENT_STOCK
        O->>O: mark saga failed, no order persisted (or CANCELLED)
        O-->>B: 409 with available/requested
    end
```

**Compensation rules**

| Failure | Compensation |
|---|---|
| Reservation fails midway | Release every previously reserved line; do not persist a partial order |
| Order persist fails | Release reservation |
| Cart clear fails | Log and retry; do not fail the order (idempotent clear) |
| Payment initiation fails | Keep order `PENDING` with payment `FAILED`; allow retry or cancel |
| Payment webhook never arrives | Poll PayWay status; expiry job cancels unpaid orders and releases stock |
| Cancellation after payment | `payment-service` refunds; `catalog` releases stock; `order` records `REFUNDED` |
| Duplicate webhook | `payment_attempts` unique `tran_id` + `processed_events` dedupe |

**Reservation TTL:** reservations expire (e.g., 30 minutes, matching the QR lifetime). A scheduled job releases expired reservations and cancels unpaid orders. Store `expires_at` on the reservation.

### 3.10 Payment, refund, and payout consistency

- **Payment is the source of truth for “was money collected”.** Order status reflects fulfilment; payment status reflects money. Keep both, but never infer one from the other without reconciliation.
- **PayWay webhook is authoritative, polling is a fallback.** Both paths call the same `settle(tranId)` method with a database-level idempotency guard.
- **Refunds are separate records**, not edits of the original payment. A refund has its own provider reference, amount, reason, and status.
- **Payout accrual is event-driven.** `order.delivered` creates a payable line per seller; `payment.refunded` reverses it. `payout-service` owns the ledger.
- **Double-pay prevention:** `payout_lines(order_id)` partial unique index for payouts in `PENDING`/`PAID`; `seller_payouts.payout_number` unique; payout creation is idempotent by `storeId + period + orderIds`.
- **Commission snapshot:** each payout line stores the commission rate used at creation. Changing the platform rate never rewrites history.
- **Cash-on-delivery is negative commission:** the seller holds the cash, so the payout line is the commission the seller owes KhmerCraft, not a positive amount.

### 3.11 Search strategy

- **Catalog write path:** write product to PostgreSQL, then publish `product.*`; an indexer updates OpenSearch.
- **Search index fields:** name, description, category, subcategory, storeName, sellerName, location, price, rating, reviewCount, status, createdAt, tags.
- **Query path:** `GET /api/products?search=&category=&subcategory=&minPrice=&maxPrice=&storeId=&sort=` → OpenSearch query; fall back to PostgreSQL `ILIKE` if OpenSearch is unavailable.
- **Sorting:** newest, price asc/desc, popularity (`soldCount`), rating.
- **Consistency:** eventual (seconds). The product detail endpoint reads PostgreSQL for authoritative stock/price; list results can show a slightly stale rating.
- **Facets:** category counts, price buckets, store counts.

### 3.12 Media strategy

- `media-service` accepts multipart upload or base64 for backward compatibility, validates type/size, stores original + resized variants in S3/MinIO, returns URLs.
- Product list responses return `thumbnailUrl`, not the full image. Detail returns `imageUrl` + gallery.
- A CDN sits in front of the bucket.
- Existing base64 data is migrated: decode → upload → replace fields with URLs. Keep a `legacy_data_uri` column only during migration, then drop it.
- Image processing: Java `ImageIO`/`Thumbnailator` or `libvips` via a worker; max width 640, thumbnail 220, JPEG quality ~70 (mirrors current Jimp settings).

### 3.13 Reporting strategy

- **Operational reads** (order detail, seller order list) stay in the owning service.
- **Cross-domain dashboards** use `analytics-service` read models fed by events. Never join across service databases at query time.
- **Seller analytics:** orders, revenue, units, top products, date range, status breakdown.
- **Admin reports:** GMV, commission, top sellers/products, user growth, payout totals, refund rate.
- **Export:** CSV/Excel generated asynchronously, stored in S3, download link expires.
- For a first release, `admin-service` can call domain APIs and cache results; replace with event-driven facts when volume grows.

---

## 4. Technology stack and standards

### 4.1 Recommended baseline

| Layer | Choice | Version | Notes |
|---|---|---|---|
| Language | Java | 21 LTS | Records, sealed types, pattern matching, virtual threads available |
| Framework | Spring Boot | 3.5.x | Upgrade to 4.x only after Spring Cloud compatibility is verified |
| Cloud | Spring Cloud | 2025.0.x | Gateway, Config, Netflix Eureka, OpenFeign, CircuitBreaker |
| Build | Maven | 3.9.x | Multi-module reactor; Maven Wrapper (`mvnw`) committed |
| Persistence | Spring Data JPA + Hibernate | Boot-managed | PostgreSQL 16/17; Flyway for migrations |
| Search | OpenSearch | 2.x | `spring-data-opensearch` or the official Java client |
| Cache/locks | Redis | 7.x | Spring Data Redis, Bucket4j rate limiting, Redisson locks |
| Messaging | RabbitMQ (default) or Kafka | 4.x / 3.9.x | Spring AMQP or Spring Cloud Stream; outbox relay |
| Security | Spring Security + Nimbus JOSE | Boot-managed | JWT access, opaque rotating refresh, BCrypt/Argon2 |
| API docs | springdoc-openapi | 2.x | Per service; gateway aggregates |
| Mapping | MapStruct | 1.6.x | DTO ↔ entity; avoid reflection mappers |
| Boilerplate | Lombok (optional) | 1.18.x | Prefer records for DTOs; Lombok only for entities/builders |
| Validation | Jakarta Bean Validation | Boot-managed | `@Valid`, custom validators |
| Resilience | Resilience4j | 2.x | Timeout, retry, circuit breaker, bulkhead, rate limiter |
| Observability | Micrometer + OpenTelemetry | Boot-managed | Prometheus, Grafana, Loki, Tempo |
| Testing | JUnit 5, Mockito, AssertJ, Testcontainers, WireMock, Pact | latest | Unit, slice, integration, contract |
| Container | Docker + Docker Compose | 29.x | One image per service |
| Orchestration | Kubernetes + Helm (optional) | 1.30+ | Or Docker Compose/Swarm for small deployments |

> **Local machine note:** this repo currently has **Java 11** and no Maven/Gradle. Install JDK 21 (Temurin) and use the committed Maven Wrapper, or build inside the provided Docker builder image. Spring Boot 3.x cannot compile on Java 11.

### 4.2 Persistence decision matrix

The user did not fix a database choice, so the blueprint defines three viable paths. **Recommendation: PostgreSQL per service.**

| Criterion | PostgreSQL per service (recommended) | MongoDB per service | Mixed |
|---|---|---|---|
| Fit with current Mongoose models | Requires schema/ETL work | Near 1:1, fastest migration | Medium |
| Transactions | Strong ACID, row locks, partial unique indexes | Multi-document transactions exist but are less familiar | Medium |
| Inventory reservation | `UPDATE ... WHERE stock >= :qty` is simple and safe | `findOneAndUpdate` works but needs care | Medium |
| Reporting/joins | SQL, materialized views | Aggregation pipeline | Mixed |
| Payout double-pay guard | Partial unique index | Unique compound index with status caveat | Mixed |
| Search | Postgres FTS or OpenSearch | Mongo text index or OpenSearch | OpenSearch |
| Operational cost | One DB engine per service (or one cluster, separate schemas) | One engine, separate logical DBs | Higher |
| Data migration | Mongo → Postgres ETL | None | Partial |
| Recommendation | **Default** | Choose if zero-migration and document fidelity dominate | Only if catalog content genuinely needs documents |

**PostgreSQL deployment options**

- **Small team:** one PostgreSQL cluster with one database (or schema) per service, separate roles. Cheaper, but weaker isolation.
- **Production:** one managed PostgreSQL instance per service, or one cluster with per-service databases and resource quotas. Enforce “no cross-database queries”.
- **Migrations:** Flyway per service, versioned, forward-only. Never let Hibernate `ddl-auto=update` touch production.

**If MongoDB is chosen:** use Spring Data MongoDB, one logical database per service, and still enforce the same service boundaries. Replace SQL constraints with Mongo unique/partial indexes and application-level guards. Document the transaction boundaries explicitly.

### 4.3 API compatibility decision

| Option | Pros | Cons | Recommendation |
|---|---|---|---|
| Keep legacy paths (`/auth`, `/api/products`, …) through the gateway | Angular works unchanged; canary/strangler easy; no coordinated frontend release | Odd paths (`/auth` outside `/api`); harder versioning | **Do this for the migration period** |
| New `/api/v1` only | Clean contracts; per-service versioning | Requires frontend update in lockstep; breaks old clients | Do after parity |
| Dual: legacy aliases + `/api/v1` | Safe migration; clients can move gradually | Two contracts to maintain temporarily | **Recommended end state** |

**Plan:** Gateway exposes both. Legacy paths rewrite to `/api/v1/...` internally. Mark legacy routes deprecated in OpenAPI. Remove them only after the Angular client has moved and telemetry shows no legacy traffic.

### 4.4 Infrastructure decision matrix

| Option | Pros | Cons | Recommendation |
|---|---|---|---|
| Spring Cloud Gateway + Eureka + Config Server | Standard Spring stack; easy local dev; service discovery and centralized config | Extra processes; Eureka is not needed on Kubernetes | **Default for Docker/VM** |
| Kubernetes + Gateway + DNS discovery | Production-grade scaling, rollout, secrets; no Eureka | Steeper learning curve; more YAML/Helm | Choose when deploying to K8s |
| Minimal Docker Compose + DNS | Simplest; fewest moving parts | No dynamic discovery; config duplicated | Good for a student/demo deployment |

**Messaging:** RabbitMQ for work queues/retries (email, notifications, indexing) is simpler to operate. Kafka is better if you need replayable event streams and analytics pipelines. Either is acceptable; the event catalog is broker-neutral.

### 4.5 Cross-cutting standards

#### Money

- Use `BigDecimal` in Java and `NUMERIC(14,2)` in PostgreSQL for display amounts.
- For exact arithmetic and provider compatibility, also store **minor units** (`BIGINT`, cents) on payment/payout records. Never use `double`.
- Currency is explicit: `USD` (PayWay) and `KHR` for POS cash if needed. Never mix currencies in one total.
- Rounding: HALF_UP to 2 decimals at the boundary; compute totals from line subtotals, not the reverse.

#### IDs

- New entities use **UUID v7** (time-ordered) or ULID. PostgreSQL `uuid` type.
- Keep `legacy_id VARCHAR(24)` (Mongo ObjectId hex) with a unique index for ETL traceability. Drop after cutover.
- Public URLs use slugs for stores/products; internal APIs use IDs.
- Never expose sequential database IDs.

#### Timestamps

- `TIMESTAMPTZ` in PostgreSQL; `Instant` in Java; ISO-8601 UTC in JSON.
- Audit columns on every table: `created_at`, `updated_at`, `created_by`, `updated_by` where relevant.
- Soft delete only where the domain needs history (products archived, stores suspended). Otherwise hard delete with audit log.

#### API error contract

Current clients expect:

```json
{ "error": { "code": "VALIDATION_ERROR", "message": "Validation failed", "details": {} } }
```

Target services should preserve this at legacy paths, while also supporting RFC 7807 for `/api/v1`:

```json
{
  "type": "https://khmercraft.com/errors/validation",
  "title": "Validation failed",
  "status": 422,
  "detail": "One or more fields are invalid",
  "instance": "/api/v1/products",
  "code": "VALIDATION_ERROR",
  "errors": [{ "field": "price", "message": "must be greater than or equal to 0" }]
}
```

Implement a `GlobalExceptionHandler` with a compatibility mode selected by path or `Accept` header.

#### Pagination, filtering, sorting

- Request: `?page=1&limit=20&sort=createdAt,desc&search=&category=&minPrice=&maxPrice=`.
- Response: `{ "items": [], "page": 1, "limit": 20, "total": 0, "totalPages": 1 }`.
- Cap `limit` at 100. Reject unknown sort fields with 400.
- Use keyset pagination for large event/order feeds where possible.

#### Validation

- Jakarta Bean Validation on DTOs; custom validators for password strength, phone, province, slug.
- Reject unknown JSON fields (`FAIL_ON_UNKNOWN_PROPERTIES`) to avoid mass-assignment.
- Validate file type/size at the media service, not only the client.
- Never trust `role`, `sellerId`, `price`, `status`, `verifiedPurchase`, or totals from the request body.

#### Idempotency

- `Idempotency-Key` header on `POST /orders`, `POST /payments`, `POST /payouts`, and webhook handlers.
- Store `(key, user_id, endpoint, request_hash, response_status, response_body)` with a unique constraint and TTL.
- Replays return the stored response; conflicting payloads return 409.

#### Mapping and layers

```text
controller (HTTP, validation, auth)
  → application service (use case, transaction boundary, saga)
    → domain (entities, value objects, policies)
    → infrastructure (repositories, clients, messaging)
```

- Controllers never contain business logic.
- Repositories are interfaces in the domain, Spring Data implementations in infrastructure.
- DTOs are records; entities never leak to the API.
- MapStruct for mapping; explicit mappers for complex snapshots.

#### Configuration

- `application.yml` per service; profile-specific `application-{dev,test,prod}.yml`.
- All secrets from environment/Vault, never committed.
- Config Server for shared settings; service-local settings stay local.
- Validate required config at boot with `@ConfigurationProperties` + `@Validated`.

#### Logging

- JSON logs (Logback encoder), UTC timestamps, service name, version, traceId, spanId, userId, requestId.
- Never log passwords, tokens, full card/payment credentials, or base64 images.
- Log at boundaries: incoming request (method, path, status, duration), outgoing call (target, status, duration), event publish/consume.
- Use MDC for correlation; propagate `traceparent` via OpenTelemetry.

---

## 5. Service-by-service design

> Event names in the service tables below are indicative shorthand. The canonical names, versions, payload keys and envelope are **§19.8** and **Appendix A**. When a table says `order.created` and §19.8 says `order.placed.v1`, implement the latter.

### 5.1 `auth-service`

**Responsibility:** identity, credentials, sessions, roles, OAuth, email verification, password reset, user profile, addresses, wishlist.

**Owns tables**

- `users` (id, legacy_id, name, email unique, password_hash, phone, telegram_id unique nullable, role, status, email_verified, token_version, failed_login_attempts, locked_until, timestamps)
- `refresh_tokens` (id, user_id, token_hash unique, expires_at, revoked_at, replaced_by, created_at, user_agent, ip)
- `password_reset_tokens` (id, user_id, token_hash unique, expires_at, used_at)
- `email_verification_codes` (id, user_id, code_hash, expires_at, attempts)
- `oauth_accounts` (id, user_id, provider, subject, email, unique(provider, subject))
- `user_addresses` (id, user_id, full_name, phone, province, city, address, note, is_default)
- `wishlist_items` (id, user_id, product_id, created_at, unique(user_id, product_id))

**API**

| Method | Path | Notes |
|---|---|---|
| POST | `/api/v1/auth/register` | Creates BUYER; role never accepted from body |
| POST | `/api/v1/auth/register-seller` | Creates SELLER + emits `seller.application.submitted` or creates store draft |
| POST | `/api/v1/auth/login` | `expectedRole` optional (BUYER/SELLER/ADMIN); returns cookies |
| POST | `/api/v1/auth/refresh` | Rotates refresh token; reuse revokes family |
| POST | `/api/v1/auth/logout` | Revokes presented refresh token; idempotent |
| POST | `/api/v1/auth/forgot-password` | Always 200; sends email if account exists |
| POST | `/api/v1/auth/reset-password` | Single-use token |
| PATCH | `/api/v1/auth/change-password` | Requires current password; bumps token_version |
| GET | `/api/v1/auth/me` | Returns safe profile |
| GET | `/api/v1/auth/google`, `/google/callback` | OAuth2 authorization code + signed state |
| GET | `/api/v1/auth/telegram`, `/telegram/callback` | Telegram OIDC/JWKS verification |
| POST | `/api/v1/auth/verify-email` | Code hash, expiry, attempts |
| POST | `/api/v1/auth/resend-code` | Rate-limited |
| GET/PATCH | `/api/v1/users/me` | Profile update (name, phone, photo) |
| GET/POST/PATCH/DELETE | `/api/v1/users/me/addresses` | Address book |
| GET/POST/DELETE | `/api/v1/users/me/wishlist` | Wishlist (currently localStorage) |
| PATCH | `/api/v1/admin/users/{userId}/status` | ADMIN only; bumps token_version on suspend |

**Key flows**

- **Registration:** validate → normalize email → hash password (BCrypt cost 12 or Argon2id) → insert user with `token_version=0` → issue verification code (hashed) → publish `user.registered` → return `201 {message,email}`. Registration never starts a session; `verify-email` does. If email delivery is not configured, fail with `503 EMAIL_NOT_CONFIGURED`.
- **Login:** find by normalized email → constant-time password verify → check status/lock → reset failed attempts → create refresh token (random 48 bytes base64url, store SHA-256 hash) → issue access JWT (`sub`, `role`, `ver`, `iss`, `aud`, 15 min) → set httpOnly cookies.
- **Refresh rotation:** consume current token hash → if already revoked/rotated, revoke all active tokens for the user (reuse detection) → issue new pair.
- **Admin login:** `expectedRole=ADMIN` rejects non-admin accounts with 401 (do not reveal which factor failed).
- **Suspension:** set status, bump `token_version`, revoke all refresh tokens, publish `user.suspended`.

**Spring notes**

- `SecurityFilterChain` with stateless sessions, `OncePerRequestFilter` for JWT, `AuthenticationEntryPoint` returning the legacy error envelope.
- `PasswordEncoder` = `BCryptPasswordEncoder(12)` or `Argon2PasswordEncoder`.
- JWT: Nimbus `JwtEncoder`/`JwtDecoder` or `jjwt`; pin `HS256` (or RS256 with a JWKS endpoint if multiple services verify).
- Cookie settings: `HttpOnly`, `Secure` in production, `SameSite=Lax` dev / `Strict` prod, path `/`.
- Rate limits: Redis-backed Bucket4j filters keyed by IP+email for login/register/reset.
- OAuth: Spring Security OAuth2 Client; custom success handler that issues your own cookies, not Spring’s default session.
- Email verification/reset tokens: store only SHA-256 hashes; never log the raw token.
- `@Transactional` on use cases; unique constraint on `users.email` maps to 409 `EMAIL_IN_USE`.

**Dependencies:** notification-service (email), store-service (seller application), Redis (rate limits), PostgreSQL.

---

### 5.2 `store-service`

**Responsibility:** seller applications, stores, storefront profile/appearance, store categories/subcategories, collections, warehouses, plan display (not payment), store directory.

**Owns tables**

- `stores` (id, legacy_id, user_id unique, store_name, slug unique, description, tagline, announcement, theme, appearance jsonb, show_contact, avatar_url, cover_urls jsonb, subscription_plan, plan_expires_at, payment_method, onboarding_status, location, phone_number, verification_status, verified_at, category, pos_khqr jsonb, rating, review_count, timestamps)
- `seller_applications` (id, legacy_id, user_id, first_name, last_name, phone_number, province, primary_category, status, submitted_at, reviewed_by, reviewed_at, rejection_reason, admin_notes)
- `store_categories` (id, store_id, name, slug, description, image_url, visible, sort_order, unique(store_id, slug))
- `store_subcategories` (id, store_category_id, name, slug, visible, sort_order)
- `store_collections` (id, store_id, name, slug, description, cover_image, visible, sort_order, unique(store_id, slug))
- `store_collection_products` (collection_id, product_id, sort_order, primary key)
- `warehouses` (id, store_id, name, type, province, district, commune, address_line, notes, contact_name, phone_number, opening_hours, is_default, is_active, unique(store_id, name))
- `store_settings` (store_id, pickup_enabled, delivery_options jsonb, operating_hours jsonb, notification_preferences jsonb)

**API**

- Public: `GET /api/v1/stores`, `GET /api/v1/stores/{idOrSlug}`, `GET /api/v1/stores/{storeId}/categories`, `GET /api/v1/stores/{storeId}/collections`, `GET /api/v1/sellers` (directory).
- Seller: `GET /api/v1/sellers/my-stores`, `POST /api/v1/sellers/my-stores`, `GET/PUT /api/v1/sellers/my-stores/{storeId}/profile`, store category CRUD/reorder, collection CRUD, warehouse CRUD.
- Admin: `GET /api/v1/admin/sellers`, `GET /api/v1/sellers/apply`, `PATCH /api/v1/sellers/apply/{applicationId}`, `PATCH /api/v1/admin/stores/{storeId}/verification`.
- Internal: `GET /api/v1/internal/stores/{storeId}` (summary for other services), `GET /api/v1/internal/stores/by-user/{userId}`.

**Key flows**

- **Become a seller:** any authenticated user can apply; application starts `SUBMITTED`. Admin moves to `UNDER_REVIEW` → `APPROVED`/`REJECTED` with reason. Approval sets `stores.verification_status=VERIFIED`, `verified_at`, and emits `seller.approved` (auth promotes role to SELLER if needed).
- **Create store:** validate slug uniqueness (suffix `-2`, `-3`), default plan `STARTER`, onboarding `PENDING`. Free plan completes onboarding immediately; paid plans redirect to payment-service.
- **Ownership:** every `/my-stores/{storeId}` call verifies `store.userId == caller`; admin bypass only where explicitly allowed. Return 404 on mismatch.
- **Plan lapse:** `effectivePlan` is computed on read (`STARTER` if `planExpiresAt` is null/past). Do not rely on a cron.
- **Store rating:** consumes `review.aggregate.updated` and updates `stores.rating/review_count`.

**Spring notes**

- JSONB for `appearance`, `pos_khqr`, `delivery_options`; map with `@JdbcTypeCode(SqlTypes.JSON)` or a `String` + Jackson.
- Slug generation service with collision loop; unique index catches races.
- Use `@PreAuthorize("hasAnyRole('SELLER','ADMIN')")` plus service-level ownership checks.
- Cache public store detail in Redis (60s) and evict on `store.updated`.

**Dependencies:** auth (user/role), catalog (product counts), payment (plan status), review (rating), notification.

---

### 5.3 `catalog-service`

**Responsibility:** products, variants, images metadata, marketplace taxonomy, inventory reservation/release, search index.

**Owns tables**

- `products` (id, legacy_id, store_id, seller_user_id, seller_name, store_name, name, slug unique, description, price numeric, compare_at_price, category, subcategory, store_category_id, store_subcategory_id, location, image_url, thumbnail_url, status, rating, review_count, stock, sold_count, warehouse_id, timestamps, search_vector tsvector)
- `product_images` (id, product_id, url, thumbnail_url, sort_order)
- `product_variants` (id, product_id, label, image_url, sort_order)
- `categories` (id, slug unique, name, parent_id, sort_order, visible)
- `inventory_reservations` (id, order_id, status, expires_at, created_at)
- `inventory_reservation_lines` (reservation_id, product_id, quantity, unit_price)
- `product_views` (optional analytics: product_id, counted_at)

**API**

- Public: `GET /api/v1/products` (page, limit, search, category, subcategory, storeId, minPrice, maxPrice, sort, inStock), `GET /api/v1/products/{idOrSlug}`, `GET /api/v1/products/{id}/image`, `GET /api/v1/categories`.
- Seller: `GET /api/v1/products/mine`, `POST /api/v1/products`, `PATCH /api/v1/products/{id}`, `DELETE /api/v1/products/{id}` (archive), `PATCH /api/v1/products/{id}/stock`.
- Admin: `PATCH /api/v1/admin/products/{id}/status`, `GET /api/v1/admin/products`.
- Internal: `GET /api/v1/internal/products/{id}`, `POST /api/v1/internal/products/batch`, `POST /api/v1/internal/inventory/reservations`, `DELETE /api/v1/internal/inventory/reservations/{id}`, `POST /api/v1/internal/inventory/release`.

**Key flows**

- **Create/update:** ownership check (`seller_user_id == caller`) unless admin; slug uniqueness; image URL validation; price ≥ 0; stock ≥ 0; publish `product.created/updated`; index asynchronously.
- **Reservation:** single SQL statement per line:

```sql
UPDATE products
SET stock = stock - :qty,
    sold_count = sold_count + :qty,
    updated_at = now()
WHERE id = :productId
  AND status = 'ACTIVE'
  AND stock >= :qty
RETURNING id, name, price, image_url, seller_user_id, seller_name, store_name;
```

If a line affects 0 rows, roll back all prior lines in the same transaction and return 409 `INSUFFICIENT_STOCK` with `available`/`requested`. This is the equivalent of the current `findOneAndUpdate` guard.
- **Release:** add stock back and decrement `sold_count`; idempotent by reservation line status.
- **Delete:** archive (`status=ARCHIVED`) rather than hard delete if the product appears in orders. Block/handle open-order cases with an explicit policy.
- **Rating:** consumes `review.aggregate.updated`; updates `products.rating/review_count` and search index.

**Spring notes**

- `@Transactional` around reservation; use `@Modifying @Query` with the conditional update.
- Pessimistic locking is **not** needed for the conditional update; it is atomic.
- Search: OpenSearch repository; on failure fall back to a JPA `Specification` query.
- Image endpoint: if media-service is present, redirect to CDN; keep `/image` for compatibility.
- Use `@EntityGraph`/projections for list endpoints to avoid N+1.

**Dependencies:** store (ownership/name snapshot), media (images), review (ratings), search, order (reservation calls).

---

### 5.4 `cart-service`

**Responsibility:** one server-side cart per user, line validation, summary calculation.

**Owns tables**

- `carts` (id, user_id unique, created_at, updated_at)
- `cart_items` (id, cart_id, product_id, quantity, unique(cart_id, product_id))

**API**

| Method | Path | Notes |
|---|---|---|
| GET | `/api/v1/cart` | Prices/stock enriched from catalog |
| POST | `/api/v1/cart/items` | `{ productId, quantity }` |
| PATCH | `/api/v1/cart/items/{itemId}` | `{ quantity }` |
| DELETE | `/api/v1/cart/items/{itemId}` | |
| DELETE | `/api/v1/cart/clear` | Literal path before `/{itemId}` |
| Internal | `GET /api/v1/internal/carts/{userId}`, `DELETE /internal/carts/{userId}` | For checkout |

**Key flows**

- Add: load product from catalog; require `ACTIVE` and `stock > 0`; merge duplicates; reject `requested > stock` with 409 `INSUFFICIENT_STOCK`.
- Response: fetch products in one batch, drop deleted lines, compute subtotal, delivery fee (`free ≥ $50`, else `$3.50`), total, item count.
- Clear: used by order-service after successful checkout; idempotent.
- Guest cart: current client keeps it in localStorage and reconciles on sign-in. Keep that behavior; optionally add server-side guest carts later (requires `guest_id` and merge endpoint).

**Spring notes**

- Redis cache for cart responses with short TTL; invalidate on writes.
- Batch product lookup via `POST /internal/products/batch` to avoid N+1.
- Do not store price in `cart_items`; price is always fetched.

**Dependencies:** catalog.

---

### 5.5 `order-service`

**Responsibility:** order aggregate, checkout orchestration, lifecycle state machine, buyer/seller/admin order views, delivery info, status history.

**Owns tables**

- `orders` (id, legacy_id, order_number unique, buyer_id, buyer_name, buyer_phone, payment_method, payment_status, payment_tran_id, order_status, subtotal, delivery_fee, discount_amount, tax_amount, total_amount, channel, pos_register_id, pos_shift_id, cashier_id, cashier_name, cash_received, change_given, is_voided, void_reason, refund_status, refunded_amount, created_at, updated_at)
- `order_items` (id, order_id, product_id, product_name, product_image, seller_id/store_id, seller_user_id, seller_name, store_name, unit_price, quantity, subtotal)
- `delivery_info` (order_id PK, full_name, phone, province, city, address, note)
- `order_status_history` (id, order_id, status, at, by_role, by_user_id, note)
- `order_sagas` (id, order_id unique, state, idempotency_key, attempts, last_error, created_at, updated_at)
- `processed_events` (event_id unique, consumer, processed_at)

**API**

| Method | Path | Notes |
|---|---|---|
| POST | `/api/v1/orders` | `Idempotency-Key` optional (recommended); items optional (uses cart) |
| GET | `/api/v1/orders/my-orders` | Page/limit |
| GET | `/api/v1/orders/{idOrNumber}` | Owner only; 404 otherwise |
| PATCH | `/api/v1/orders/{id}/status` | `{ status, note }`; lifecycle policy |
| GET | `/api/v1/orders/seller` | Seller’s lines with `myItems`, `myTotal`, `availableActions` |
| GET | `/api/v1/sellers/my-stores/{storeId}/orders` | Seller store view |
| GET | `/api/v1/sellers/my-stores/{storeId}/customers` | Distinct buyers, aggregates |
| GET | `/api/v1/sellers/my-stores/{storeId}/customers/{customerId}` | Customer detail |
| GET | `/api/v1/admin/orders` | Admin monitoring |
| Internal | `GET /internal/orders/{id}`, `POST /internal/orders/{id}/mark-paid`, `POST /internal/orders/{id}/refund` | For payment/payout/review |

**State machine (must match legacy)**

```text
PENDING ──seller/admin accept──► CONFIRMED ──ship──► SHIPPED ──deliver──► DELIVERED
   │                                │
   └──buyer/seller/admin cancel─────┴──seller/admin cancel──► CANCELLED
```

- Terminal: `DELIVERED`, `CANCELLED`.
- `CANCELLED` releases stock; if paid, triggers refund.
- `DELIVERED` + COD → `payment_status=PAID`.
- `CANCELLED` + PAID → `payment_status=REFUNDED`.
- Any transition appends a history row with actor and note; emit the corresponding event.

**Checkout orchestration**

1. Acquire idempotency record; if replay, return stored response.
2. Determine lines (request items or cart). Merge duplicates.
3. Call catalog reservation (all lines in one transaction). On failure, return 409 and do not persist.
4. Persist order + items + delivery + initial history in one local transaction.
5. Clear cart (best effort, idempotent).
6. If `ABA_PAYWAY`, call payment-service to create an intent; return QR/status. If `COD`, return the order immediately.
7. Emit `order.created`; start a timeout job for unpaid gateway orders.

**Spring notes**

- Use a `@Transactional` application service; never call HTTP inside the DB transaction if avoidable. The current design reserves stock before order insert; in the target, create a `PENDING` order first with a saga record, then reserve, then confirm — or reserve first and persist. Choose one and make compensation explicit. Recommended: **create order `PENDING` + items snapshot from a catalog quote**, then reserve; on failure mark `CANCELLED`/delete draft and release. This avoids orphan reservations if the DB insert fails.
- Implement the lifecycle as a sealed `OrderStatus` enum + `OrderTransitionPolicy` with `canTransition(from, to, actor)`.
- Use `@Version` optimistic locking on orders to prevent concurrent status updates.
- `order_number` format: `KC-YYMMDD-XXXXXX` (keep for compatibility).
- 404 for cross-tenant, never 403.
- `processed_events` + `@Transactional` listener for `payment.succeeded` idempotency.

**Dependencies:** catalog (reserve/release, snapshots), cart (checkout), payment (intent), notification, store (seller/store names optional).

---

### 5.6 `payment-service`

**Responsibility:** ABA PayWay integration, payment intents, status polling, webhook settlement, refunds, seller subscription payments, POS KHQR transactions.

**Owns tables**

- `payment_intents` (id, order_id, idempotency_key unique, amount, currency, method, status, created_at, expires_at)
- `payment_attempts` (id, intent_id, tran_id unique, provider, request_payload jsonb, response_payload jsonb, status, created_at)
- `payway_transactions` (id, tran_id unique, order_id/subscription_id, amount, currency, status, paid_at, raw_callback jsonb)
- `refunds` (id, payment_id, order_id, amount, reason, status, provider_ref, created_at, completed_at)
- `subscription_payments` (id, legacy_id, store_id, user_id, plan, amount, currency, status, tran_id unique, period_start, period_end, paid_at, created_at)
- `plan_prices` (plan PK, amount, period_days, active) — seeded, not editable by request
- `pos_khqr_transactions` (id, store_id, tran_id unique, amount, currency, status, qr_string, paid_at, raw_payload jsonb)
- `processed_events` (event_id unique, consumer)

**API**

| Method | Path | Notes |
|---|---|---|
| POST | `/api/v1/payments/aba-payway/checkout` | Buyer; creates/returns QR for an order |
| GET | `/api/v1/payments/aba-payway/status/{orderId}` | Poll; verifies with PayWay; idempotent settle |
| POST | `/api/v1/payments/aba-payway/callback` | Public webhook; no cookie; signature/status verification |
| GET | `/api/v1/payments/{paymentId}` | Owner/admin |
| POST | `/api/v1/payments/{paymentId}/refund` | Admin/system |
| POST | `/api/v1/subscriptions/checkout` | Seller plan purchase |
| POST | `/api/v1/subscriptions/upgrade` | Plan change |
| GET | `/api/v1/subscriptions/payments/{paymentId}/status` | Poll |
| GET | `/api/v1/subscriptions/{storeId}` | Current plan + effective plan |
| GET | `/api/v1/subscriptions/{storeId}/payments` | Billing history |
| POST | `/api/v1/subscriptions/payments/{paymentId}/simulate` | Dev profile only; 404 in prod |
| POST | `/api/v1/internal/payments` | Order-service creates intent |
| GET | `/api/v1/admin/subscription-payments` | Admin list |

**PayWay integration details (preserve)**

- Base URL defaults to `https://checkout-sandbox.payway.com.kh`; production is explicit opt-in.
- USD only; `currency=KHR` is rejected by this merchant.
- `tran_id` is max 20 chars, generated per attempt (`KC` + base36 timestamp + random hex, uppercase, truncated).
- Request hash is HMAC-SHA512 over the exact field order, base64-encoded; `req_time` is UTC `YYYYMMDDHHmmss`.
- KHQR purchase returns JSON (`qrString`, `qrImage`, `abapay_deeplink`), not a redirect.
- QR lifetime 30 minutes.
- Webhook may be form-encoded; accept both JSON and form.
- Status code `"00"` is success; codes can arrive as string or number.
- Never log merchant credentials, full request signatures, or raw card data.

**Settlement flow**

```text
createIntent(order) -> PayWay purchase -> store attempt(tranId) -> return QR
poll/callback -> verify status -> if paid and not settled:
    UPDATE payway_transactions SET status='PAID' WHERE tran_id=? AND status<>'PAID' (0 rows = already settled)
    publish payment.succeeded (outbox)
    order-service marks paid; store-service extends plan; notification sends receipt
```

**Refund flow**

- Validate refundable amount (≤ paid − already refunded).
- Create `refunds` row `PENDING`, call provider (or mark manual), on success publish `payment.refunded`.
- Order-service sets `refund_status`/`refunded_amount`; payout-service reverses the payable line.

**Spring notes**

- Use `RestClient`/`WebClient` with timeouts; sign with `Mac.getInstance("HmacSHA512")`.
- Separate `PaywayClient` (provider protocol) from `PaymentApplicationService` (domain), mirroring the current `payway.gateway.ts` separation.
- Webhook controller must be excluded from JWT auth but protected by provider verification + IP allowlist where available.
- Store raw callbacks in JSONB for audit/replay, but redact secrets.
- `@Transactional` + outbox for settle; return 200 quickly, process side effects asynchronously.

**Dependencies:** order (validation/mark paid), store (plan update), promotion (slide payment), notification, PayWay.

---

### 5.7 `payout-service`

**Responsibility:** seller payout accounts, commission settings, payable balances, payout creation/approval, mark paid/cancel, payout history.

**Owns tables**

- `payout_accounts` (id, legacy_id, store_id unique, user_id, method, bank_name, account_name, account_number, phone, khqr_image_url, status, verified_at, verified_by, rejection_reason)
- `platform_settings` (id, key unique, commission_rate, payout_schedule, payout_weekday, hold_days, minimum_payout, updated_by, updated_at)
- `seller_payouts` (id, legacy_id, payout_number unique, store_id, store_name, user_id, amount, currency, commission_rate, gross_sales, commission_total, account_snapshot jsonb, status, created_by, reference, proof_url, note, paid_at, paid_by, cancelled_at, cancel_reason, created_at)
- `payout_lines` (id, payout_id, order_id, order_number, payment_method, collected_by, delivered_at, gross, refunded, commission, net)
- `payable_ledger` (id, store_id, order_id, seller_user_id, gross, commission, net, status, available_at, created_at) — event-driven accrual
- `processed_events`

**API**

- `GET /api/v1/payouts/settings`
- `GET /api/v1/payouts/my-stores/{storeId}` (summary: available, pending, paid, next date)
- `PUT /api/v1/payouts/my-stores/{storeId}/account`
- Admin: `GET /admin/balances`, `PUT /admin/settings`, `GET /admin/accounts`, `PATCH /admin/accounts/{id}`, `GET /admin/payouts`, `POST /admin/payouts`, `POST /admin/payouts/run-due`, `POST /admin/payouts/{id}/paid`, `POST /admin/payouts/{id}/cancel`
- `GET /api/v1/payouts/{payoutId}` (owner/admin)

**Key flows**

- **Accrual:** on `order.delivered`, create ledger lines per seller:
  - online payment (KhmerCraft collected): `net = gross − commission` (positive)
  - COD (seller collected): `net = −commission` (negative)
  - POS: excluded from marketplace settlement.
  - `available_at = delivered_at + hold_days`.
- **Create payout:** select available ledger lines for a store, above `minimum_payout`, not already in a PENDING/PAID payout; snapshot account and commission; insert payout + lines; mark lines `ACTIVE`. The partial unique index on `payout_lines(order_id) WHERE status = 'ACTIVE'` prevents double payment (see §21.1).
- **Mark paid:** record reference/proof, set `paid_at/paid_by`, mark lines `ACTIVE`, publish `payout.paid`.
- **Cancel:** release lines back to `AVAILABLE`, publish `payout.cancelled`.
- **Account change:** any seller edit resets status to `PENDING_VERIFICATION`; admin verifies.
- **Settings change:** only affects future payouts; existing lines keep their commission snapshot.

**Spring notes**

- Use a `LedgerEntry` entity with `@Version` and a partial unique index (Postgres) for active payouts.
- Monetary fields `BigDecimal`/minor units; never float.
- `run-due` is an admin-triggered batch; also expose a scheduled job behind a flag.
- Idempotency on `order.delivered` via `(order_id, seller_user_id)` unique ledger key.

**Dependencies:** order (delivered events), payment (refund events), store (account/name), notification.

---

### 5.8 `promotion-service`

**Responsibility:** homepage campaigns, hero/brand-ad slides, seller slide applications, admin review/reorder/status, slide payment.

**Owns tables**

- `promotion_campaigns` (id, title, theme, kicker, description, banner_image_url, start_date, end_date, is_free, free_days, daily_rate, status, timestamps)
- `promotion_slides` (id, legacy_id, is_house, placement, sort_order, store_id, store_name, store_slug, seller_user_id, campaign_id, campaign_title, theme, badge, title, subtitle, image_url, target_type, target_id, target_url, button_text, start_date, end_date, days, free_days, billable_days, daily_rate, total_price, payment_id, is_paid, paid_at, status, rejection_reason, reviewed_at, reviewed_by, timestamps)
- `promotion_slide_payments` (if not delegated entirely to payment-service)

**API**

- Public: `GET /api/v1/promotions/active?placement=HERO|BRAND_ADS`, `GET /api/v1/promotions/campaigns`.
- Seller: `POST /slides/apply`, `GET /slides/my`, `PATCH /slides/{id}`, `POST /slides/{id}/submit`, `DELETE /slides/{id}`, `POST /slides/{id}/pay`.
- Admin: campaign CRUD, `GET /admin/slides`, `PATCH /admin/slides/{id}/review`, `PUT /admin/slides/reorder`, `POST /admin/slides`, `PATCH /admin/slides/{id}`, `PATCH /admin/slides/{id}/status`, `DELETE /admin/slides/{id}`.

**Key flows**

- Seller creates a slide → `PENDING_APPROVAL` (or `DRAFT` if saved) → submits → admin approves/rejects.
- Free days + billable days + daily rate → total price; `POST /pay` creates a payment intent in payment-service; on `payment.succeeded`, mark paid and eligible.
- Public active slides: status `APPROVED`, date window current, ordered by `sort_order`.
- Reorder is placement-scoped and transactional.
- Expiry job moves past-end-date slides to `EXPIRED` and publishes an event.

**Dependencies:** payment, store, media, notification, gateway/home cache.

---

### 5.9 `review-service`

**Responsibility:** verified-purchase reviews, product review lists, seller replies, flags, moderation, rating aggregates.

**Owns tables**

- `reviews` (id, legacy_id, buyer_id, buyer_name, store_id, product_id, product_name, order_id, order_item_product_id, rating, comment, verified_purchase, moderation_status, seller_response, is_flagged, created_at, updated_at, unique(buyer_id, order_id, product_id))
- `review_images` (id, review_id, url)
- `review_replies` (id, review_id, author_user_id, author_role, text, created_at) — supports future multi-reply; current single `seller_response` can map to the latest reply
- `review_flags` (id, review_id, reported_by, reason, status, created_at)

**API**

- `POST /api/v1/reviews` — buyer; eligibility checks.
- `GET /api/v1/products/{productId}/reviews` — public, paged.
- `GET /api/v1/sellers/my-stores/{storeId}/reviews` — owner.
- `POST /api/v1/sellers/my-stores/{storeId}/reviews/{reviewId}/reply` — owner.
- `POST /api/v1/sellers/my-stores/{storeId}/reviews/{reviewId}/flag` — owner.
- Admin moderation endpoints (optional in phase 1).

**Key flows**

- Create: order must exist, belong to buyer, contain product, be `DELIVERED`; one review per buyer/order/product. `verified_purchase=true` computed.
- Recompute aggregates from approved reviews (average rounded to 1 decimal, count); publish `review.aggregate.updated` for catalog/store/search.
- Reply: only the store owner; store the response and publish `review.replied` (notification to buyer).
- Moderation: `PENDING/APPROVED/REJECTED`; default `APPROVED` today, but build the queue for admin.
- Flag: seller can flag; admin reviews; never auto-delete.

**Spring notes**

- Unique constraint backstops the duplicate check.
- Aggregate recomputation can be a SQL `AVG/COUNT` query or an event-sourced projection; keep it consistent.
- Review list response should not expose buyer email/phone.

**Dependencies:** order (eligibility), catalog/store (aggregate updates), notification.

---

### 5.10 `notification-service`

**Responsibility:** transactional email, in-app notifications, templates, delivery logs.

**Owns tables**

- `notifications` (id, user_id, type, title, body, data jsonb, read_at, created_at)
- `email_templates` (id, code unique, subject, html, text, locale)
- `email_logs` (id, to_email, template_code, status, provider_message_id, error, sent_at)
- `notification_preferences` (user_id, type, email_enabled, in_app_enabled)
- `outbox` / `processed_events`

**API**

- `GET /api/v1/notifications` (current user)
- `PATCH /api/v1/notifications/{id}/read`
- `PATCH /api/v1/notifications/read-all`
- Internal: `POST /internal/emails` (template + variables), `POST /internal/notifications`.
- Admin: resend/list email logs (optional).

**Key flows**

- Consume events → render template → send via SMTP (JavaMailSender) with retry/backoff → log result.
- In-app notifications are persisted and pushed to the UI via polling initially; WebSocket/SSE later.
- Respect preferences; critical transactional email (password reset, verification) bypasses marketing preferences.
- Never block the producing transaction; consume asynchronously.

**Spring notes**

- `@RabbitListener`/`@KafkaListener` with manual ack, retry, DLQ.
- Thymeleaf/Freemarker templates; plain-text fallback.
- Idempotency by `eventId + templateCode`.
- SMTP config mirrors current env: host, port 587/465, user, password, from.

---

### 5.11 `support-service`

**Responsibility:** seller support cases, admin replies, disputes/complaints workflow.

**Owns tables**

- `support_cases` (id, legacy_id, store_id, seller_user_id, case_number unique, subject, category, description, priority, status, created_at, updated_at)
- `support_messages` (id, case_id, sender_user_id, sender_role, sender_name, text, created_at)
- `disputes` (id, order_id, buyer_id, store_id, reason, status, resolution, refund_amount, opened_at, resolved_at, resolved_by)
- `dispute_notes` (id, dispute_id, author_user_id, author_role, note, created_at)

**API**

- Seller: `GET/POST /api/v1/sellers/my-stores/{storeId}/support-cases`, `POST .../{caseId}/reply`.
- Admin: case queue, reply, change status, dispute list/detail/resolve.
- Internal: `POST /internal/disputes` from order/payment.

**Key flows**

- Case number generation; statuses `OPEN → IN_PROGRESS → WAITING_FOR_SELLER → RESOLVED/CLOSED`.
- Admin reply notifies seller; seller reply notifies admin.
- Dispute resolution can trigger refund via payment-service and order status update; use a saga, not direct DB writes.

**Dependencies:** order, payment, notification, auth.

---

### 5.12 `pos-service`

**Responsibility:** in-store registers, shifts, cash drawer, POS orders, refunds, voids, reports, KHQR.

**Owns tables**

- `pos_registers` (id, store_id, name, register_number, location, status, current_shift_id, current_cashier_id, settings jsonb, unique(store_id, register_number))
- `pos_shifts` (id, store_id, seller_user_id, register_id, register_name, cashier_id/name, status, opened_at, closed_at, starting_cash, cash_sales, khqr_sales, total_sales, cash_in, cash_out, refunds_total, returns_count, voids_count, expected_cash, actual_cash, variance, notes, timestamps)
- `pos_cash_movements` (id, shift_id, type, amount, reason, created_at, cashier_name)
- `pos_orders` (or reuse order-service with `channel=POS`; recommended: create via order-service with POS metadata)
- `pos_refunds` (id, store_id, order_id, order_number, refund_number unique, register_id, shift_id, cashier, total, reason, method, status, items jsonb, timestamps)
- `pos_khqr_transactions` (owned by payment-service, or here with a payment reference)

**API**

- Registers: `GET/POST /my-stores/{storeId}/pos/registers`, `PATCH .../{registerId}`
- Shifts: `GET /shift`, `POST /shift/open`, `POST /shift/close`, `POST /shift/cash-movement`, `GET /shifts`
- Orders: `POST /pos/orders`, `GET /pos/orders`, `POST /pos/orders/{orderId}/refund`, `POST /pos/orders/{orderId}/void`, `GET /pos/refunds`, `GET /pos/reports`
- KHQR: `GET/PUT /pos/khqr/settings`, `POST /pos/khqr/generate`, `GET /pos/khqr/check/{tranId}`, `POST /pos/khqr/simulate/{tranId}` (dev only)

**Key flows**

- Open shift: one open shift per register/cashier (unique partial index); snapshot starting cash.
- POS order: validate stock, create order (channel `POS`) with cash/khqr payment, update shift totals; cash sale computes change.
- Refund: validate items/quantity/amount; optionally return to inventory; update shift refunds; emit event.
- Void: only allowed per policy; reverses totals and stock.
- Close shift: compute expected cash = starting + cash sales + cash in − cash out − refunds; compare actual; variance.
- KHQR: generate from store’s Bakong account; poll/check; simulation dev-only.

**Spring notes**

- Offline tolerance is a future concern; design commands to be idempotent and timestamped.
- Use `@Version` on shifts to avoid double-close.
- POS sales are **not** part of marketplace settlement (current rule). Do not emit payout ledger lines for `channel=POS`.

**Dependencies:** catalog (stock), order (POS orders), payment (KHQR), store (settings).

---

### 5.13 `admin-service`

**Responsibility:** back-office BFF: dashboards, cross-domain read models, audits, settings that are not owned by a domain service, admin actions.

**Owns tables**

- `admin_users` (if admin identities are separate; otherwise role on auth `users`)
- `audit_logs` (id, actor_user_id, action, target_type, target_id, before jsonb, after jsonb, ip, user_agent, created_at)
- `admin_read_models` (dashboard snapshots, daily rollups — or delegate to analytics-service)
- `platform_content` (optional: homepage copy, footer, announcements)

**API**

- `GET /api/v1/admin/overview` — aggregate counts/revenue from analytics/read models.
- `GET /api/v1/admin/sellers`, `GET /api/v1/admin/stores`, `GET /api/v1/admin/products`, `GET /api/v1/admin/orders`, `GET /api/v1/admin/reviews`, `GET /api/v1/admin/payments`, `GET /api/v1/admin/transactions`, `GET /api/v1/admin/payouts`, `GET /api/v1/admin/promotions`, `GET /api/v1/admin/subscriptions`, `GET /api/v1/admin/complaints`, `GET /api/v1/admin/activity-logs`, `GET /api/v1/admin/notifications`, `GET /api/v1/admin/analytics`, `GET /api/v1/admin/reports`.
- `PATCH /api/v1/admin/users/{userId}/status` — delegates to auth.
- `PATCH /api/v1/admin/sellers/apply/{id}` — delegates to store.
- `PATCH /api/v1/admin/products/{id}/status` — delegates to catalog.
- `PUT /api/v1/admin/payouts/settings` — delegates to payout.
- `PUT /api/v1/admin/settings` — commission, delivery, plan pricing, feature flags.

**Key flows**

- Admin actions are commands to the owning service; admin-service does not write another service’s DB.
- Every action writes an audit log with before/after.
- Dashboard reads from analytics read models or cached fan-out; degrade gracefully if a service is down.
- Reports are async jobs: request → job id → poll/download.

**Spring notes**

- Use `WebClient`/Feign with circuit breakers for fan-out.
- Cache dashboard snapshots (30–60s) in Redis.
- `@PreAuthorize("hasRole('ADMIN')")` at the controller and method level.

---

### 5.14 `media-service`

**Responsibility:** image upload, validation, resizing, thumbnails, storage, deletion.

**Owns tables**

- `media_assets` (id, owner_user_id, owner_type, owner_id, original_key, variants jsonb, content_type, size_bytes, width, height, status, created_at)
- `media_variants` (id, asset_id, kind, key, url, width, height, size_bytes)

**API**

- `POST /api/v1/media` (multipart or base64)
- `DELETE /api/v1/media/{id}`
- `GET /api/v1/media/{id}` (metadata)
- Internal: `POST /internal/media/from-data-uri` for migration.

**Key flows**

- Validate MIME (`image/jpeg`, `image/png`, `image/webp`), size (≤ 5 MB), dimensions.
- Strip EXIF, resize to max 640 (product) / 220 (thumbnail), quality 70, upload to S3/MinIO.
- Return CDN URLs. Never store base64 in Postgres.
- Delete: soft-delete asset, remove objects asynchronously; products referencing it fall back to placeholder.

**Dependencies:** S3/MinIO, CDN, catalog/store.

---

### 5.15 `analytics-service`

**Responsibility:** event-driven sales/order/user facts, seller and admin dashboards, exports.

**Owns tables**

- `fact_sales` — one row per order line; canonical columns in §21.6
- `fact_payments` (payment_id, order_id, method, status, amount, paid_at)
- `fact_users` (user_id, role, registered_at, status)
- `dim_store`, `dim_product`, `dim_date`
- `daily_rollups` (per store per day; §21.6), plus a platform-level rollup view
- `report_jobs` (id, type, params, status, file_url, requested_by, created_at, completed_at)

**API**

- `GET /api/v1/sellers/my-stores/{storeId}/analytics?from=&to=`
- `GET /api/v1/admin/analytics`, `/admin/reports`
- `POST /api/v1/admin/reports` (async job), `GET /api/v1/admin/reports/{jobId}`

**Key flows**

- Consume `order.*`, `payment.*`, `review.*`, `product.*`, `user.*`; upsert facts idempotently.
- Roll up nightly/hourly; serve queries from rollups.
- Exports: CSV/XLSX to S3 with signed URL.

**Spring notes**

- Start with PostgreSQL materialized views; move to ClickHouse only if volume justifies it.
- Rebuild projections from event replay when possible.

---

### 5.16 `share-service` (or edge BFF)

**Responsibility:** server-rendered Open Graph preview pages for products and stores.

**API**

- `GET /api/v1/share/product/{id}`
- `GET /api/v1/share/store/{idOrSlug}?category=&sub=`

**Key flows**

- Fetch product/store summary from catalog/store; render HTML with OG tags; `X-Robots-Tag: noindex`, `Referrer-Policy: no-referrer`, `Cache-Control: public, max-age=300`.
- Missing/archived/not-ready → 404 generic page, short cache; never reveal why.
- This can be implemented in the gateway (Spring WebFlux + Thymeleaf) or as a tiny service. Keep it out of catalog/store to avoid coupling HTML to domain APIs.

---

## 6. Data model and schema design

### 6.1 ID and audit strategy

| Concern | Recommendation |
|---|---|
| Primary keys | `UUID` (v7 preferred) generated in the application or DB |
| Legacy reference | `legacy_id VARCHAR(24)` unique, nullable, indexed; drop after cutover |
| Audit | `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`, `updated_at TIMESTAMPTZ NOT NULL DEFAULT now()`; `created_by`, `updated_by` where actions matter |
| Optimistic locking | `version BIGINT NOT NULL DEFAULT 0` on aggregates (orders, stores, shifts, payouts) |
| Soft delete | Status columns (`ARCHIVED`, `SUSPENDED`, `CANCELLED`) rather than `deleted_at`, except media/assets |
| Money | `NUMERIC(14,2)` + optional `*_minor BIGINT`; never `FLOAT`/`DOUBLE` |
| Enums | `VARCHAR` + `CHECK` constraint or a lookup table; avoid native Postgres enums for evolvability |
| JSON | `JSONB` for provider payloads, appearance, settings; validate with Jackson DTOs |

### 6.2 Representative DDL

The following is a **starting point**, not a complete migration. Each service owns its own Flyway migration history.

#### auth-service

```sql
CREATE TABLE users (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    name VARCHAR(100) NOT NULL,
    email VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    phone VARCHAR(30),
    telegram_id VARCHAR(64) UNIQUE,
    role VARCHAR(20) NOT NULL CHECK (role IN ('BUYER','SELLER','ADMIN')),
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','SUSPENDED')),
    email_verified BOOLEAN NOT NULL DEFAULT FALSE,
    token_version INT NOT NULL DEFAULT 0,
    failed_login_attempts INT NOT NULL DEFAULT 0,
    locked_until TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_users_email ON users (lower(email));
CREATE INDEX ix_users_role_status ON users (role, status);

CREATE TABLE refresh_tokens (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash CHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    replaced_by UUID,
    user_agent VARCHAR(255),
    ip VARCHAR(45),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_refresh_user ON refresh_tokens (user_id, expires_at);

CREATE TABLE password_reset_tokens (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash CHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE email_verification_codes (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code_hash CHAR(64) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE user_addresses (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    full_name VARCHAR(120) NOT NULL,
    phone VARCHAR(30) NOT NULL,
    province VARCHAR(80) NOT NULL,
    city VARCHAR(80) NOT NULL,
    address VARCHAR(300) NOT NULL,
    note VARCHAR(300),
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_address_default ON user_addresses (user_id) WHERE is_default;

CREATE TABLE wishlist_items (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    product_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (user_id, product_id)
);
```

#### store-service

```sql
CREATE TABLE stores (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    user_id UUID NOT NULL UNIQUE,
    store_name VARCHAR(160) NOT NULL,
    slug VARCHAR(180) NOT NULL UNIQUE,
    store_description TEXT,
    store_tagline VARCHAR(160),
    announcement VARCHAR(120),
    theme VARCHAR(20) NOT NULL DEFAULT 'FOREST',
    appearance JSONB,
    show_contact BOOLEAN NOT NULL DEFAULT FALSE,
    avatar_url TEXT,
    cover_urls JSONB NOT NULL DEFAULT '[]',
    subscription_plan VARCHAR(20) NOT NULL DEFAULT 'STARTER'
        CHECK (subscription_plan IN ('STARTER','STANDARD','PREMIUM')),
    plan_expires_at TIMESTAMPTZ,
    payment_method VARCHAR(20),
    onboarding_status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (onboarding_status IN ('PENDING','COMPLETED')),
    location VARCHAR(160),
    phone_number VARCHAR(30),
    verification_status VARCHAR(20) NOT NULL DEFAULT 'UNVERIFIED'
        CHECK (verification_status IN ('UNVERIFIED','PENDING','VERIFIED')),
    verified_at TIMESTAMPTZ,
    category VARCHAR(80),
    pos_khqr JSONB,
    rating NUMERIC(2,1) NOT NULL DEFAULT 0,
    review_count INT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_stores_verification ON stores (verification_status);
CREATE INDEX ix_stores_rating ON stores (rating DESC);

CREATE TABLE seller_applications (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    user_id UUID NOT NULL,
    first_name VARCHAR(60) NOT NULL,
    last_name VARCHAR(60) NOT NULL,
    phone_number VARCHAR(30) NOT NULL,
    province VARCHAR(60) NOT NULL,
    primary_category VARCHAR(80) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'SUBMITTED'
        CHECK (status IN ('DRAFT','SUBMITTED','UNDER_REVIEW','APPROVED','REJECTED','SUSPENDED')),
    submitted_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_by UUID,
    reviewed_at TIMESTAMPTZ,
    rejection_reason VARCHAR(500),
    admin_notes VARCHAR(2000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_applications_queue ON seller_applications (status, submitted_at);

CREATE TABLE store_categories (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    name VARCHAR(80) NOT NULL,
    slug VARCHAR(100) NOT NULL,
    description VARCHAR(500),
    image_url TEXT,
    visible BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (store_id, slug)
);

CREATE TABLE store_subcategories (
    id UUID PRIMARY KEY,
    store_category_id UUID NOT NULL REFERENCES store_categories(id) ON DELETE CASCADE,
    name VARCHAR(80) NOT NULL,
    slug VARCHAR(100) NOT NULL,
    visible BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order INT NOT NULL DEFAULT 0,
    UNIQUE (store_category_id, slug)
);

CREATE TABLE store_collections (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    name VARCHAR(100) NOT NULL,
    slug VARCHAR(120) NOT NULL,
    description VARCHAR(1000),
    cover_image TEXT,
    visible BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (store_id, slug)
);

CREATE TABLE store_collection_products (
    collection_id UUID NOT NULL REFERENCES store_collections(id) ON DELETE CASCADE,
    product_id UUID NOT NULL,
    sort_order INT NOT NULL DEFAULT 0,
    PRIMARY KEY (collection_id, product_id)
);

CREATE TABLE warehouses (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    name VARCHAR(80) NOT NULL,
    type VARCHAR(20) NOT NULL DEFAULT 'SHOP'
        CHECK (type IN ('SHOP','STORAGE','HOME','PICKUP_POINT')),
    province VARCHAR(80) NOT NULL,
    district VARCHAR(80),
    commune VARCHAR(80),
    address_line VARCHAR(200),
    notes VARCHAR(300),
    contact_name VARCHAR(100),
    phone_number VARCHAR(30),
    opening_hours VARCHAR(120),
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (store_id, name)
);
CREATE UNIQUE INDEX ux_warehouse_default ON warehouses (store_id) WHERE is_default AND is_active;
```

#### catalog-service

```sql
CREATE TABLE categories (
    id UUID PRIMARY KEY,
    parent_id UUID REFERENCES categories(id),
    slug VARCHAR(120) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    sort_order INT NOT NULL DEFAULT 0,
    visible BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE products (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    store_id UUID NOT NULL,
    seller_user_id UUID NOT NULL,
    seller_name VARCHAR(160) NOT NULL,
    store_name VARCHAR(160),
    name VARCHAR(200) NOT NULL,
    slug VARCHAR(220) NOT NULL UNIQUE,
    description VARCHAR(4000) NOT NULL DEFAULT '',
    price NUMERIC(14,2) NOT NULL CHECK (price >= 0),
    compare_at_price NUMERIC(14,2) CHECK (compare_at_price >= 0),
    category VARCHAR(120) NOT NULL,
    subcategory VARCHAR(120),
    store_category_id UUID,
    store_subcategory_id UUID,
    location VARCHAR(160),
    image_url TEXT,
    thumbnail_url TEXT,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE','DRAFT','ARCHIVED')),
    rating NUMERIC(2,1) NOT NULL DEFAULT 0,
    review_count INT NOT NULL DEFAULT 0,
    stock INT NOT NULL DEFAULT 0 CHECK (stock >= 0),
    sold_count INT NOT NULL DEFAULT 0 CHECK (sold_count >= 0),
    warehouse_id UUID,
    search_vector TSVECTOR,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_products_list ON products (status, created_at DESC);
CREATE INDEX ix_products_category ON products (category, subcategory);
CREATE INDEX ix_products_store ON products (store_id, status);
CREATE INDEX ix_products_seller ON products (seller_user_id, status);
CREATE INDEX ix_products_search ON products USING GIN (search_vector);

CREATE TABLE product_images (
    id UUID PRIMARY KEY,
    product_id UUID NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    url TEXT NOT NULL,
    thumbnail_url TEXT,
    sort_order INT NOT NULL DEFAULT 0
);

CREATE TABLE product_variants (
    id UUID PRIMARY KEY,
    product_id UUID NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    label VARCHAR(120) NOT NULL,
    image_url TEXT NOT NULL,
    sort_order INT NOT NULL DEFAULT 0
);

CREATE TABLE inventory_reservations (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE','RELEASED','EXPIRED')),
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_reservation_order ON inventory_reservations (order_id);

CREATE TABLE inventory_reservation_lines (
    id UUID PRIMARY KEY,
    reservation_id UUID NOT NULL REFERENCES inventory_reservations(id) ON DELETE CASCADE,
    product_id UUID NOT NULL,
    quantity INT NOT NULL CHECK (quantity > 0),
    unit_price NUMERIC(14,2) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
);
```

#### cart-service

```sql
CREATE TABLE carts (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE cart_items (
    id UUID PRIMARY KEY,
    cart_id UUID NOT NULL REFERENCES carts(id) ON DELETE CASCADE,
    product_id UUID NOT NULL,
    quantity INT NOT NULL CHECK (quantity > 0),
    UNIQUE (cart_id, product_id)
);
```

#### order-service

```sql
CREATE TABLE orders (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    order_number VARCHAR(20) NOT NULL UNIQUE,
    buyer_id UUID NOT NULL,
    buyer_name VARCHAR(160) NOT NULL,
    buyer_phone VARCHAR(30) NOT NULL,
    payment_method VARCHAR(20) NOT NULL
        CHECK (payment_method IN ('COD','ABA_PAYWAY','ABA_DEMO','STRIPE_SANDBOX','POS_CASH','POS_KHQR')),
    payment_status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (payment_status IN ('PENDING','PAID','FAILED','REFUNDED')),
    payment_tran_id VARCHAR(40),
    order_status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (order_status IN ('PENDING','CONFIRMED','SHIPPED','DELIVERED','CANCELLED')),
    subtotal NUMERIC(14,2) NOT NULL,
    delivery_fee NUMERIC(14,2) NOT NULL DEFAULT 0,
    discount_amount NUMERIC(14,2) NOT NULL DEFAULT 0,
    tax_amount NUMERIC(14,2) NOT NULL DEFAULT 0,
    total_amount NUMERIC(14,2) NOT NULL,
    channel VARCHAR(20) NOT NULL DEFAULT 'MARKETPLACE' CHECK (channel IN ('MARKETPLACE','POS')),
    pos_register_id UUID,
    pos_shift_id UUID,
    cashier_id UUID,
    cashier_name VARCHAR(160),
    cash_received NUMERIC(14,2),
    change_given NUMERIC(14,2),
    is_voided BOOLEAN NOT NULL DEFAULT FALSE,
    void_reason VARCHAR(300),
    refund_status VARCHAR(20) NOT NULL DEFAULT 'NONE'
        CHECK (refund_status IN ('NONE','PARTIAL','FULL')),
    refunded_amount NUMERIC(14,2) NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_orders_buyer ON orders (buyer_id, created_at DESC);
CREATE INDEX ix_orders_status ON orders (order_status, created_at DESC);

CREATE TABLE order_items (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    product_id UUID NOT NULL,
    product_name VARCHAR(200) NOT NULL,
    product_image TEXT,
    store_id UUID,
    seller_user_id UUID,
    seller_name VARCHAR(160) NOT NULL,
    store_name VARCHAR(160),
    unit_price NUMERIC(14,2) NOT NULL,
    quantity INT NOT NULL CHECK (quantity > 0),
    subtotal NUMERIC(14,2) NOT NULL
);
CREATE INDEX ix_order_items_seller ON order_items (seller_user_id, order_id);
CREATE INDEX ix_order_items_product ON order_items (product_id);

CREATE TABLE delivery_info (
    order_id UUID PRIMARY KEY REFERENCES orders(id) ON DELETE CASCADE,
    full_name VARCHAR(160) NOT NULL,
    phone VARCHAR(30) NOT NULL,
    province VARCHAR(80) NOT NULL,
    city VARCHAR(80) NOT NULL,
    address VARCHAR(400) NOT NULL,
    note VARCHAR(300)
);

CREATE TABLE order_status_history (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
    status VARCHAR(20) NOT NULL,
    at TIMESTAMPTZ NOT NULL DEFAULT now(),
    by_role VARCHAR(20) NOT NULL CHECK (by_role IN ('BUYER','SELLER','ADMIN','SYSTEM')),
    by_user_id UUID,
    note VARCHAR(500)
);
CREATE INDEX ix_order_history ON order_status_history (order_id, at);

CREATE TABLE order_sagas (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL UNIQUE,
    state VARCHAR(30) NOT NULL,
    idempotency_key VARCHAR(120) NOT NULL UNIQUE,
    attempts INT NOT NULL DEFAULT 0,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE processed_events (
    event_id UUID PRIMARY KEY,
    consumer VARCHAR(120) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

#### payment-service

```sql
CREATE TABLE payment_intents (
    id UUID PRIMARY KEY,
    order_id UUID,
    subscription_id UUID,
    promotion_slide_id UUID,
    idempotency_key VARCHAR(120) NOT NULL UNIQUE,
    amount NUMERIC(14,2) NOT NULL,
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    method VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','PAID','FAILED','EXPIRED','REFUNDED')),
    expires_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE payment_attempts (
    id UUID PRIMARY KEY,
    intent_id UUID NOT NULL REFERENCES payment_intents(id) ON DELETE CASCADE,
    tran_id VARCHAR(20) NOT NULL UNIQUE,
    provider VARCHAR(30) NOT NULL,
    request_payload JSONB,
    response_payload JSONB,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE payway_transactions (
    id UUID PRIMARY KEY,
    tran_id VARCHAR(20) NOT NULL UNIQUE,
    order_id UUID,
    subscription_payment_id UUID,
    amount NUMERIC(14,2) NOT NULL,
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    paid_at TIMESTAMPTZ,
    raw_callback JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE refunds (
    id UUID PRIMARY KEY,
    payment_id UUID NOT NULL,
    order_id UUID,
    amount NUMERIC(14,2) NOT NULL CHECK (amount > 0),
    reason VARCHAR(500) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','COMPLETED','FAILED')),
    provider_ref VARCHAR(120),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ
);

CREATE TABLE subscription_payments (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    store_id UUID NOT NULL,
    user_id UUID NOT NULL,
    plan VARCHAR(20) NOT NULL CHECK (plan IN ('STANDARD','PREMIUM')),
    amount NUMERIC(14,2) NOT NULL,
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','PAID','FAILED','REFUNDED')),
    tran_id VARCHAR(20) NOT NULL UNIQUE,
    period_start TIMESTAMPTZ,
    period_end TIMESTAMPTZ,
    paid_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_sub_payments_store ON subscription_payments (store_id, created_at DESC);

CREATE TABLE plan_prices (
    plan VARCHAR(20) PRIMARY KEY CHECK (plan IN ('STANDARD','PREMIUM')),
    amount NUMERIC(14,2) NOT NULL CHECK (amount > 0),
    period_days INT NOT NULL DEFAULT 30,
    active BOOLEAN NOT NULL DEFAULT TRUE
);
-- Seed exactly: STANDARD = 12.00, PREMIUM = 29.00, period_days = 30 (BR-29/BR-30).
-- STARTER is not a row: it is the free default when no paid period is active.

CREATE TABLE pos_khqr_transactions (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL,
    tran_id VARCHAR(40) NOT NULL UNIQUE,
    amount NUMERIC(14,2) NOT NULL,
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    qr_string TEXT,
    paid_at TIMESTAMPTZ,
    raw_payload JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

#### payout-service

```sql
CREATE TABLE payout_accounts (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    store_id UUID NOT NULL UNIQUE,
    user_id UUID NOT NULL,
    method VARCHAR(20) NOT NULL CHECK (method IN ('ABA','ACLEDA','WING','OTHER_BANK')),
    bank_name VARCHAR(80),
    account_name VARCHAR(120) NOT NULL,
    account_number VARCHAR(40) NOT NULL,
    phone VARCHAR(30),
    khqr_image_url TEXT,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING_VERIFICATION'
        CHECK (status IN ('PENDING_VERIFICATION','VERIFIED','REJECTED')),
    verified_at TIMESTAMPTZ,
    verified_by UUID,
    rejection_reason VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE platform_settings (
    id UUID PRIMARY KEY,
    key VARCHAR(40) NOT NULL UNIQUE,
    commission_rate NUMERIC(5,2) NOT NULL DEFAULT 3,
    payout_schedule VARCHAR(20) NOT NULL DEFAULT 'WEEKLY'
        CHECK (payout_schedule IN ('WEEKLY','BIWEEKLY','MONTHLY')),
    payout_weekday INT NOT NULL DEFAULT 5 CHECK (payout_weekday BETWEEN 0 AND 6),
    hold_days INT NOT NULL DEFAULT 7 CHECK (hold_days BETWEEN 0 AND 60),
    minimum_payout NUMERIC(14,2) NOT NULL DEFAULT 10,
    updated_by UUID,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE payable_ledger (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL,
    seller_user_id UUID NOT NULL,
    order_id UUID NOT NULL,
    gross NUMERIC(14,2) NOT NULL,
    commission NUMERIC(14,2) NOT NULL,
    net NUMERIC(14,2) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','AVAILABLE','IN_PAYOUT','PAID','REVERSED')),
    available_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (order_id, seller_user_id)
);
CREATE INDEX ix_ledger_available ON payable_ledger (store_id, status, available_at);

CREATE TABLE seller_payouts (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    payout_number VARCHAR(40) NOT NULL UNIQUE,
    store_id UUID NOT NULL,
    store_name VARCHAR(160) NOT NULL,
    user_id UUID NOT NULL,
    amount NUMERIC(14,2) NOT NULL CHECK (amount >= 0),
    currency CHAR(3) NOT NULL DEFAULT 'USD',
    commission_rate NUMERIC(5,2) NOT NULL,
    gross_sales NUMERIC(14,2) NOT NULL,
    commission_total NUMERIC(14,2) NOT NULL,
    account_snapshot JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','PAID','CANCELLED')),
    created_by UUID NOT NULL,
    reference VARCHAR(120),
    proof_url TEXT,
    note VARCHAR(500),
    paid_at TIMESTAMPTZ,
    paid_by UUID,
    cancelled_at TIMESTAMPTZ,
    cancel_reason VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE payout_lines (
    id UUID PRIMARY KEY,
    payout_id UUID NOT NULL REFERENCES seller_payouts(id) ON DELETE CASCADE,
    order_id UUID NOT NULL,
    order_number VARCHAR(20) NOT NULL,
    payment_method VARCHAR(20) NOT NULL,
    collected_by VARCHAR(20) NOT NULL CHECK (collected_by IN ('KHMERCRAFT','SELLER')),
    delivered_at TIMESTAMPTZ NOT NULL,
    gross NUMERIC(14,2) NOT NULL,
    refunded NUMERIC(14,2) NOT NULL DEFAULT 0,
    commission NUMERIC(14,2) NOT NULL,
    net NUMERIC(14,2) NOT NULL
);

-- One order can be in at most one active payout.
CREATE UNIQUE INDEX ux_payout_line_active_order
    ON payout_lines (order_id)
    WHERE payout_id IN (SELECT id FROM seller_payouts WHERE status IN ('PENDING','PAID'));
```

> **PostgreSQL limitation:** a partial unique index cannot reference another table in its predicate. Use a `payout_lines.status` column (`ACTIVE`/`RELEASED`) and a partial unique index on `(order_id) WHERE status = 'ACTIVE'`, or enforce with a trigger. The intent is the same: no order paid twice.

#### review-service

```sql
CREATE TABLE reviews (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    buyer_id UUID NOT NULL,
    buyer_name VARCHAR(160) NOT NULL,
    store_id UUID NOT NULL,
    product_id UUID NOT NULL,
    product_name VARCHAR(200) NOT NULL,
    order_id UUID NOT NULL,
    order_item_product_id UUID NOT NULL,
    rating INT NOT NULL CHECK (rating BETWEEN 1 AND 5),
    comment VARCHAR(2000) NOT NULL,
    verified_purchase BOOLEAN NOT NULL DEFAULT TRUE,
    moderation_status VARCHAR(20) NOT NULL DEFAULT 'APPROVED'
        CHECK (moderation_status IN ('PENDING','APPROVED','REJECTED')),
    seller_response VARCHAR(2000),
    is_flagged BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (buyer_id, order_id, product_id)
);
CREATE INDEX ix_reviews_product ON reviews (product_id, moderation_status, created_at DESC);
CREATE INDEX ix_reviews_store ON reviews (store_id, created_at DESC);

CREATE TABLE review_images (
    id UUID PRIMARY KEY,
    review_id UUID NOT NULL REFERENCES reviews(id) ON DELETE CASCADE,
    url TEXT NOT NULL
);
```

#### promotion-service, pos-service, support-service, notification-service

These follow the same pattern. Key tables:

```sql
-- promotion-service
CREATE TABLE promotion_campaigns (
    id UUID PRIMARY KEY, title VARCHAR(200) NOT NULL, theme VARCHAR(40) NOT NULL,
    kicker VARCHAR(80), description TEXT NOT NULL, banner_image_url TEXT,
    start_date TIMESTAMPTZ NOT NULL, end_date TIMESTAMPTZ NOT NULL,
    is_free BOOLEAN NOT NULL DEFAULT TRUE, free_days INT NOT NULL DEFAULT 7,
    daily_rate NUMERIC(14,2) NOT NULL DEFAULT 3,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE', created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE promotion_slides (
    id UUID PRIMARY KEY, legacy_id VARCHAR(24) UNIQUE, is_house BOOLEAN NOT NULL DEFAULT FALSE,
    placement VARCHAR(20) NOT NULL DEFAULT 'BRAND_ADS', sort_order INT NOT NULL DEFAULT 0,
    store_id UUID, store_name VARCHAR(160) NOT NULL, store_slug VARCHAR(180),
    seller_user_id UUID, campaign_id UUID, campaign_title VARCHAR(200),
    theme VARCHAR(40), badge VARCHAR(40), title VARCHAR(200) NOT NULL, subtitle VARCHAR(300),
    image_url TEXT, target_type VARCHAR(20) NOT NULL DEFAULT 'STORE', target_id VARCHAR(120) NOT NULL,
    target_url TEXT NOT NULL, button_text VARCHAR(80), start_date TIMESTAMPTZ NOT NULL,
    end_date TIMESTAMPTZ NOT NULL, days INT NOT NULL, free_days INT NOT NULL DEFAULT 7,
    billable_days INT NOT NULL DEFAULT 0, daily_rate NUMERIC(14,2) NOT NULL DEFAULT 0,
    total_price NUMERIC(14,2) NOT NULL DEFAULT 0, payment_id UUID, is_paid BOOLEAN NOT NULL DEFAULT FALSE,
    paid_at TIMESTAMPTZ, status VARCHAR(30) NOT NULL DEFAULT 'PENDING_APPROVAL',
    rejection_reason VARCHAR(500), reviewed_at TIMESTAMPTZ, reviewed_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- pos-service
CREATE TABLE pos_registers (
    id UUID PRIMARY KEY, store_id UUID NOT NULL, name VARCHAR(80) NOT NULL,
    register_number VARCHAR(40) NOT NULL, location VARCHAR(120), status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    current_shift_id UUID, current_cashier_id UUID, settings JSONB NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (store_id, register_number)
);

CREATE TABLE pos_shifts (
    id UUID PRIMARY KEY, store_id UUID NOT NULL, seller_user_id UUID NOT NULL,
    register_id UUID, register_name VARCHAR(80), cashier_id UUID NOT NULL, cashier_name VARCHAR(160) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'OPEN', opened_at TIMESTAMPTZ NOT NULL DEFAULT now(), closed_at TIMESTAMPTZ,
    starting_cash NUMERIC(14,2) NOT NULL DEFAULT 0, cash_sales NUMERIC(14,2) NOT NULL DEFAULT 0,
    khqr_sales NUMERIC(14,2) NOT NULL DEFAULT 0, total_sales NUMERIC(14,2) NOT NULL DEFAULT 0,
    cash_in NUMERIC(14,2) NOT NULL DEFAULT 0, cash_out NUMERIC(14,2) NOT NULL DEFAULT 0,
    refunds_total NUMERIC(14,2) NOT NULL DEFAULT 0, returns_count INT NOT NULL DEFAULT 0,
    voids_count INT NOT NULL DEFAULT 0, expected_cash NUMERIC(14,2) NOT NULL DEFAULT 0,
    actual_cash NUMERIC(14,2), variance NUMERIC(14,2), notes VARCHAR(500), version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_open_shift_register ON pos_shifts (register_id) WHERE status = 'OPEN';

-- support-service
CREATE TABLE support_cases (
    id UUID PRIMARY KEY, legacy_id VARCHAR(24) UNIQUE, store_id UUID NOT NULL, seller_user_id UUID NOT NULL,
    case_number VARCHAR(40) NOT NULL UNIQUE, subject VARCHAR(200) NOT NULL, category VARCHAR(30) NOT NULL,
    description TEXT NOT NULL, priority VARCHAR(20) NOT NULL DEFAULT 'MEDIUM', status VARCHAR(30) NOT NULL DEFAULT 'OPEN',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE support_messages (
    id UUID PRIMARY KEY, case_id UUID NOT NULL REFERENCES support_cases(id) ON DELETE CASCADE,
    sender_user_id UUID, sender_role VARCHAR(20) NOT NULL, sender_name VARCHAR(160) NOT NULL,
    text TEXT NOT NULL, created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- notification-service
CREATE TABLE notifications (
    id UUID PRIMARY KEY, user_id UUID NOT NULL, type VARCHAR(60) NOT NULL, title VARCHAR(200) NOT NULL,
    body TEXT NOT NULL, data JSONB, read_at TIMESTAMPTZ, created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE email_logs (
    id UUID PRIMARY KEY, to_email VARCHAR(255) NOT NULL, template_code VARCHAR(80) NOT NULL,
    status VARCHAR(20) NOT NULL, provider_message_id VARCHAR(120), error TEXT, sent_at TIMESTAMPTZ
);
```

### 6.3 Mongo → PostgreSQL type mapping

| Mongo/Mongoose | PostgreSQL | Notes |
|---|---|---|
| `ObjectId` | `UUID` + `legacy_id VARCHAR(24)` | Generate new UUID; keep legacy for mapping |
| `String` | `VARCHAR(n)` / `TEXT` | Validate length |
| `Number` (money) | `NUMERIC(14,2)` | Never float |
| `Number` (counts) | `INT` / `BIGINT` | |
| `Boolean` | `BOOLEAN` | |
| `Date` | `TIMESTAMPTZ` | UTC |
| Embedded object | Columns or `JSONB` | Prefer columns for queryable fields |
| Embedded array of subdocs | Child table | Unless purely presentational (`JSONB`) |
| `ObjectId[]` | Join table / `UUID[]` | Join table for many-to-many |
| `enum` | `VARCHAR` + `CHECK` | |
| Text index | `tsvector` + GIN or OpenSearch | |
| Compound index | `CREATE INDEX` | Mirror access patterns |
| Unique sparse index | Partial unique index | `WHERE col IS NOT NULL` |
| `timestamps: true` | `created_at`, `updated_at` | |
| `toJSON` transform | DTO mapping | Never expose password_hash/token internals |

### 6.4 Index and constraint checklist

| Rule | Enforcement |
|---|---|
| One user per email | `UNIQUE (lower(email))` |
| One cart per user | `UNIQUE (user_id)` |
| One store per user | `UNIQUE (user_id)` |
| Unique store/product slugs | `UNIQUE` |
| One review per buyer/order/product | `UNIQUE (buyer_id, order_id, product_id)` |
| One open shift per register | Partial unique index |
| One payout account per store | `UNIQUE (store_id)` |
| One order in one active payout | `payout_lines.status` + partial unique |
| No negative stock | `CHECK (stock >= 0)` + conditional update |
| No duplicate payment settle | `tran_id UNIQUE` + status guard |
| No duplicate event handling | `processed_events(event_id)` PK |
| No duplicate idempotent command | `idempotency_key UNIQUE` |

### 6.5 Data migration and ETL

**Approach:** per-service, reversible, verified.

1. **Inventory and freeze:** snapshot the Mongo database; record counts per collection; stop writes or enable a change stream.
2. **ID mapping:** create a `legacy_id_map(service, collection, legacy_id, new_uuid)` table (in a migration schema) shared by the ETL jobs.
3. **Transform:** Mongo document → service DTO → SQL insert. Handle:
   - ObjectId references (`userId`, `sellerId`, `productId`, `orderId`) via the map.
   - Embedded arrays → child tables.
   - Base64 images → media-service upload → URL.
   - Dates → UTC `TIMESTAMPTZ`.
   - Enums → validate against the target check constraint; log unknown values.
   - `sellers` collection actually contains stores; map to `stores`.
4. **Load order:** auth → store → catalog → cart → order → payment → payout → review → promotion → pos → support → notification/analytics.
5. **Dual-run/CDC (optional):** Debezium MongoDB source → Kafka → transform → target. Useful for zero-downtime cutover. Otherwise use a maintenance window.
6. **Verify:** row counts, foreign-key orphans, money totals (sum orders/payments/payouts), checksum samples, API contract tests against migrated data.
7. **Cutover:** switch gateway routes per domain; keep old API read-only; monitor; rollback by routing back.
8. **Cleanup:** drop legacy fields/tables after the agreed retention window.

**ETL script skeleton (Java or Python):**

```text
for each collection:
  for each document (batch 500):
    map ids via legacy_id_map
    transform fields
    upsert into target with legacy_id unique
    record mapping
  validate counts and sums
```

> **Important:** do not migrate `password_hash` into a different algorithm silently. BCrypt hashes are portable; verify with Spring Security’s `BCryptPasswordEncoder`. If switching to Argon2, rehash on next successful login.

---

## 7. API design and compatibility

### 7.1 Gateway routing table

The gateway is the only public entry point. Internal services are not exposed.

| Public prefix | Target service | Rewrite | Auth |
|---|---|---|---|
| `/auth/**` | auth-service | `/auth/...` → `/api/v1/auth/...` | Public (except `/me`, `/change-password`) |
| `/api/auth/**` | auth-service | → `/api/v1/auth/...` | Same as `/auth` |
| `/api/products/**` | catalog-service | → `/api/v1/products/...` | Public reads; seller writes |
| `/api/categories/**` | catalog-service | → `/api/v1/categories/...` | Public |
| `/api/sellers/**` | store-service (most), order/review/pos/promotion/support for subpaths | path-based split | Mixed |
| `/api/cart/**` | cart-service | → `/api/v1/cart/...` | Authenticated |
| `/api/orders/**` | order-service | → `/api/v1/orders/...` | Authenticated |
| `/api/payments/**` | payment-service | → `/api/v1/payments/...` | Mixed (callback public) |
| `/api/subscriptions/**` | payment-service | → `/api/v1/subscriptions/...` | Authenticated |
| `/api/reviews/**` | review-service | → `/api/v1/reviews/...` | Authenticated |
| `/api/store-categories/**` | store-service | → `/api/v1/store-categories/...` | Mixed |
| `/api/store-collections/**` | store-service | → `/api/v1/store-collections/...` | Mixed |
| `/api/warehouses/**` | store-service | → `/api/v1/warehouses/...` | Seller/admin |
| `/api/promotions/**` | promotion-service | → `/api/v1/promotions/...` | Mixed |
| `/api/payouts/**` | payout-service | → `/api/v1/payouts/...` | Authenticated; admin subpaths |
| `/api/admin/**` | admin-service → domain services | → `/api/v1/admin/...` | ADMIN |
| `/api/share/**` | share-service | → `/api/v1/share/...` | Public |
| `/api/notifications/**` | notification-service | → `/api/v1/notifications/...` | Authenticated |
| `/api/media/**` | media-service | → `/api/v1/media/...` | Authenticated |
| `/api/addresses/**` | auth-service | → `/api/v1/addresses/...` | Authenticated |
| `/api/wishlist/**` | auth-service | → `/api/v1/wishlist/...` | Authenticated |
| `/api/support-cases/**` | support-service | → `/api/v1/support-cases/...` | Authenticated |
| `/api/seller/**` | analytics-service (dashboard) | → `/api/v1/seller/...` | SELLER |
| `/api-docs/**`, `/swagger-ui/**` | aggregated docs | — | Non-production (or admin-only) |
| `/actuator/health` | gateway | — | Public liveness |

**Subpath routing example:** `/api/sellers/my-stores/{storeId}/orders` must go to order-service, while `/api/sellers/my-stores/{storeId}` goes to store-service. Spring Cloud Gateway can express this with predicate order (more specific first) or a small `PathMatcher`/custom filter. Document the route list explicitly to avoid ambiguous routing.

**Gateway responsibilities**

- CORS with the allowed origins from config (localhost, `*.localhost`, `*.khmercraft.local`, production domains).
- Global rate limit (Redis) plus stricter auth route limits.
- Request size limits (e.g., 6 MB JSON for base64 compatibility, 25 MB multipart) and header hygiene.
- JWT pre-validation: verify signature/expiry and inject `X-User-Id`, `X-User-Role`, `X-Token-Version` for downstream services. Downstream services still validate (defense in depth) or trust signed internal headers from the gateway only.
- Correlation id generation/propagation.
- Retry only for idempotent GETs; never auto-retry POSTs.
- Circuit breakers per route with fallback responses for non-critical reads.

### 7.2 Compatibility rules

1. **Response shapes** for existing endpoints stay identical until the frontend migrates. This includes field names (`_id` vs `id`, camelCase), timestamps, and null vs absent. Add a compatibility mapper in each service’s controller layer.
2. **Cookie names** stay `khmercraft_access` and `khmercraft_refresh`; cookie attributes may be tightened only in production.
3. **Status codes** stay the same: 401 unauthenticated, 403 role forbidden, 404 cross-tenant/not found, 409 conflict/insufficient stock, 422 validation.
4. **Pagination** for existing endpoints keeps the current response keys (`orders`, `total`, `page`, `limit`, `totalPages`) via a legacy adapter; `/api/v1` uses `items`.
5. **Auth paths** remain at `/auth` and `/api/auth` through the gateway; `/api/v1/auth` is the canonical internal path.
6. **Deprecation:** add `Deprecation` and `Sunset` headers to legacy responses once the frontend migration starts.

### 7.3 Example rewrites

| Legacy | Internal |
|---|---|
| `POST /auth/login` | `POST /api/v1/auth/login` |
| `GET /api/products?search=silk` | `GET /api/v1/products?search=silk` |
| `GET /api/products/:id/reviews` | `GET /api/v1/products/:id/reviews` (review-service) |
| `POST /api/orders` | `POST /api/v1/orders` |
| `POST /api/payments/aba-payway/callback` | `POST /api/v1/payments/aba-payway/callback` |
| `GET /api/sellers/my-stores/:storeId/orders` | `GET /api/v1/sellers/my-stores/:storeId/orders` (order-service) |
| `GET /api/sellers/my-stores/:storeId/pos/orders` | `GET /api/v1/sellers/my-stores/:storeId/pos/orders` (pos-service) |
| `GET /api/payouts/admin/payouts` | `GET /api/v1/payouts/admin/payouts` |
| `GET /api/share/product/:id` | `GET /api/v1/share/product/:id` |

### 7.4 OpenAPI

- Each service exposes `/v3/api-docs` and `/swagger-ui.html` (non-production or admin-only).
- Gateway aggregates via springdoc `SwaggerUiConfigProperties` or a small docs service.
- Tag endpoints by bounded context.
- Document legacy vs `/v1`, auth requirements, idempotency headers, and error schemas.
- Generate TypeScript clients for the Angular app from the aggregated spec (optional but recommended once stable).

### 7.5 Frontend changes required (minimal)

- `apps/web/src/app/core/api/api.config.ts`: point `API_BASE` at the gateway (same origin in production; `http://localhost:8080` in local dev).
- No route changes required if legacy paths are preserved.
- Update the admin API service only if it uses mock data (several admin pages are currently mock per `docs/DEPLOY.md`).
- Add error handling for 503/degraded responses from non-critical widgets.

---

## 8. Security architecture

### 8.1 Token design

| Token | Format | Lifetime | Storage | Invalidation |
|---|---|---|---|---|
| Access | JWT HS256 (or RS256 + JWKS) | 15 min (`JWT_EXPIRES_IN_SECONDS`) | httpOnly cookie `khmercraft_access`; Bearer accepted | `token_version` claim mismatch; expiry |
| Refresh | Opaque random 48 bytes base64url | 7 days (`REFRESH_TOKEN_EXPIRES_IN_DAYS`) | httpOnly cookie `khmercraft_refresh`; SHA-256 hash in DB | Rotation, logout, reuse detection, suspension |
| Password reset | Opaque random, SHA-256 hash in DB | 30 min (`RESET_TOKEN_EXPIRES_IN_MINUTES`) | Email link | Single use |
| Email verification | 6-digit code, SHA-256 hash in DB | 10 min | Email | Max 5 attempts |

**Access JWT claims:**

```json
{
  "sub": "user-uuid",
  "role": "BUYER",
  "ver": 0,
  "iss": "khmer-craft-auth",
  "aud": "khmer-craft-web",
  "iat": 1765000000,
  "exp": 1765000900,
  "jti": "token-uuid"
}
```

- Pin the algorithm on verification. Never accept `alg: none`.
- Validate `iss`, `aud`, `exp`, `sub`, `role`, `ver`.
- Re-read the user (or a cached user snapshot) on each request to enforce suspension/role changes immediately, matching the legacy `authenticate` middleware.
- On password change/reset/suspension: `token_version++`, revoke all refresh tokens, publish `user.password.changed`/`user.suspended`.

### 8.2 Spring Security configuration (auth-service)

```java
@Bean
SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthenticationFilter jwt) throws Exception {
    return http
        .csrf(csrf -> csrf.disable())                 // cookie auth + SameSite; see CSRF note
        .cors(Customizer.withDefaults())
        .sessionManagement(s -> s.sessionCreationPolicy(STATELESS))
        .authorizeHttpRequests(auth -> auth
            .requestMatchers("/auth/register", "/auth/login", "/auth/refresh",
                             "/auth/logout", "/auth/forgot-password", "/auth/reset-password",
                             "/auth/verify-email", "/auth/resend-code",
                             "/auth/google/**", "/auth/telegram/**",
                             "/actuator/health", "/v3/api-docs/**").permitAll()
            .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
            .anyRequest().authenticated())
        .addFilterBefore(jwt, UsernamePasswordAuthenticationFilter.class)
        .exceptionHandling(e -> e
            .authenticationEntryPoint(legacyAuthEntryPoint())
            .accessDeniedHandler(legacyAccessDeniedHandler()))
        .headers(h -> h
            .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'self'"))
            .frameOptions(f -> f.deny())
            .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
        .build();
}
```

### 8.3 RBAC matrix

| Capability | Guest | Buyer | Seller | Admin |
|---|---|---|---|---|
| Browse products/stores/categories | ✅ | ✅ | ✅ | ✅ |
| Register/login/refresh/logout | ✅ | ✅ | ✅ | ✅ |
| Manage own profile/addresses/password | — | ✅ | ✅ | ✅ |
| Cart, checkout, own orders, reviews | — | ✅ | ✅ | ✅ |
| Apply to become a seller | — | ✅ | ✅ | ✅ |
| Create/manage own store | — | ✅ (becomes seller) | ✅ | ✅ |
| Manage own products, categories, collections, warehouses | — | — | ✅ | ✅ |
| View own store orders/customers/analytics | — | — | ✅ | ✅ |
| POS registers/shifts/orders/refunds | — | — | ✅ | ✅ |
| Seller payouts/account | — | — | ✅ | ✅ |
| Admin overview/users/sellers/products/orders/payments/payouts/promotions/reports/settings | — | — | — | ✅ |
| Admin moderation/approval/disputes | — | — | — | ✅ |

**Two-layer authorization:** route-level `authorize` (role) + service-level ownership (resource belongs to the caller). Never rely on route role alone for `/my-stores/{storeId}`.

### 8.4 OAuth (Google, Telegram)

- **Google:** authorization code flow; signed, expiring `state` (HMAC with the JWT secret) carrying a safe `returnUrl` (must start with `/` and not `//`). Exchange code server-side; verify email; create/link user; issue your own cookies; redirect to the web app.
- **Telegram:** OIDC with JWKS; verify `id_token` signature, issuer, audience, nonce/state; link by `telegram_id`; create user if new. Cache JWKS for 1 hour.
- Never trust a client-provided email without provider verification.
- If OAuth is not configured, return 503 `GOOGLE_OAUTH_NOT_CONFIGURED`/`TELEGRAM_OAUTH_NOT_CONFIGURED` (current behavior).

### 8.5 Password and account security

- BCrypt cost ≥ 12 or Argon2id (memory 64 MB, iterations 3, parallelism 1). Existing BCrypt hashes remain valid.
- Password policy: min 8, max 72 (BCrypt limit), lower + upper + number. Reject common passwords.
- Constant-time verification for unknown emails to prevent timing-based account discovery.
- Account lockout: 5 failed attempts / 15 minutes; store `failed_login_attempts` and `locked_until`.
- Forgot-password always returns 200, even for unknown emails.
- Reset tokens are single-use, hashed, expiring, and invalidated after use or password change.
- Email verification codes: 6 digits, hashed, 10 minutes, max 5 attempts, resend rate-limited.

### 8.6 Rate limiting

| Endpoint group | Production limit | Key |
|---|---|---|
| Global API | 300 / 15 min | IP |
| Login | 5 / 15 min | IP + email |
| Registration | 10 / hour | IP |
| Password reset/resend | 5 / 15 min | IP + email |
| Payment checkout | 10 / hour | user id |
| Webhook | provider-specific | IP/signature |
| Search | 60 / min | IP |

Implement at the gateway with Redis (Bucket4j) so limits are shared across instances. Keep per-service limits for defense in depth. Return `429` with `Retry-After` and the legacy `RATE_LIMITED` code.

### 8.7 Service-to-service security

- Internal services are not exposed publicly (private network/security group).
- Gateway injects trusted headers only after validating the JWT; downstream services must not accept these headers from the public internet.
- Optional: mTLS between services, or a short-lived internal JWT (`iss=gateway`, `aud=service`) signed with a rotating key.
- Internal endpoints live under `/internal/**` and require an internal role/scope.
- Use least-privilege DB users per service; no shared superuser.

### 8.8 CORS, CSRF, cookies, headers

- CORS: explicit allowlist from config, `credentials: true`, methods GET/POST/PATCH/PUT/DELETE/OPTIONS, headers `Content-Type, Authorization, Idempotency-Key`.
- Cookies: `HttpOnly`, `Secure` in production, `SameSite=Strict` in production / `Lax` in dev, `Path=/`.
- CSRF: if cookies are used for state-changing requests, enable Spring Security CSRF with a cookie-to-header token (`XSRF-TOKEN` → `X-XSRF-TOKEN`) or enforce `SameSite` + Origin checks. Document the choice; do not silently disable CSRF in production.
- Security headers: HSTS, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer` for share pages, CSP.
- Request body limits: JSON 6 MB (base64 compatibility), multipart 25 MB at the gateway; tighter per endpoint.
- Disable `X-Powered-By`/server banners.

### 8.9 Audit and privacy

- Audit admin actions (user suspend, seller approve, product unpublish, payout paid, settings change) with actor, before/after, IP, user agent.
- Do not expose `password_hash`, `token_version`, `failed_login_attempts`, `locked_until`, refresh tokens, or internal notes.
- Log redaction for emails/tokens; mask phone numbers in analytics where possible.
- Data retention: refresh tokens expired/revoked purged after 30 days; email logs 90 days; audit logs 1 year (configurable).

### 8.10 Security acceptance checklist

- [ ] JWT algorithm pinned; `iss`/`aud`/`exp` validated.
- [ ] Refresh rotation + reuse detection tested.
- [ ] Suspension/password change invalidates existing access tokens.
- [ ] Login lockout and IP+email rate limits tested.
- [ ] Password reset token single-use and expiring.
- [ ] Email verification code hashed, expiring, attempt-limited.
- [ ] Cross-tenant access returns 404, not 403.
- [ ] Admin routes protected by role and method security.
- [ ] Payment webhook verified and idempotent.
- [ ] No secrets/tokens/base64 images in logs.
- [ ] CORS allowlist and cookie flags correct per environment.
- [ ] Dependency and container vulnerability scans in CI.
- [ ] OWASP ZAP baseline passes.

## 9. Feature coverage matrix — all 81 features

This section is the contract for "nothing gets lost". Every row in `docs/features/khmer-craft-features.csv` is listed here exactly once, in CSV order, with the legacy surface, the owning service in the target architecture, and the implementation note that preserves the current behaviour.

### 9.1 Coverage summary

| System | Features | Owning services |
|---|---:|---|
| Authentication | 14 | `auth-service`, `notification-service` |
| Buyer Website | 24 | `catalog-service`, `store-service`, `cart-service`, `order-service`, `payment-service`, `review-service`, `auth-service`, `promotion-service` |
| Seller System | 20 | `store-service`, `catalog-service`, `order-service`, `payment-service`, `payout-service`, `analytics-service`, `review-service`, `media-service` |
| Admin System | 11 | `admin-service`, `auth-service`, `store-service`, `catalog-service`, `order-service`, `analytics-service`, `support-service`, `payout-service`, `payment-service` |
| Shared System | 12 | `notification-service`, `media-service`, `payment-service`, `analytics-service`, all services (cross-cutting) |
| **Total** | **81** | 16 domain services + platform |

Legend for the **Status** column:

- **Parity** — feature exists today and must behave identically after migration.
- **Parity + fix** — feature exists but has a known defect or scalability problem that the rewrite must correct.
- **New** — feature is in the CSV but has no backend endpoint today; it must be built during the migration.

### 9.2 Authentication (14 features)

| # | Feature | Legacy surface | Target service(s) | Status | Implementation notes |
|---:|---|---|---|---|---|
| 1 | Buyer Registration | `POST /api/auth/register` | `auth-service` | Parity | Insert `app_user` with `role=BUYER`, unique `lower(email)`, BCrypt cost 12. Emit `UserRegistered.v1`; issue a verification code. Return `201 {message,email}` — **no session yet**; the session starts at `verify-email`, which keeps the Angular flow unchanged. |
| 2 | Buyer Login | `POST /api/auth/login` | `auth-service` | Parity | Credential check, per-email failure counter and lockout, access JWT (15 min) + rotating refresh cookie (7 d, `REFRESH_TOKEN_EXPIRES_IN_DAYS`). Write an audit row; no domain event. |
| 3 | Buyer Logout | `POST /api/auth/logout` | `auth-service` | Parity | Revoke the whole refresh-token family, clear cookie, add `jti` to Redis denylist until access expiry. Front end clears the in-memory access token and routes to `/`. |
| 4 | Buyer Forgot Password | `POST /api/auth/forgot-password` | `auth-service` + `notification-service` | Parity | Always return `202` to prevent account enumeration. Store only a SHA-256 hash of the reset token with 30 min TTL; publish `SendEmail.v1` with template `password-reset`. |
| 5 | Buyer Reset Password | `POST /api/auth/reset-password` | `auth-service` | Parity | Single-use token, constant-time compare, rejects expired/used. On success revoke all refresh families and bump `token_version` so live access tokens fail on the next request. |
| 6 | Seller Registration | `POST /api/auth/register-seller` | `auth-service` → `store-service` | Parity | Create the `SELLER` user and a store with `onboardingStatus=COMPLETED`, `verificationStatus=UNVERIFIED`, `subscriptionPlan=STARTER`, via the outbox (not a distributed transaction). The response starts a session immediately. An existing `BUYER` with the correct password is upgraded in place. |
| 7 | Seller Login | `POST /api/auth/login` | `auth-service` | Parity | Same endpoint; `role=SELLER` claim. Resolve `store_id` at login and embed it as `sid`, re-issued on store switch. Dashboard scoping is enforced in every service by `sid` + ownership check. |
| 8 | Seller Logout | `POST /api/auth/logout` | `auth-service` | Parity | Identical to buyer logout; additionally closes the seller's active POS shift warning prompt (client-side only). |
| 9 | Seller Forgot Password | `POST /api/auth/forgot-password` | `auth-service` + `notification-service` | Parity | Same endpoint and token table as buyer; no role distinction, so sellers cannot be enumerated either. |
| 10 | Seller Reset Password | `POST /api/auth/reset-password` | `auth-service` | Parity | Same handler. Revokes all sessions and forces re-login to the seller dashboard. |
| 11 | Admin Login | `POST /api/auth/login` (admin entry point) | `auth-service` | Parity + fix | Keep a distinct `/api/auth/admin/login` alias that rejects non-`ADMIN` roles with `403`. Shorter access TTL (10 min), optional IP allowlist, mandatory MFA hook (`totp_secret` column reserved). |
| 12 | Email Verification | `POST /api/auth/verify-email`, `POST /api/auth/resend-code` | `auth-service` + `notification-service` | Parity | Store a hashed 6-digit code, 10 min TTL, max 5 attempts; resending replaces the previous code and has no cooldown today. `emailVerified` is returned on the user; browse and checkout stay available, matching today's behaviour. |
| 13 | Session and Token Management | `POST /api/auth/refresh`, `GET /api/auth/me` | `auth-service` | Parity + fix | RS256 access tokens; refresh rotation with 7-day lifetime and reuse detection (reuse revokes the family). Denylist for forced logout. `GET /me` returns the same user projection the Angular guard expects. |
| 14 | Role Based Access Control | every route | `gateway` + all services | Parity + fix | Roles claim verified at the gateway for coarse routing, then `@PreAuthorize` and ownership checks inside each service. Cross-tenant access returns `404`, never `403`, matching today's behaviour. |

### 9.3 Buyer Website (24 features)

| # | Feature | Legacy surface | Target service(s) | Status | Implementation notes |
|---:|---|---|---|---|---|
| 15 | Buyer Homepage | `GET /api/products`, `GET /api/promotions/active`, `GET /api/sellers` | `catalog-service`, `promotion-service`, `store-service` | Parity + fix | Compose in the web BFF (or `share-service`) with three parallel calls. Cache the anonymous homepage payload in Redis for 60 s and behind the CDN. Featured flag lives on `product`. |
| 16 | Product Listing Page | `GET /api/products` | `catalog-service` | Parity + fix | Offset pagination with 1-based `page` and `limit` (default 12, max 60), matching the Angular paginator. Response is a summary DTO with `image`, `hasImage` and no base64 `images` — this removes the ~3.9 MB base64 payload measured today. |
| 17 | Product Search | `GET /api/products?search=` | `catalog-service` | Parity + fix | PostgreSQL trigram/`ILIKE` over `name`, `description`, `category` and `seller_name`, with regex metacharacters escaped. OpenSearch with a Khmer analyzer is an optional upgrade behind the same `ProductSearch` port. Empty result returns `products: []`, not `404`. |
| 18 | Product Filtering | `GET /api/products?category&subcategory&priceMin&priceMax&storeId&location&collection` | `catalog-service` | Parity | Whitelisted query object, `Specification` predicates composed server-side. Category/location match display name or slug; `under-5` caps `priceMax` at 5, keeping the stricter bound. |
| 19 | Product Sorting | `GET /api/products?sort=newest\|price-low\|price-high\|rating\|popular` | `catalog-service` | Parity | Map to a fixed set of `ORDER BY` clauses (never string-concatenated SQL). `popular` orders by `sold_count DESC, rating DESC`; `rating` by `rating DESC, review_count DESC`. |
| 20 | Category Browsing | `GET /api/categories` | `catalog-service` | Parity | Two-level category tree with `slug`, `name_en`, `name_km`, `sort_order`, `active`. Only active categories with at least one published product are returned to buyers. |
| 21 | Store Directory | `GET /api/sellers/stores`, `GET /api/sellers` | `store-service` | Parity | Approved stores only, paginated; logo and short description from the store summary projection. Legacy path aliases preserved at the gateway. |
| 22 | Store Detail Page | `GET /api/sellers/stores/:storeId` | `store-service` + `catalog-service` | Parity | Store profile from `store-service`, product grid from `catalog-service?storeId=`. Composed by the BFF so the Angular route needs no change. |
| 23 | Product Detail Page | `GET /api/products/:id` | `catalog-service` (+ review, store) | Parity + fix | Product aggregate with gallery URLs, stock, seller summary. Reviews are a separate call (`/api/products/:id/reviews`) to keep the detail payload small and cacheable. |
| 24 | Wishlist Management | none (local storage today) | `auth-service` (`wishlist` module) | New | `wishlist_items(user_id, product_id)` with `unique(user_id, product_id)`. Add `GET/POST/DELETE /api/v1/users/me/wishlist` with a `/api/wishlist` alias. Anonymous wishlists stay in `localStorage` and merge on login. |
| 25 | Add to Cart | `POST /api/cart/items` | `cart-service` + `catalog-service` | Parity | Validate product is `ACTIVE` and `stock >= existingQuantity + qty`; reject with `409 INSUFFICIENT_STOCK` carrying `{available, requested}`. **Do not snapshot the price** — the cart response prices every line from the current product (BR-02). |
| 26 | Cart Management | `GET /api/cart`, `PATCH/DELETE /api/cart/items/:itemId`, `DELETE /api/cart/clear` | `cart-service` | Parity | One cart per user, flat line list (not grouped). `PATCH` quantity is 1–999; removal is a separate `DELETE`. Deleted products are dropped from the response instead of erroring. |
| 27 | Cart Summary Calculation | `GET /api/cart` | `cart-service` | Parity + fix | Subtotal, **flat** delivery fee and total computed server-side every time: fee `0` when subtotal is `0` or `>= 50`, otherwise `3.50`. No per-store fee and no promotion discount (promotions are advertisements, not cart discounts). Totals are never trusted from the client. |
| 28 | Checkout Shipping Details | `POST /api/orders` body | `order-service` | Parity | Bean Validation on recipient name, KH phone (`+855` normalisation) and address lines. The address is **snapshotted** into the order so later profile edits cannot rewrite history. |
| 29 | Checkout Payment Method | `POST /api/orders` + `POST /api/payments/aba-payway/checkout` | `payment-service` | Parity | Methods `COD`, `ABA_PAYWAY` (`ABA_DEMO`/`STRIPE_SANDBOX` only as legacy fixtures, never offered). COD starts `PENDING`; PayWay starts `PENDING` until ABA's transaction lookup confirms payment. Checkout returns `{tranId,orderNumber,amount,currency,qrImage,qrString,deeplink?,expiresAt}`. |
| 30 | Place Order | `POST /api/orders` | `order-service` | Parity + fix | DB-priced order: re-read prices and stock, decrement stock atomically, write order + lines + status history in one local transaction, publish `OrderPlaced.v1`, clear cart. `Idempotency-Key` is a **new** requirement (the legacy API does not have it); make it optional so the Angular client keeps working unchanged. |
| 31 | Order Confirmation Page | `GET /api/orders/:id` | `order-service` | Parity | No new endpoint. The confirmation screen renders the created order, its number and the delivery estimate. |
| 32 | My Orders | `GET /api/orders/my-orders` | `order-service` | Parity | Paginated by `created_at desc`, optional `status` filter, buyer-scoped. Index on `(buyer_id, created_at desc)`. |
| 33 | Buyer Order Detail | `GET /api/orders/:id` | `order-service` | Parity | Owner-or-admin check returns `404` for anyone else. Includes status timeline from `order_status_history`, address snapshot, payment summary. |
| 34 | Order Cancellation | `PATCH /api/orders/:id/status` → `CANCELLED` | `order-service` | Parity | Allowed from `PENDING` (buyer, seller, admin) and `CONFIRMED` (seller, admin only — the buyer loses the right once accepted). Compensation increments stock and decrements `sold_count` exactly once; if paid, `RefundRequested.v1` is emitted. |
| 35 | Submit Product Review | `POST /api/reviews` | `review-service` | Parity | Eligibility: the caller's `DELIVERED` order contains the product. Unique `(buyer_id, order_id, product_id)`; duplicate returns `409 ALREADY_REVIEWED`. `verified_purchase` is always true; `moderation_status` defaults to `APPROVED`. Images: up to 6 URLs. |
| 36 | Buyer Profile Management | `GET /api/auth/me` (read only today) | `auth-service` + `media-service` | Parity + fix | Add `PATCH /api/auth/me` for name, phone, locale and avatar URL. Email change requires re-verification and does not change the login identity until confirmed. |
| 37 | Buyer Address Book | none (single address at checkout) | `auth-service` (`address` module) | New | `address` table with `is_default`, soft delete, max 20 per user. Add `GET/POST/PATCH/DELETE /api/addresses`. Checkout can reference `addressId` or send an inline address. |
| 38 | Buyer Change Password | `PATCH /api/auth/change-password` | `auth-service` | Parity | Verify current password, reject reuse of the last 3 hashes, revoke all other sessions, keep the current one alive. |

### 9.4 Seller System (20 features)

| # | Feature | Legacy surface | Target service(s) | Status | Implementation notes |
|---:|---|---|---|---|---|
| 39 | Become a Seller Landing Page | Angular `/become-a-seller` | web only | Parity | Static marketing route; CTA calls `POST /api/auth/register-seller`. No backend change. |
| 40 | Seller Onboarding Basic Information | `POST /api/sellers/apply`, `POST /api/sellers/my-stores` | `store-service` | Parity | Store with name, description, category, location and contact. Slug generated and reserved. `onboardingStatus=COMPLETED`, `verificationStatus=UNVERIFIED` (VERIFIED if the user already had an approved application). Requires a verified email when mail is configured (`403 EMAIL_NOT_VERIFIED`). The role flips to `SELLER` only when the onboarding body includes a plan or payment method. |
| 41 | Subscription Plan Selection | `GET /api/subscriptions/:storeId` (partial) | `payment-service` | Parity + fix | Add `GET /api/subscriptions/plans` returning the fixed catalogue: `STANDARD` = **Growth, $12 / 30 days**, `PREMIUM` = **Professional, $29 / 30 days**; `STARTER` is free. Prices are server-side constants and are never accepted from a request body. Entitlement is computed at read time (BR-31). |
| 42 | Seller Subscription Payment | `POST /api/subscriptions/checkout`, `POST /api/subscriptions/upgrade` | `payment-service` | Parity | PayWay checkout with `purpose=SUBSCRIPTION`. Activation happens only on a verified, idempotent webhook; emits `SubscriptionActivated.v1` which flips the store to `ACTIVE`. |
| 43 | Seller Dashboard Overview | `/analytics`, `/finance`, `/orders` | `analytics-service`, `order-service`, `payout-service`, `catalog-service` | Parity | One BFF endpoint `GET /api/seller/dashboard` composing sales totals, order counts, low-stock list and recent activity; cached 30 s per store. |
| 44 | View Products | `GET /api/products/mine` | `catalog-service` | Parity | Seller-scoped list including drafts, stock, price and publish status. Filter by `status` and `q`. |
| 45 | Add Product | `POST /api/products` | `catalog-service` + `media-service` | Parity | Validate title, price > 0, category, stock >= 0. Images are uploaded to `media-service` first and referenced by `media_id`. SKU unique per store. |
| 46 | Edit Product | `PATCH /api/products/:id` | `catalog-service` | Parity | Ownership check → `404`. Optimistic locking via `version` column; conflicting edit returns `409`. Emits `ProductUpdated.v1` for search reindex. |
| 47 | Delete Product | `DELETE /api/products/:id` | `catalog-service` + `order-service` | Parity + fix | Soft delete (`archived_at`). Refuse with `409 PRODUCT_IN_OPEN_ORDERS` when an open order line references it; the check uses a read-only order-service query, not a cross-database join. |
| 48 | Stock Management | `PATCH /api/products/:id` (stock fields) | `catalog-service` (`inventory` module) | Parity + fix | Parity model: `stock` is the **available** quantity, decremented atomically at order creation and incremented on cancellation; `sold_count` moves the other way. Optional improvement: also write a `stock_movement` ledger row (`SALE`, `CANCEL`, `ADJUST`) for audit. `stock` can never go below zero (DB check constraint). |
| 49 | View Store Orders | `GET /api/orders/seller`, `GET /api/sellers/my-stores/:id/orders` | `order-service` | Parity | Seller scope derived from `store_id` in the token plus an ownership check. Filters: status, date range, `q` on order number. |
| 50 | Seller Order Detail | `GET /api/orders/:id` | `order-service` | Parity | Seller-owner or admin only. Returns buyer contact, address snapshot, lines and payment status — all from order-owned data. |
| 51 | Update Order Status | `PATCH /api/orders/:id/status` | `order-service` | Parity | Transition table enforced in one place (`OrderStateMachine`): seller may `PENDING→CONFIRMED→SHIPPED→DELIVERED`; buyer may only cancel from `PENDING`; invalid jumps return `409 ILLEGAL_TRANSITION`, and repeating the current status returns `409 ALREADY_IN_STATUS`. Every change appends to `order_status_history` and emits `OrderStatusChanged.v1`. |
| 52 | Store Profile Management | `PUT /api/sellers/my-stores/:storeId/profile` | `store-service` | Parity | Public fields only (name, description, logo, banner). Emits `StoreUpdated.v1`; catalog and search update their denormalised store name. |
| 53 | Store Information Settings | `PUT .../profile` + store settings | `store-service` | Parity | Contact phone, pickup address, delivery options, opening hours (`store_hours` table, one row per weekday). Validated timezone `Asia/Phnom_Penh`. |
| 54 | Store Image Upload | base64 in Mongo today | `media-service` | Parity + fix | Presigned `PUT` to S3/MinIO, server-side type and size validation (≤5 MB, jpeg/png/webp), crop done client-side before upload, variants generated asynchronously. |
| 55 | Sales Report | `GET /api/sellers/my-stores/:id/analytics` | `analytics-service` | Parity | Revenue and units over a date range, broken down by product, read from the `sales_fact` read model. Defaults to the last 30 days; max range 366 days. |
| 56 | Payout History | `GET /api/payouts/my-stores/:storeId` | `payout-service` | Parity | Payout list with period, gross, commission, net and status. Balances are derived from the ledger, never stored as a mutable running total. |
| 57 | Seller Review Management | `GET /my-stores/:id/reviews`, `POST .../:reviewId/reply`, `POST .../flag` | `review-service` | Parity | Seller sees published reviews for their products and can post one public reply and flag abuse. Reply is editable for 24 h. |
| 58 | Seller Account Settings | `PATCH /api/auth/me`, `PUT /api/payouts/my-stores/:storeId/account` | `auth-service` + `payout-service` | Parity | Email change requires verification; notification preferences stored as JSONB; bank account fields encrypted at rest (AES-GCM, KMS-managed key) and masked in responses. |

### 9.5 Admin System (11 features)

| # | Feature | Legacy surface | Target service(s) | Status | Implementation notes |
|---:|---|---|---|---|---|
| 59 | Admin Dashboard Overview | `GET /api/admin/overview` | `admin-service` + `analytics-service` | Parity | Aggregated counts (users, sellers, orders, revenue, pending approvals) from the analytics read model, cached 60 s. One call, one DTO. |
| 60 | User Management | `PATCH /api/admin/users/:userId/status` | `auth-service` | Parity + fix | Add `GET /api/admin/users` with search and pagination. Suspend/reactivate revokes all refresh families and bumps `token_version`; every action writes an audit row with actor, reason and IP. |
| 61 | Seller Management | `GET /api/admin/sellers` | `store-service` + `analytics-service` | Parity | List all stores with plan, status and performance (GMV, orders, rating). Filters by status and plan; CSV export via `analytics-service`. |
| 62 | Seller Approval | `GET /api/sellers/apply`, `PATCH /api/sellers/apply/:applicationId` | `store-service` | Parity | Review queue with approve/reject and a mandatory reason on reject. Emits `StoreApproved.v1`/`StoreRejected.v1`; approval sends the welcome email through `notification-service`. |
| 63 | Admin Product Management | `PATCH /api/products/:id` (admin) | `catalog-service` | Parity + fix | Add `GET /api/admin/products` moderation queue (reported or flagged) and `POST /api/admin/products/:id/unpublish` with reason. Seller sees the reason on the product. |
| 64 | Category Management | none | `catalog-service` | New | `POST/PATCH/DELETE /api/admin/categories`. Slugs are immutable once published; deactivation cascades to child categories but never deletes products. |
| 65 | Order Monitoring | none | `order-service` | New | `GET /api/admin/orders` read-only, cross-store, filter by status, store, buyer, date and amount. Uses a covering index; no mutations allowed from this surface. |
| 66 | Platform Reports | `GET /api/admin/overview` (partial) | `analytics-service` | Parity + fix | Add `GET /api/admin/reports?type=sales\|sellers\|products\|growth&from&to`. Large exports run as an async job and return a signed download URL. |
| 67 | Dispute Handling | `support-cases` endpoints exist for sellers only | `support-service` | Parity + fix | Extend cases to buyers and admins. Status machine `OPEN → IN_PROGRESS → WAITING_FOR_SELLER → RESOLVED/CLOSED` per §19.2, threaded messages, optional `RefundRequested.v1` linked to the payment. |
| 68 | Payout Approval | `POST /api/payouts/admin/payouts`, `.../paid`, `.../run-due` | `payout-service` | Parity | Single-admin create/mark-paid as today, with an audit row on every action. Partial unique index on active payout lines prevents double payment (BR-24); cancelling a payout releases its orders. Maker-checker (a different admin must mark paid) is an optional hardening, not current behaviour. |
| 69 | System Settings | none | `admin-service` + `config` | New | `platform_setting(key, value_json, version)` with an audit trail. Commission rate, delivery fee, plan pricing and feature flags. Cached in Redis, invalidated by `SettingsChanged.v1`. |

### 9.6 Shared System (12 features)

| # | Feature | Legacy surface | Target service(s) | Status | Implementation notes |
|---:|---|---|---|---|---|
| 70 | Global Navigation and Header | Angular shell | web only | Parity | Menu and account dropdown driven by the decoded JWT role. No backend work; keep the same route guards. |
| 71 | Global Footer | Angular shell | web only | Parity | Static component; content (policies, contact, social) can later come from `admin-service` settings. |
| 72 | Responsive Layout | Angular + Tailwind | web only | Parity | Breakpoint regression suite in Playwright at 375/768/1280 px. No backend work. |
| 73 | Email Notification Service | inline `sendMail` calls | `notification-service` | Parity + fix | Transactional templates rendered server-side (Thymeleaf), driven by events through a transactional outbox, with retries, dead-letter queue and a delivery log. SMTP in dev, SES/Postmark in prod. |
| 74 | In App Notifications | `GET .../notifications` (seller only) | `notification-service` | Parity + fix | `notification(user_id, type, payload_json, read_at)`; add the buyer endpoint and `PATCH /api/notifications/:id/read`. Push via SSE; poll fallback every 60 s. |
| 75 | Image Upload Service | base64 strings in MongoDB | `media-service` | Parity + fix | S3/MinIO object storage, presigned uploads, server-side validation, virus scan hook, responsive variants (`thumb`, `card`, `full`), CDN URLs. Removes base64 from every API response. |
| 76 | Payment Gateway Integration | `payway.gateway.ts`, KHQR | `payment-service` | Parity | One `PaymentGateway` port with PayWay and KHQR adapters; shared by checkout, subscriptions and POS. Webhooks verified by signature, idempotent by `gateway_txn_id`, reconciled nightly. |
| 77 | Input Validation and Error Handling | Zod schemas + error middleware | `gateway` + all services | Parity | Bean Validation on every request DTO plus a global `@RestControllerAdvice`. Legacy paths keep the current `{error:{code,message,details}}` envelope; `/api/v1` returns RFC 9457 `ProblemDetail` carrying the same `code`. Validation failures keep their current status and field details. |
| 78 | API Documentation with Swagger | `/api-docs` | all services + `gateway` | Parity | `springdoc-openapi` per service, aggregated Swagger UI at the gateway. Non-production only, matching the current gate. |
| 79 | Logging and Monitoring | `morgan` + console | all services | Parity + fix | JSON logs with `traceId`/`spanId`/`userId` (never tokens or base64), Micrometer metrics, OpenTelemetry traces, Prometheus + Grafana + Loki, alert rules on error rate and p95 latency. |
| 80 | Security Hardening | `helmet`, `express-rate-limit`, bcrypt | `gateway` + all services | Parity + fix | Gateway rate limits (IP + user), BCrypt cost 12, security headers at the edge, input sanitisation, dependency and container scanning in CI, secrets from Vault/Secrets Manager. |
| 81 | Multi Language Support | i18n JSON in Angular | web + `catalog-service` + `store-service` | Parity | `Accept-Language` negotiation; `name_en`/`name_km` and `description_en`/`description_km` columns on catalog and store entities; fallback to English. Angular uses the same translation keys. |

### 9.7 Endpoints that must be added for full coverage

These are the only new public endpoints required. Everything else is a path-preserving re-implementation.

| Service | New endpoint | Feature(s) |
|---|---|---|
| `auth-service` | `PATCH /api/auth/me` | 36 Buyer Profile |
| `auth-service` | `GET/POST/PATCH/DELETE /api/addresses` | 37 Address Book |
| `auth-service` | `GET /api/admin/users`, already has status patch | 60 User Management |
| `auth-service` | `GET/POST/DELETE /api/v1/users/me/wishlist` (alias `/api/wishlist`) | 24 Wishlist |
| `catalog-service` | `GET /api/admin/products`, `POST /api/admin/products/:id/unpublish` | 63 Admin Products |
| `catalog-service` | `POST/PATCH/DELETE /api/admin/categories` | 64 Category Management |
| `order-service` | `GET /api/admin/orders` | 65 Order Monitoring |
| `payment-service` | `GET /api/subscriptions/plans` | 41 Plan Selection |
| `notification-service` | `GET /api/notifications`, `PATCH /api/notifications/:id/read` | 74 In-app Notifications |
| `analytics-service` | `GET /api/admin/reports` | 66 Platform Reports |
| `analytics-service` | `GET /api/seller/dashboard` | 43 Dashboard Overview |
| `support-service` | buyer + admin case endpoints | 67 Dispute Handling |
| `admin-service` | `GET/PUT /api/admin/settings` | 69 System Settings |
| `media-service` | `POST /api/media/presign`, `DELETE /api/media/:id` | 54, 75 Image Upload |

### 9.8 Features that are deliberately *not* a service

| Feature | Why it stays in the frontend |
|---|---|
| 39 Become a Seller landing page | Pure marketing route; the only backend interaction is seller registration. |
| 70 Global navigation, 71 footer, 72 responsive layout | Presentation concerns with no domain state. |
| 81 Multi-language UI switching | The translation catalogs stay in Angular; only the API fields are bilingual. |

## 10. Migration roadmap

### 10.1 Strategy

The migration uses the **strangler-fig pattern**. The existing Express API keeps running and keeps serving traffic while new Spring Boot services are built beside it. A routing layer in front of both decides, per path prefix, whether a request goes to the legacy app or to a new service. No big-bang rewrite, no dual writes on day one, and every step is independently reversible.

Three rules make this safe:

1. **The gateway is the only switch.** Clients never learn which backend served them. Flipping a prefix from `legacy` to `new` is a config change, not a deploy of the frontend.
2. **One aggregate moves at a time.** A prefix is only switched when its data has been migrated, its reads are verified against production snapshots, and its writes have a rollback path.
3. **No cross-store transactions.** Where the monolith used a single Mongo session, the new design uses a saga with explicit compensation. That compensation must be tested before the switch, not after.

### 10.2 Phase overview

| Phase | Duration | Goal | Exit criteria |
|---|---|---|---|
| 0. Foundation | 3–4 weeks | Platform, skeleton, CI/CD, observability | One trivial service deployed end-to-end through the gateway; pipelines green |
| 1. Edge and identity | 4–6 weeks | Gateway + `auth-service` + `notification-service` | All auth traffic on the new stack, legacy users can log in, tokens accepted by the legacy app |
| 2. Catalog read path | 5–7 weeks | `catalog-service`, `store-service`, `media-service` | Public browsing served by new services, base64 removed from responses |
| 3. Commerce write path | 6–8 weeks | `cart-service`, `order-service`, `payment-service` | Checkout works end-to-end with saga + compensation |
| 4. Seller and admin | 6–8 weeks | Seller dashboard, reviews, promotions, payouts, POS, support | Sellers and admins fully migrated |
| 5. Decommission | 3–4 weeks | Remove the monolith, drop Mongo, harden | Legacy app deleted, Mongo archived read-only for 90 days |

Total elapsed time with a team of 5–7 engineers: **27–37 weeks**. Sequential execution by a smaller team scales roughly linearly past that; parallel work is bounded by the dependency order below.

### 10.3 Dependency graph

```text
Phase 0  platform (config, discovery, gateway skeleton, CI)
   │
   ├── Phase 1  auth-service ──► notification-service
   │                │
   ├── Phase 2  store-service ──► catalog-service ──► media-service
   │                │                   │
   ├── Phase 3  cart-service ──────► order-service ──► payment-service
   │                                    │
   └── Phase 4  review / promotion / payout / pos / support / analytics / admin
                                        │
                                   Phase 5  decommission
```

`auth-service` is the hard dependency for everything: no other service can enforce identity until tokens are issued by the new stack or verified against the old secret. `catalog-service` and `store-service` are mutually dependent at read time (a product needs a store name), so they ship together.

### 10.4 Phase 0 — Foundation

**Build**

- Maven multi-module repository (`platform-parent`) with dependency management and a shared `platform-common` library (error model, security filters, audit base class, test fixtures).
- Spring Cloud Config Server (Git backend) and Eureka, or Consul if the team prefers a single binary.
- Gateway skeleton with a `legacy` route that forwards everything to the current Nginx upstream.
- One service deployed through the full path: build → image → registry → environment → health check → trace.
- Observability baseline: OpenTelemetry collector, Prometheus, Grafana, Loki, and alerting on the four golden signals.
- Secrets management (Vault or cloud Secrets Manager) and per-environment configuration.

**Exit criteria**

- `GET /health` on the gateway returns the aggregate status of at least one new service and the legacy app.
- A request through the gateway produces one trace spanning gateway → service → database.
- A deliberate 500 in the new service triggers a test alert.
- Rollback of the new service is a one-command operation.

**Do not skip this phase.** Every later phase pays interest on a missing platform, usually as duplicated config and inconsistent security.

### 10.5 Phase 1 — Edge and identity

**Build**

- `auth-service` with registration, login, refresh rotation, logout, email verification, password reset, profile read/update, address book and admin user management.
- `notification-service` with the outbox consumer and the five transactional templates that already exist (verification, reset, order confirmation, order status, seller approval).
- Gateway routes for `/auth/**` and `/api/auth/**` to the new service; everything else stays on legacy.
- **Token bridge**: during the transition the legacy app must accept tokens minted by `auth-service`. Two options:
  - *Shared signing key* (fastest): both stacks use the same RS256 key pair; legacy validates with the public key. Recommended for the transition only.
  - *Introspection* (cleaner): legacy calls `auth-service` to validate. Adds a network hop per request; only worth it if key distribution is a problem.

**Data migration**

1. Export `users` from MongoDB, one JSON line per document.
2. Transform in a streaming job: normalise email to lower case, map `role` values, carry `password_hash` verbatim (BCrypt is compatible), convert `_id` to UUIDv7 and keep the legacy id in `legacy_id` for traceability.
3. Load into `auth-service` Postgres with `ON CONFLICT` upserts so the job is re-runnable.
4. Run both stacks against the same user set, then dual-write registrations and password changes to the new store until cutover (a small adapter in the legacy app, or a change-data-capture job on the Mongo oplog).

**Exit criteria**

- 100% of active users can log in through the new service, verified by a scripted replay of anonymised credentials hashes.
- Refresh rotation and reuse detection pass the security test suite.
- Legacy endpoints still accept new tokens.
- Login p95 latency is not worse than the legacy baseline.

### 10.6 Phase 2 — Catalog and store read path

**Build**

- `store-service`: stores, applications, categories, collections, warehouses, opening hours.
- `catalog-service`: products, variants, categories, stock, search index.
- `media-service`: presigned upload, variants, CDN.
- Read APIs first, behind the existing paths. Writes stay on legacy until reads are stable.

**Data migration**

- Stores and products are exported with their embedded images. Images are the bulk of the data (base64 in Mongo), so the job streams documents, decodes images, uploads to object storage, and writes back only the resulting `media_id` and URLs.
- Product documents are normalised: arrays of embedded variants become rows, category strings become FK references resolved through a slug map, prices are converted to `numeric(14,2)` in the store currency.
- Build the OpenSearch index from the migrated rows, then replay `ProductUpdated.v1` for anything that changed during the load.

**Dual-read verification**

Run a shadow comparison for two weeks: send every catalog read to both stacks and diff the normalised payloads. Track a mismatch rate; switch only when it is below 0.1% and every remaining diff is explained (for example, ordering ties).

**Exit criteria**

- `/api/products`, `/api/products/:id`, `/api/categories`, `/api/sellers*` served by new services.
- `/api/products` response size drops from ~3.9 MB to under 200 KB for a 24-item page.
- Search returns Khmer and English results with the same relevance ordering as the current implementation, or better.
- Image URLs resolve from the CDN with correct cache headers.

### 10.7 Phase 3 — Commerce write path

This is the riskiest phase. Checkout spans four services and real money.

**Build**

- `cart-service` with server-side totals.
- `order-service` with the state machine, price re-validation, stock reservation and status history.
- `payment-service` with PayWay, KHQR and the webhook pipeline.
- The checkout saga with explicit compensation for each step.

**Switch order**

1. Cart reads (safe, no money).
2. Cart writes.
3. Order creation in **shadow mode**: the new service computes the order but the legacy service persists it; compare the two results without charging.
4. Order creation for a small cohort (staff accounts, then 5% of traffic).
5. Payment initiation for the same cohort.
6. Full traffic.

**Data migration**

- Orders are historical and immutable except for status. Migrate them last, in a single batch, with `legacy_id` preserved so support links keep working.
- Order lines are denormalised snapshots of product title and price at purchase time — do **not** re-resolve them from the current catalog.
- Stock is recomputed from the catalog plus open orders rather than copied from Mongo, because the legacy reserved-stock fields are not trustworthy.

**Exit criteria**

- A scripted end-to-end purchase succeeds against PayWay sandbox, including webhook, status transition, stock decrement and cart clear.
- Killing the payment service mid-saga leaves the order in `PENDING_PAYMENT` and releases stock after the timeout — verified by a chaos test.
- Duplicate webhooks do not double-charge and do not double-decrement stock.
- Reconciliation report for a full day matches the gateway settlement file to the cent.

### 10.8 Phase 4 — Seller, admin, and the long tail

Workstreams can now run in parallel because the core is stable.

| Workstream | Services | Notes |
|---|---|---|
| Seller experience | `analytics-service`, `payout-service`, `review-service` | Dashboard composition, ledger-derived balances, review moderation |
| Growth | `promotion-service` | Slides, campaigns, paid placement; depends on `payment-service` |
| Operations | `pos-service`, `support-service` | POS is offline-tolerant and needs its own device sync design |
| Administration | `admin-service` | Settings, moderation queues, reports |
| Intelligence | `analytics-service` | Read models fed by events; backfill from migrated history |

**Data migration notes**

- Payout history is reconstructed from orders and commission rules, not copied blindly. Any legacy payout marked paid must reconcile against the bank statement before it is loaded.
- POS shifts and cash movements are migrated per store with an explicit opening balance so the first new shift reconciles.
- Reviews are migrated with their natural key `(buyer_id, order_id, product_id)` re-derived from the legacy document; reviews that cannot be linked become `UNVERIFIED` rather than being dropped.

### 10.9 Cutover per prefix

For each path prefix the switch is a four-step operation:

1. **Shadow** — mirror traffic to the new service, compare responses, write nothing.
2. **Canary** — route 5% of traffic (sticky by user id) to the new service.
3. **Ramp** — 25% → 50% → 100% over at least 48 hours per step, watching error rate, latency and business metrics.
4. **Retire** — remove the legacy route after a quiet period of at least one week.

Every step is a gateway configuration change with a documented rollback: flip the weight back to 0%. No database rollback is required because the legacy database remains authoritative until the prefix is fully retired.

### 10.10 Freeze windows and backfill

- **No schema-destructive change** on the legacy Mongo database until Phase 5.
- During a ramp, writes to a prefix are **single-writer**. If the new service owns writes, the legacy app must not also write that aggregate. This is why cart and order moves are sequenced, not parallel.
- Backfills run as re-runnable jobs keyed by `legacy_id`, throttled to protect production, and always followed by a count-and-checksum report.

### 10.11 Rollback plan

| Failure | Rollback | Data consequence |
|---|---|---|
| New service returns errors | Set gateway weight to 0 for the prefix | None; legacy is still authoritative |
| Bad migration batch | Re-run from the last checkpoint; `legacy_id` makes it idempotent | None if the new tables are append-only during the load |
| Split-brain writes (both stacks wrote) | Stop the new writer, reconcile by `updated_at`, replay the newer record | Manual reconciliation required; this is why dual-write is avoided |
| Payment inconsistency | Freeze checkout, reconcile against gateway settlement, replay events from the outbox | Refunds issued for any double charge |
| Data corruption in new store | Restore the Postgres volume, replay events from the outbox since the snapshot | Bounded by outbox retention (7 days minimum) |

The rollback decision owner is the on-call lead, with a pre-agreed threshold: more than 1% error rate or any payment discrepancy for 5 minutes triggers automatic rollback of the canary.

### 10.12 Phase 5 — Decommission

1. Freeze the legacy app: read-only mode, no new writes.
2. Final delta sync of any remaining aggregates.
3. Archive the Mongo database to object storage, keep it readable for 90 days.
4. Remove the legacy route from the gateway and delete the deployment.
5. Remove the temporary token bridge and rotate keys.
6. Delete dead code, feature flags and migration scripts from the new repository; keep the scripts in an `ops/migration` folder for audit.

### 10.13 What can go wrong, and the early warning

| Risk | Early signal | Mitigation built into the plan |
|---|---|---|
| Catalog payload still too large | Response size metric trending up | Summary DTOs enforced by contract test; no base64 allowed by lint rule |
| Auth latency regression | p95 login > 400 ms | Connection pool sizing, BCrypt cost tuned, Redis for lockout counters |
| Saga stuck orders | Orders in `PENDING_PAYMENT` older than 30 min | Timeout worker + alert + daily reconciliation |
| Stock oversell | Negative availability attempts in logs | DB check constraint + reservation ledger |
| Search relevance complaints | Click-through rate drop on search | A/B the analyzer before switching the prefix |
| Team blocked on platform | Tickets about missing config/secrets | Phase 0 exit criteria are non-negotiable |

## 11. Project structure and code conventions

### 11.1 Repository strategy

**Recommendation: one monorepo, one Maven reactor, one deployable per module.**

A monorepo is the right default here because all 16 services share the same DTO conventions, error model, security filters and test fixtures, and because the team is small. The costs of polyrepo (version skew, duplicated pipelines, cross-repo change coordination) outweigh the isolation benefits at this size.

Use **path-filtered CI**: a change under `services/catalog-service/**` builds and tests only that module and its dependants, not all 16.

```text
khmer-craft-share/
├── pom.xml                          # aggregator + dependency management
├── mvnw, mvnw.cmd, .mvn/            # committed wrapper (no local Maven needed)
├── .editorconfig
├── .gitignore
├── README.md
├── docs/
│   ├── spring-boot-microservices-migration.md
│   ├── features/khmer-craft-features.csv
│   ├── adr/                         # architecture decision records
│   └── api/                         # exported OpenAPI specs
├── platform/
│   ├── platform-common/             # errors, DTO base types, clocks, IDs
│   ├── platform-security/           # JWT resource-server config, RBAC helpers
│   ├── platform-messaging/          # outbox, envelope, publisher/consumer base
│   ├── platform-observability/      # tracing, metrics, logback defaults
│   └── platform-test/               # Testcontainers base classes, fixtures
├── platform-services/
│   ├── gateway/
│   ├── config-server/
│   └── discovery-server/
├── services/
│   ├── auth-service/
│   ├── store-service/
│   ├── catalog-service/
│   ├── cart-service/
│   ├── order-service/
│   ├── payment-service/
│   ├── payout-service/
│   ├── promotion-service/
│   ├── review-service/
│   ├── notification-service/
│   ├── support-service/
│   ├── pos-service/
│   ├── admin-service/
│   ├── media-service/
│   ├── analytics-service/
│   └── share-service/
├── contracts/                       # OpenAPI + AsyncAPI + Pact files
├── deploy/
│   ├── docker/                      # Dockerfiles that are not per-module
│   ├── compose/                     # docker-compose.*.yml per environment
│   ├── helm/
│   └── terraform/
└── ops/
    ├── migration/                   # export/transform/load scripts
    └── runbooks/
```

Legacy code stays where it is (`apps/api`, `apps/web`, `gateway/`) until Phase 5. Add the new tree at the repository root rather than restructuring the legacy folders — moving files creates noise in every diff during the migration.

### 11.2 Aggregator POM

```xml
<!-- pom.xml -->
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>

  <groupId>com.khmercraft</groupId>
  <artifactId>khmercraft-platform</artifactId>
  <version>1.0.0-SNAPSHOT</version>
  <packaging>pom</packaging>

  <parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>3.5.0</version>
    <relativePath/>
  </parent>

  <properties>
    <java.version>21</java.version>
    <spring-cloud.version>2025.0.0</spring-cloud.version>
    <mapstruct.version>1.6.3</mapstruct.version>
    <springdoc.version>2.8.6</springdoc.version>
    <testcontainers.version>1.20.4</testcontainers.version>
  </properties>

  <modules>
    <module>platform/platform-common</module>
    <module>platform/platform-security</module>
    <module>platform/platform-messaging</module>
    <module>platform/platform-observability</module>
    <module>platform/platform-test</module>
    <module>platform-services/gateway</module>
    <module>platform-services/config-server</module>
    <module>platform-services/discovery-server</module>
    <module>services/auth-service</module>
    <!-- ... one line per service ... -->
  </modules>

  <dependencyManagement>
    <dependencies>
      <dependency>
        <groupId>org.springframework.cloud</groupId>
        <artifactId>spring-cloud-dependencies</artifactId>
        <version>${spring-cloud.version}</version>
        <type>pom</type>
        <scope>import</scope>
      </dependency>
      <dependency>
        <groupId>com.khmercraft</groupId>
        <artifactId>platform-common</artifactId>
        <version>${project.version}</version>
      </dependency>
      <!-- platform-security, platform-messaging, ... -->
    </dependencies>
  </dependencyManagement>

  <build>
    <pluginManagement>
      <plugins>
        <plugin>
          <groupId>org.apache.maven.plugins</groupId>
          <artifactId>maven-compiler-plugin</artifactId>
          <configuration>
            <release>21</release>
            <parameters>true</parameters>
            <annotationProcessorPaths>
              <path>
                <groupId>org.mapstruct</groupId>
                <artifactId>mapstruct-processor</artifactId>
                <version>${mapstruct.version}</version>
              </path>
            </annotationProcessorPaths>
          </configuration>
        </plugin>
      </plugins>
    </pluginManagement>
  </build>
</project>
```

Notes:

- `<parameters>true</parameters>` is required for Spring 6+ parameter-name binding without `-parameters` surprises.
- Pin Spring Cloud explicitly; the Boot parent does not manage it.
- Use `mvn -pl services/catalog-service -am test` for a fast local loop.
- Enable Maven Enforcer to fail the build on a JDK below 21 — this prevents the "works on my machine with Java 11" failure mode.

### 11.3 Service module layout

Each service is a single Spring Boot application with **package-by-feature**, not package-by-layer. A feature package owns its controller, service, repository, entity and DTOs so a change stays local.

```text
services/catalog-service/
├── pom.xml
├── Dockerfile
└── src/
    ├── main/
    │   ├── java/com/khmercraft/catalog/
    │   │   ├── CatalogApplication.java
    │   │   ├── config/                 # beans, security, OpenAPI, Jackson
    │   │   ├── product/
    │   │   │   ├── ProductController.java
    │   │   │   ├── ProductService.java
    │   │   │   ├── ProductRepository.java
    │   │   │   ├── Product.java        # entity
    │   │   │   ├── ProductMapper.java  # MapStruct
    │   │   │   ├── dto/                # records
    │   │   │   └── event/              # published/consumed events
    │   │   ├── category/
    │   │   ├── inventory/
    │   │   ├── search/
    │   │   └── shared/                 # local helpers only
    │   └── resources/
    │       ├── application.yml
    │       ├── application-local.yml
    │       ├── db/migration/           # Flyway V1__init.sql ...
    │       └── messages/               # i18n error messages
    └── test/
        ├── java/com/khmercraft/catalog/
        │   ├── product/ProductControllerTest.java   # @WebMvcTest
        │   ├── product/ProductServiceTest.java      # plain unit
        │   └── it/CatalogIT.java                    # Testcontainers
        └── resources/
```

**Layer rules**

- Controller: HTTP only. Validates input, maps to a command/query, returns a DTO. No business rules, no repository access.
- Service: transactions, invariants, domain events. `@Transactional` lives here, never on the controller.
- Repository: Spring Data interfaces. Custom queries use `@Query` or a `Specification`; no string concatenation.
- Entity: never returned from a controller. DTOs are `record`s; MapStruct maps between them.
- Event: published through the outbox inside the same transaction as the state change.

### 11.4 `application.yml` conventions

```yaml
spring:
  application:
    name: catalog-service
  datasource:
    url: ${DB_URL:jdbc:postgresql://localhost:5432/catalog}
    username: ${DB_USER:catalog}
    password: ${DB_PASSWORD:catalog}
    hikari:
      maximum-pool-size: 10
      minimum-idle: 2
      connection-timeout: 3000
  jpa:
    open-in-view: false          # always false in a service
    hibernate:
      ddl-auto: validate         # Flyway owns the schema
    properties:
      hibernate.jdbc.batch_size: 50
      hibernate.order_inserts: true
  flyway:
    enabled: true
    locations: classpath:db/migration
  rabbitmq:                      # or kafka, per environment
    host: ${MQ_HOST:localhost}
    port: ${MQ_PORT:5672}
    username: ${MQ_USER:guest}
    password: ${MQ_PASSWORD:guest}
  security:
    oauth2:
      resourceserver:
        jwt:
          issuer-uri: ${JWT_ISSUER:http://auth-service:9000}
          jwk-set-uri: ${JWT_JWK_SET_URI:http://auth-service:9000/.well-known/jwks.json}

server:
  port: 8080
  shutdown: graceful
  error:
    include-message: never      # errors go through ProblemDetail
    include-stacktrace: never

management:
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health.probes.enabled: true
  tracing.sampling.probability: ${TRACE_SAMPLE:0.1}

logging:
  pattern.console: "%d{ISO8601} %-5level [%X{traceId:-},%X{spanId:-}] %logger{36} - %msg%n"

resilience4j:
  circuitbreaker.instances.payment:
    sliding-window-size: 20
    failure-rate-threshold: 50
    wait-duration-in-open-state: 10s

khmercraft:
  media.base-url: ${MEDIA_BASE_URL:http://localhost:8085}
  payment.gateway: ${PAYMENT_GATEWAY:payway}
```

Rules:

- **No secrets in YAML.** Everything sensitive comes from environment variables or the secret manager, referenced as `${...}`.
- One file per environment, named `application-<env>.yml`, and the active profile set by the deployment, never committed with credentials.
- `open-in-view: false` and `ddl-auto: validate` are non-negotiable. They prevent lazy-loading in views and accidental schema drift.

### 11.5 Shared platform libraries

| Module | Contains | Must not contain |
|---|---|---|
| `platform-common` | `ProblemDetail` factory, error codes enum, `Money`, `PageResponse<T>`, `IdGenerator` (UUIDv7), audit base entity, clock bean | Spring Web, JPA, any domain type |
| `platform-security` | Resource-server configuration, `CurrentUser` resolver, `@RequireRole`, ownership guard helpers, token claim names | Business roles (those live per service) |
| `platform-messaging` | Event envelope, outbox entity + relay, idempotent consumer base, DLQ naming, trace propagation | Publisher-specific business events |
| `platform-observability` | Logback JSON encoder, Micrometer common tags, health contributors, Feign/WebClient interceptors | Dashboards (those live in infra) |
| `platform-test` | `AbstractIntegrationTest` (Postgres + Rabbit + Redis containers), JWT test factory, fixture builders | Production dependencies |

Keep these libraries **thin**. A shared library that grows business logic turns into a distributed monolith with a compile-time lockstep upgrade.

### 11.6 Code conventions

**Naming**

- Packages: `com.khmercraft.<service>.<feature>`.
- Controllers: `<Aggregate>Controller`; services `<Aggregate>Service`; repositories `<Aggregate>Repository`.
- DTOs: `<Aggregate>Response`, `<Aggregate>Summary`, `Create<Aggregate>Request`, `Update<Aggregate>Request`.
- Events: `<Aggregate><PastTenseVerb>V1`, for example `OrderPlacedV1`, `StockReservedV1`.
- Database: `snake_case` tables in plural, `snake_case` columns, `fk_`/`idx_`/`uq_`/`ck_` prefixes on constraints, `V<n>__<description>.sql` Flyway files.

**API**

- JSON is `camelCase`; dates are ISO-8601 with offset; money is `{ "amount": "12.50", "currency": "USD" }` — never a float.
- IDs are UUIDv7 strings in APIs and `uuid` in the database. Legacy ids are exposed only in admin compatibility fields.
- Errors carry a stable `code`, for example `INSUFFICIENT_STOCK`. Legacy paths render the existing `{ "error": { "code", "message", "details" } }` envelope; `/api/v1` renders RFC 9457 `ProblemDetail` with `code` as an extension property. One `GlobalExceptionHandler` chooses the shape by path, so the Angular client needs no change.
- Pagination: `?page=0&size=24&sort=createdAt,desc`, response `{ "items": [], "page": 0, "size": 24, "total": 123, "hasNext": true }`.
- Mutating endpoints that can be retried require `Idempotency-Key`; the key and response hash are stored for 24 h.

**Transactions**

- One aggregate per transaction. Do not span services inside `@Transactional`.
- Publish events through the outbox in the same transaction; the relay publishes after commit.
- Use `@Transactional(readOnly = true)` for queries and set a statement timeout (for example `5s`) per service.

**Concurrency**

- Optimistic locking with `@Version` on mutable aggregates.
- Stock changes use one conditional update: `UPDATE products SET stock = stock - :q, sold_count = sold_count + :q WHERE id = :id AND status = 'ACTIVE' AND stock >= :q`. Zero rows updated means `409 INSUFFICIENT_STOCK`. Cancellation reverses the same statement with the signs swapped.
- Payout release is guarded by the partial unique index on active `payout_lines(order_id)` (BR-24), so a double click cannot pay an order twice.

**Logging**

- Structured JSON in every environment except local.
- Never log passwords, tokens, full email bodies, card data or base64 payloads. Mask phone numbers and emails in analytics logs.
- Every log line carries `traceId`, `spanId`, `userId` (when authenticated) and `service`.

**Nullability and validation**

- DTO fields use `@NotNull`, `@NotBlank`, `@Size`, `@Positive`, `@Email` and custom validators such as `@KhmerPhone`.
- Entities use `@Column(nullable = false)` explicitly; do not rely on defaults.
- Optional values use `Optional<T>` in repositories, nulls at API boundaries are forbidden.

### 11.7 Dockerfile pattern

Multi-stage, layered jar, non-root, deterministic.

```dockerfile
# services/catalog-service/Dockerfile
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY mvnw .
COPY .mvn .mvn
COPY pom.xml .
COPY platform platform
COPY platform-services platform-services
COPY services services
RUN ./mvnw -q -pl services/catalog-service -am -DskipTests package

FROM eclipse-temurin:21-jre AS runtime
RUN groupadd -r app && useradd -r -g app app
WORKDIR /app
COPY --from=build /workspace/services/catalog-service/target/*.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-XX:+UseZGC","-jar","app.jar"]
```

Build context is the repository root, not the module directory — the `COPY` lines above assume that. Add a `.dockerignore` for `node_modules`, `dist`, `.git`, `target`.

### 11.8 Local development compose

```yaml
# deploy/compose/docker-compose.dev.yml (abridged)
services:
  postgres:
    image: postgres:17-alpine
    environment:
      POSTGRES_USER: khmercraft
      POSTGRES_PASSWORD: khmercraft
    ports: ["5432:5432"]
    volumes: ["pgdata:/var/lib/postgresql/data"]

  redis:
    image: redis:7-alpine
    ports: ["6379:6379"]

  rabbitmq:
    image: rabbitmq:4-management-alpine
    ports: ["5672:5672", "15672:15672"]

  opensearch:
    image: opensearchproject/opensearch:2
    environment:
      discovery.type: single-node
      DISABLE_SECURITY_PLUGIN: "true"
    ports: ["9200:9200"]

  minio:
    image: minio/minio
    command: server /data --console-address ":9001"
    environment:
      MINIO_ROOT_USER: minio
      MINIO_ROOT_PASSWORD: minio123
    ports: ["9000:9000", "9001:9001"]
    volumes: ["miniodata:/data"]

  mailpit:
    image: axllent/mailpit
    ports: ["1025:1025", "8025:8025"]

volumes:
  pgdata:
  miniodata:
```

Run the infrastructure once, then start services from the IDE. Do not containerise services during development — hot reload and debugger attachment matter more than parity, which is covered by integration tests.

**Java 11 warning:** the repository machine currently has Java 11 and no Maven. Install Temurin 21 and use `./mvnw`, or run `docker run --rm -v "$PWD":/w -w /w eclipse-temurin:21-jdk ./mvnw verify`. Nothing in this blueprint compiles on Java 11.

### 11.9 Frontend changes

The Angular app changes as little as possible. The required edits are:

1. Replace the base URL with the gateway URL (already a single origin via Nginx).
2. Remove base64 image handling; use the `imageUrl` fields returned by the API, with `srcset` for variants.
3. Add the wishlist, address book, admin product/category/order and buyer notification screens that back the new endpoints in §9.7.
4. Keep the existing route guards; add a role check for the new admin routes.
5. Add the i18n keys for new labels; no structural change to the translation service.

Everything else — route paths, component structure, service method names — stays intact so that the backend migration does not force a frontend rewrite.

## 12. Testing strategy

### 12.1 Shape of the suite

Microservices multiply integration points, so the suite must be weighted toward fast tests with a thin, deliberate layer of slow ones.

| Layer | Share of tests | Runtime budget | Runs on |
|---|---:|---|---|
| Unit (domain, state machine, pricing, commission) | ~65% | < 2 min total | Every save / pre-commit |
| Slice (`@WebMvcTest`, `@DataJpaTest`, JSON contract) | ~20% | < 5 min | Every push |
| Integration (Testcontainers: Postgres, Rabbit, Redis) | ~10% | < 15 min | Every PR |
| Contract (Pact / OpenAPI diff) | ~3% | < 5 min | Every PR |
| End-to-end (Playwright against compose) | ~2% | < 20 min | Nightly + pre-release |

Coverage targets are per module, not global: **80% line coverage on domain/service packages**, and 100% branch coverage on the four money-critical units — order state machine, price calculation, commission/payout calculation, and stock reservation.

Do not chase coverage on generated code, DTOs or configuration classes. Configure JaCoCo excludes and fail the build only on the domain packages.

### 12.2 Unit tests

Pure JUnit 5 + AssertJ, no Spring context.

Must-have unit suites:

- `OrderStateMachineTest` — every legal transition and every illegal one, table-driven from the lifecycle definition. Include the buyer/seller/admin actor matrix.
- `PricingTest` — line totals, the flat delivery fee (`3.50`, free at `50`), no discount stacking, and rounding to two decimals with `HALF_UP`; plus the "never trust client totals" rule.
- `CommissionTest` — platform commission rate, rounding, refund proration, negative-balance (COD) handling.
- `PayoutScheduleTest` — period boundaries, settlement delay, duplicate prevention.
- `StockReservationTest` — reserve, release, partial release, oversell rejection, idempotent replay.
- `PaymentSignatureTest` — PayWay signature generation and verification against known vectors; tampered payload rejection.
- `TokenServiceTest` — refresh rotation, reuse detection, expiry, denylist.
- `ReviewEligibilityTest` — delivered-only, one per order item, verified-purchase flag.

Use parameterised tests for state machines and money math; they are the highest-value tests in the system.

### 12.3 Slice tests

**Web slice** (`@WebMvcTest` + `MockMvc`): status codes, validation errors, `ProblemDetail` shape, security rules (401 vs 403 vs 404), pagination defaults. Mock the service layer.

**Persistence slice** (`@DataJpaTest` + Testcontainers Postgres, never H2): unique constraints, partial indexes, check constraints, optimistic locking, and every custom query. H2 hides exactly the failures that matter (partial indexes, `ON CONFLICT`, JSONB), so it is banned.

**Mapping tests**: MapStruct-generated mappers compared against golden JSON fixtures. A field rename then fails loudly instead of silently dropping data.

### 12.4 Integration tests

One `AbstractIntegrationTest` in `platform-test` starts Postgres, RabbitMQ and Redis once per JVM (singleton containers) and wires the application with `@SpringBootTest(webEnvironment = RANDOM_PORT)`.

Cover per service:

- Full request → database → response for each endpoint.
- Outbox: state change and event row committed in one transaction; relay publishes exactly once.
- Consumer idempotency: the same message delivered twice changes state once.
- Flyway migrations from an empty database, and from the previous release's schema (forward-compatibility check).
- Cross-service call behaviour with WireMock stubs: timeout, 5xx, and circuit-breaker open.

### 12.5 Contract tests

Two directions:

1. **Consumer-driven (Pact).** The Angular client and each calling service are consumers. Publish pacts to a broker; providers verify in CI. Minimum set: `web → gateway → catalog/store/order`, `order → catalog`, `order → cart`, `order → payment`, `payment → store`, `notification` consumers.
2. **OpenAPI diff.** Export the spec on every build and fail on a breaking change to an existing path unless the PR carries a `breaking-api` label. This protects the legacy-compatible paths during migration.

AsyncAPI contracts cover event schemas. Every event has a JSON Schema in `contracts/asyncapi/`; producers validate before publish and consumers validate on receive in tests.

### 12.6 Event and saga tests

- **Outbox relay test** — kill the relay mid-batch, restart, assert no duplicates and no gaps.
- **Saga happy path** — order placed → stock reserved → payment authorised → order paid, with cart cleared.
- **Saga compensation** — payment declined releases stock; stock reservation timeout cancels the order; refund failure leaves the order in `REFUND_PENDING` and alerts.
- **Chaos** — stop `payment-service` and `catalog-service` with Toxiproxy or Testcontainers network rules and assert the documented behaviour: circuit breaker opens, request fails fast with `503`, no partial state.
- **Replay** — replay a day of events into a fresh read model and compare against the live one.

These tests are slow and flaky by nature. Run them nightly and on any change to saga code, not on every push.

### 12.7 End-to-end tests

Playwright against the docker-compose stack, seeded with a deterministic dataset.

Critical journeys (each one test, no duplication):

1. Guest browses → searches → filters → opens product → adds to cart as a new buyer → registers → checks out with sandbox PayWay → sees confirmation.
2. Buyer cancels a pending order → stock restored → order shows `CANCELLED`.
3. Seller registers → admin approves → seller pays subscription → adds product with image → order arrives → status to `DELIVERED`.
4. Buyer reviews a delivered item → seller replies → review visible publicly.
5. Admin suspends a buyer → buyer's next request returns `401` → reactivate → login works.
6. POS: open shift → sell → cash movement → close shift → report reconciles.
7. Khmer/English switch preserves the current page and cart.

Run at 375 px, 768 px and 1280 px for journey 1 only; the rest at desktop width.

### 12.8 Security tests

- Authentication matrix test: every endpoint × every role × owner/non-owner, asserting the exact status (`401` unauthenticated, `403` wrong role on a public-scope action, `404` cross-tenant resource).
- Token tests: expired, wrong issuer, wrong audience, `alg: none`, tampered payload, revoked `jti`.
- Injection: SQL injection strings through every query parameter, XSS payloads through product/store text fields, path traversal on upload filenames.
- Upload: oversized file, wrong MIME, double extension, polyglot image.
- Rate limiting: burst login attempts trigger `429`; repeated failures for one account trigger `423` lockout for 15 minutes.
- Dependency and container scans in CI (OWASP Dependency-Check or Trivy), failing on high severity.
- ZAP baseline scan against the compose stack nightly.

### 12.9 Performance tests

Use k6 (or Gatling) with three profiles:

| Profile | Load | Purpose | Pass criteria |
|---|---|---|---|
| Smoke | 5 VU, 2 min | Sanity after deploy | 0% errors |
| Load | 200 VU, 15 min, realistic mix | Normal peak | p95 < 400 ms reads, < 800 ms checkout, < 1% errors |
| Stress | ramp to 1000 VU | Find the knee | No cascading failure; circuit breakers open predictably; recovery < 2 min |

Scenarios: product listing, search, product detail, cart mutation, checkout, seller dashboard, admin overview. Seed at least 50k products and 500k orders so indexes are exercised realistically.

Track **response size** as a first-class metric: a regression above 250 KB for a 24-item product page fails the build, because that is the defect being fixed.

### 12.10 Migration-specific tests

- **Row-count and checksum reconciliation** between Mongo and Postgres per collection, with a tolerance of zero for money-bearing collections.
- **Sampled field comparison**: for 1,000 random records per collection, compare every mapped field after normalisation.
- **Idempotency**: run each ETL job twice; the second run must change nothing.
- **Shadow-read diff** harness that reports mismatch rate per endpoint, with an allowlist for known-benign ordering differences.
- **Rollback rehearsal**: restore the Postgres snapshot, replay the outbox, verify the state matches.

### 12.11 Test data

- Factories/builders in `platform-test` produce valid aggregates with sensible defaults.
- Golden datasets are versioned in `contracts/fixtures` and loaded by Flyway in the test profile.
- Never share a database between parallel test classes; use one schema per test class or `@Transactional` rollback where safe.
- No production data in tests. Anonymise any sample extracted from production (hash emails, drop phones and addresses).

### 12.12 CI gates

A pull request cannot merge unless all of the following pass:

1. Compile + Enforcer (Java 21).
2. Unit and slice tests for affected modules.
3. Integration tests for affected modules.
4. Contract verification.
5. Static analysis (SpotBugs or Error Prone, plus Checkstyle/Spotless formatting).
6. Dependency and container vulnerability scan.
7. OpenAPI breaking-change check.
8. Coverage threshold on domain packages.
9. Docker image builds.

Nightly: full integration suite, saga chaos tests, Playwright journeys, ZAP baseline, performance smoke.

## 13. Observability and operations

### 13.1 Service level objectives

Define SLOs per user journey, not per pod.

| Journey | SLI | SLO (30-day) |
|---|---|---|
| Browse and search | availability of `GET /api/products*` | 99.9%, p95 < 400 ms |
| Product detail | availability + latency | 99.9%, p95 < 300 ms |
| Add to cart | success rate | 99.5%, p95 < 500 ms |
| Checkout | successful order creation | 99.5%, p95 < 800 ms |
| Payment callback | processed within 60 s | 99.9% |
| Seller dashboard | availability | 99.5%, p95 < 1 s |
| Admin overview | availability | 99.0%, p95 < 1.5 s |

Error budget policy: when a journey burns 50% of its monthly budget, feature work on that service pauses until reliability is restored.

### 13.2 Logging

- JSON to stdout; the platform ships to Loki (or CloudWatch/OpenSearch).
- Mandatory fields: `timestamp`, `level`, `service`, `traceId`, `spanId`, `userId`, `route`, `status`, `durationMs`, `code`.
- `code` is the stable error code from `ProblemDetail`, which makes error dashboards trivial.
- Log levels: `INFO` for state changes and outbound calls, `WARN` for retries and degraded paths, `ERROR` only for actionable failures. A `4xx` is never `ERROR`.
- Redaction filter at the encoder level for `password`, `token`, `authorization`, `cookie`, `card`, and any field longer than 4 KB (catches base64).
- Sampling: 100% of errors, 10% of successful requests, all slow requests (> 1 s).

### 13.3 Metrics

Every service exposes `/actuator/prometheus` with common tags `service`, `version`, `environment`, `instance`.

**Automatic (Micrometer)**

- `http_server_requests_seconds` histogram with buckets tuned to the SLOs (50 ms … 5 s).
- JVM: heap, GC pause, threads, class loading.
- Hikari: active, idle, pending, acquisition time.
- Rabbit/Kafka consumer lag, publish failures.
- Resilience4j: state, failure rate, slow calls.

**Custom business metrics**

| Metric | Type | Why |
|---|---|---|
| `orders_created_total{status}` | counter | Detect a drop in checkout before support does |
| `order_value_total{currency}` | counter | Revenue monitoring independent of analytics |
| `stock_reservation_failures_total` | counter | Early oversell / contention signal |
| `payment_webhook_total{result}` | counter | Gateway health and signature failures |
| `payment_settlement_diff_amount` | gauge | Money reconciliation drift |
| `payouts_pending_total` | gauge | Operational backlog |
| `saga_timeouts_total{saga}` | counter | Stuck workflows |
| `search_zero_result_rate` | gauge | Catalog quality |
| `media_upload_bytes_total` | counter | Storage growth and abuse |

### 13.4 Tracing

- OpenTelemetry SDK with W3C `traceparent` propagation through the gateway, Feign/WebClient, Rabbit headers and Kafka headers.
- One trace per user request, one span per service hop, one span per database call (via the JDBC instrumentation), one span per outbound HTTP call.
- Add span attributes: `order.id`, `store.id`, `payment.provider`, `http.route`. Never add PII.
- Sampling: 10% head-based in production, 100% for errors and for any trace slower than 1 s (tail-based sampling in the collector).
- Trace-to-log correlation is mandatory: the log line carries `traceId`, and Grafana links logs ↔ traces.

### 13.5 Dashboards

Four dashboards, each answering a question:

1. **Platform health** — request rate, error rate, p50/p95/p99, saturation per service, dependency health, consumer lag.
2. **Checkout funnel** — cart created → checkout started → payment initiated → payment confirmed → order paid, with drop-off at each step.
3. **Money** — GMV, refunds, payouts pending, settlement diff, commission, failed webhooks.
4. **Catalog quality** — zero-result searches, top queries, index freshness lag, product page size, image 404 rate.

Every dashboard has a link to its runbook.

### 13.6 Alerting

Alert on symptoms, page on user impact, and keep the page count low.

| Alert | Condition | Severity | Runbook |
|---|---|---|---|
| Checkout failing | order creation error rate > 2% for 5 min | Page | `runbooks/checkout.md` |
| Payment webhook stalled | no successful callback for 10 min during business hours | Page | `runbooks/payments.md` |
| Auth failing | login error rate > 5% for 5 min | Page | `runbooks/auth.md` |
| Error budget burn | 2% budget in 1 h (fast burn) | Page | per service |
| Catalog latency | p95 > 800 ms for 10 min | Ticket | `runbooks/catalog.md` |
| Consumer lag | > 10k messages for 10 min | Ticket | `runbooks/messaging.md` |
| Saga stuck | > 20 orders in `PENDING_PAYMENT` older than 30 min | Ticket | `runbooks/orders.md` |
| Disk/DB saturation | Postgres connections > 80% or disk > 85% | Ticket | `runbooks/database.md` |
| Settlement mismatch | diff > 0 for one settlement day | Page (finance) | `runbooks/reconciliation.md` |

Every alert must have a runbook and an owner. An alert without a runbook is deleted.

### 13.7 Health checks

- `/actuator/health/liveness` — process is alive, no dependency checks.
- `/actuator/health/readiness` — database reachable, migrations applied, broker connection up (or degraded mode active).
- Readiness must fail fast; a hung readiness probe is worse than a failing one.
- Kubernetes uses liveness for restart and readiness for traffic. Never point both at the same deep check — a database blip would restart every pod.

### 13.8 Operational runbooks

Minimum set to write during Phase 0:

| Runbook | Covers |
|---|---|
| `deploy-rollback.md` | How to roll back a service and the gateway weight |
| `database-failover.md` | Postgres promotion, connection-pool recovery, read-only mode |
| `messaging.md` | DLQ inspection, replay, poison message handling |
| `payments.md` | Webhook backlog, gateway outage, manual reconciliation, refunds |
| `orders.md` | Stuck sagas, manual status correction, stock repair |
| `payouts.md` | Freeze payouts, correct a batch, reverse a transfer |
| `security-incident.md` | Key rotation, token revocation, breach notification steps |
| `data-repair.md` | Safe scripted corrections with audit trail |

Each runbook is short: symptom, dashboards, first three checks, decision tree, escalation contacts.

### 13.9 Operational readiness checklist

- [ ] Every service has dashboards, alerts and a runbook.
- [ ] Every service has a documented owner and on-call rotation.
- [ ] Graceful shutdown verified (`server.shutdown: graceful`, pre-stop hook in Kubernetes).
- [ ] Connection pools sized against the database limit, not guessed.
- [ ] Backups tested by an actual restore, quarterly.
- [ ] Disaster recovery has a measured RTO/RPO: target RTO 1 h, RPO 5 min with PITR.
- [ ] Cost per service is tracked; idle preview environments are torn down nightly.
- [ ] A game day has been run: kill a database, a broker, and a payment provider in staging.

## 14. DevOps and deployment

### 14.1 Environments

| Environment | Purpose | Data | Lifetime |
|---|---|---|---|
| `local` | Developer machine, compose infra | Seeded fixtures | Persistent |
| `ci` | Ephemeral, Testcontainers | Generated | Per job |
| `dev` | Shared integration, continuous deploy from `main` | Synthetic | Persistent |
| `staging` | Production parity, release candidate, load tests | Anonymised subset | Persistent |
| `prod` | Live | Real | Persistent |
| `preview` | Per-PR ephemeral namespace | Fixtures | Deleted on merge |

Staging must run the **same** container images, the same migration path and the same configuration structure as production. If staging differs, it stops predicting production.

### 14.2 Images and registry

- One image per service, tagged with the git SHA (`catalog-service:1.4.2-a1b2c3d`) and, for releases, a semver alias.
- Never deploy `latest`. Immutable tags only; enable registry immutability if available.
- Images are built once in CI and promoted by digest through environments — never rebuilt per environment.
- Base images are pinned by digest in the Dockerfile; a scheduled job rebuilds monthly for patched bases.
- SBOM (Syft) and signature (Cosign) produced at build time; the cluster admission policy rejects unsigned images.

### 14.3 Runtime topology

**Small deployment (recommended start):** Docker Compose or a single-node orchestrator.

```text
                 ┌──────────────┐
   Internet ────►│  Nginx/ALB   │  TLS, WAF, static Angular build
                 └──────┬───────┘
                        │
                 ┌──────▼───────┐
                 │   gateway    │  routing, rate limit, JWT pre-check
                 └──────┬───────┘
        ┌───────────────┼────────────────┐
   ┌────▼────┐    ┌─────▼─────┐    ┌─────▼─────┐
   │ auth    │    │ catalog   │    │  order    │  ... one container per service
   └────┬────┘    └─────┬─────┘    └─────┬─────┘
        │               │                │
   ┌────▼───────────────▼────────────────▼────┐
   │  Postgres cluster (schema per service)   │
   │  Redis · RabbitMQ · OpenSearch · MinIO   │
   └──────────────────────────────────────────┘
```

**Kubernetes (when scale justifies it):** one `Deployment` per service, `HorizontalPodAutoscaler` on CPU + custom RPS metric, `PodDisruptionBudget` with `minAvailable: 1`, `NetworkPolicy` default-deny plus explicit allow rules, `ServiceMonitor` per service.

Start with Compose. Move to Kubernetes when you need multi-node availability, not before — the operational cost is real and the team is small.

### 14.4 CI/CD pipeline

```text
PR opened
  ├─ lint + format check
  ├─ compile (Java 21)
  ├─ unit + slice tests (affected modules)
  ├─ integration tests (Testcontainers)
  ├─ contract verification
  ├─ static analysis + dependency scan
  ├─ OpenAPI breaking-change check
  └─ build image (no push) + Trivy scan

Merge to main
  ├─ build and push images by SHA
  ├─ sign images, generate SBOM
  ├─ deploy to dev (rolling)
  ├─ smoke tests
  └─ deploy to staging (canary 10% → 100%)

Release tag
  ├─ deploy to prod, one service at a time
  ├─ canary 5% → 25% → 100% with automatic rollback
  ├─ post-deploy verification (synthetic checkout in sandbox mode)
  └─ changelog + release notes
```

Pipeline rules:

- Database migrations run as a **separate job before** the new version rolls out, and must be backward compatible with the previous version (expand → migrate → contract).
- A failed canary analysis rolls back automatically; a human can also trigger it.
- Deploys are blocked outside the agreed window for payment-related services.

### 14.5 Configuration and secrets

- Non-secret configuration lives in the Config Server (Git) or a ConfigMap, keyed by `spring.application.name` and profile.
- Secrets live in Vault/Secrets Manager and are injected as environment variables or mounted files. They never appear in Git, images or logs.
- Rotation policy: JWT signing keys 90 days, database credentials 90 days, gateway API keys 30 days, with an overlap window so no request fails during rotation.
- A missing required configuration must fail startup, not fall back to a default. Use `@ConfigurationProperties` with `@Validated` and no default for security-sensitive values.

### 14.6 Database operations

- **Migrations:** Flyway, forward-only. Never edit an applied migration. Destructive changes are split across two releases (`expand` then `contract`).
- **Backups:** nightly full + continuous WAL archiving; point-in-time recovery to 5 minutes.
- **Restore drills:** quarterly, timed, into an isolated environment. A backup that has never been restored is a hypothesis.
- **Per-service schemas:** one Postgres cluster is acceptable for cost, but each service owns a schema and a role with no cross-schema grants. Cross-service queries are forbidden — they reintroduce the coupling the architecture is removing.
- **Connection budget:** total pool size across all services must stay below `max_connections - 20%`. Document the arithmetic in the runbook.

### 14.7 Edge, TLS and DNS

- TLS terminated at the edge; HSTS with a one-year max-age after the first month.
- One origin for the Angular app and the API, so cookies stay first-party and CORS is mostly unnecessary. Keep an explicit allowlist for the mobile app / partner origins.
- Path-based routing at the edge, prefix-based at the gateway.
- WAF rules for common OWASP patterns; bot protection on auth and checkout.
- Static assets and media served from a CDN with long-lived cache headers and content hashing.

### 14.8 Scaling model

| Component | Scaling signal | Notes |
|---|---|---|
| Stateless services | CPU 60% + RPS | All state in Postgres/Redis; safe to scale horizontally |
| Gateway | connections + RPS | Keep at least 2 replicas for availability |
| Postgres | connections, IOPS, CPU | Vertical first, then read replicas for analytics |
| Redis | memory + ops/s | Managed service preferred; used for cache, locks, rate limits |
| RabbitMQ | queue depth, consumer lag | Add consumers before adding brokers |
| OpenSearch | heap, query latency | Isolate from OLTP; rebuildable from Postgres |
| Media/CDN | bandwidth | Object storage scales horizontally by design |

Known hotspots: checkout (spiky), search (CPU-bound), admin reports (heavy scans). Isolate reporting on a read replica so a large export cannot slow checkout.

### 14.9 Cost awareness

At the expected scale (a Khmer craft marketplace, not a global retailer), the dominant costs are the managed Postgres instances and observability retention. Practical controls:

- One Postgres cluster with schema-per-service rather than 16 clusters, until isolation is genuinely required.
- Log retention 30 days hot, 90 days cold; trace retention 7 days.
- Preview environments destroyed on merge.
- OpenSearch single-node in dev, two-node in prod.
- Right-size JVM heaps: `-XX:MaxRAMPercentage=75` with container limits, not fixed `-Xmx`.

### 14.10 Deployment strategies

| Strategy | Use for | Rollback |
|---|---|---|
| Rolling update | Stateless services with backward-compatible schema | Roll back the image; schema stays |
| Blue/green | Gateway, auth (session-sensitive) | Switch traffic back to the blue stack |
| Canary | Order, payment, checkout | Automatic on error-rate or latency regression |
| Feature flag | New UI surfaces and admin tools | Disable the flag, no deploy |

Database changes always follow expand/contract so that old and new versions can run simultaneously during a rolling update.

### 14.11 Release checklist

- [ ] Migration applied and verified in staging, then prod, before the app rolls out.
- [ ] Canary metrics compared against baseline for at least 30 minutes.
- [ ] Error budget healthy; no open sev-1/sev-2.
- [ ] Runbook updated for any new failure mode.
- [ ] Feature flags default to off for anything not fully rolled out.
- [ ] Rollback tested in staging within the last release cycle.
- [ ] Changelog and stakeholder note published.

## 15. Risks, assumptions, and mitigations

### 15.1 Assumptions

These are stated explicitly because the brief did not fix them. If any is wrong, the affected sections change.

| # | Assumption | Impact if wrong |
|---:|---|---|
| A1 | Traffic stays in the low thousands of concurrent users for the next 12 months | Over-engineered infrastructure and cost; or the reverse if growth is explosive |
| A2 | A single-region deployment in Southeast Asia is acceptable | Multi-region adds replication, latency and consistency work |
| A3 | The business accepts eventual consistency for search, analytics, notifications and email | Would force synchronous cross-service calls and reduce resilience |
| A4 | Payment providers remain PayWay and KHQR; no card storage (PCI scope stays minimal) | Adding stored cards brings PCI DSS obligations and a vault |
| A5 | The Angular app stays; no frontend rewrite is funded | A rewrite would change the API contract discussion |
| A6 | Historical data is small enough to migrate in hours, not weeks | Would require continuous CDC instead of batch ETL |
| A7 | One team owns the whole platform, with shared on-call | Independent teams would need stronger service ownership boundaries |
| A8 | Khmer/English are the only languages for the next two years | More locales affect search analyzers and column design |
| A9 | USD and KHR are the only currencies | Multi-currency pricing and FX would touch every money type |
| A10 | The legacy system can keep running in parallel for the duration | A forced shutdown would collapse the phased plan into a big bang |

### 15.2 Technical risks

| Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|
| Distributed transactions introduce inconsistency | High | High | Saga + outbox + idempotent consumers + reconciliation jobs; no dual writes |
| Stock oversell during the transition | Medium | High | Conditional DB updates, reservation ledger, reconciliation, canary rollout of order writes |
| Payment webhook duplication or loss | Medium | High | Signature verification, idempotency table, retry with DLQ, nightly settlement reconciliation |
| Data migration corrupts money fields | Medium | High | Checksums, sampled field diffs, dual-read verification, re-runnable jobs |
| Base64 image migration bloats storage/time | High | Medium | Stream decode, direct object-storage upload, parallel workers, size caps |
| Auth token incompatibility between stacks | High | High | Shared RS256 key during transition, contract tests, staged login cutover |
| Latency regression from chatty service calls | High | Medium | BFF composition, parallel calls, caching, circuit breakers, payload budgets |
| Search relevance regression (Khmer text) | Medium | Medium | A/B analyzer, golden query set, fallback to SQL search |
| Observability cost explosion | Medium | Medium | Sampling, retention tiers, metric cardinality limits |
| Team unfamiliar with Spring Boot 3 / Kubernetes | High | Medium | Phase 0 training, a reference service, pair programming, ADRs |

### 15.3 Organizational risks

| Risk | Mitigation |
|---|---|
| Migration stalls halfway, leaving two systems forever | Time-boxed phases with exit criteria; a named owner per phase; decommission is funded from the start |
| Feature work competes with migration | Reserve 30% of capacity for migration; freeze non-critical features during Phase 3 |
| Knowledge concentrated in one engineer | Pairing, ADRs, runbooks, no single-owner services |
| On-call burden grows with 16 services | Shared platform libraries, strong defaults, dashboards before launch, alert budget |
| Stakeholders expect a visible product change | Communicate that this is a re-platforming; bundle a few visible wins (image speed, search) early |

### 15.4 Scope risks

| Risk | Mitigation |
|---|---|
| "While we're here" scope creep (new features mid-migration) | Feature freeze list; new features go behind flags and land after the phase exit |
| POS and offline requirements underestimated | Treat POS as its own phase-4 workstream with a device-sync design |
| Admin tooling treated as trivial | Budget explicit time for moderation queues, settings and reports |
| Multi-language retrofitted late | Add bilingual columns and `Accept-Language` in Phase 2, not Phase 5 |

### 15.5 Risk register discipline

Keep a live register with owner, likelihood, impact, mitigation, and review date. Review it at every phase gate. The register is not documentation theatre: an unowned risk is an accepted risk, and that acceptance should be explicit.

## 16. Effort estimate and team plan

### 16.1 Team shape

A team of **6** is the realistic minimum for the 27–37 week plan:

| Role | Count | Responsibility |
|---|---:|---|
| Tech lead / architect | 1 | Boundaries, ADRs, cross-service reviews, phase gates |
| Senior backend | 2 | Auth, order, payment, payout — the money-critical services |
| Backend | 2 | Catalog, store, cart, reviews, promotions, notifications, admin |
| Frontend | 0.5–1 | New screens, image handling, i18n integration |
| DevOps / SRE | 0.5–1 | Platform, pipelines, observability, environments |
| QA automation | 0.5–1 | Contract, E2E, performance, migration verification |

A team of 4 works, but the critical path lengthens to roughly **40–48 weeks** because `auth` and `order` cannot be parallelised with everything else. A team of 10+ does not help much beyond Phase 4 — the dependency chain, not headcount, sets the pace early on.

### 16.2 Effort by service

Estimates are in **person-weeks**, including tests, docs, review and deployment. "Complexity" reflects invariants, not line count.

| Service | Complexity | Build | Migrate/test | Total |
|---|---|---:|---:|---:|
| `platform-common` + `platform-security` + `platform-messaging` | High | 4 | 1 | 5 |
| `gateway` | Medium | 3 | 1 | 4 |
| `config-server`, `discovery-server` | Low | 1 | 0.5 | 1.5 |
| `auth-service` | High | 8 | 3 | 11 |
| `notification-service` | Low | 3 | 1 | 4 |
| `store-service` | High | 6 | 2 | 8 |
| `catalog-service` | High | 8 | 3 | 11 |
| `media-service` | Medium | 4 | 2 | 6 |
| `cart-service` | Medium | 4 | 1 | 5 |
| `order-service` | Very high | 10 | 4 | 14 |
| `payment-service` | Very high | 9 | 4 | 13 |
| `payout-service` | High | 6 | 2 | 8 |
| `promotion-service` | Medium | 4 | 1 | 5 |
| `review-service` | Low | 3 | 1 | 4 |
| `support-service` | Medium | 4 | 1 | 5 |
| `pos-service` | High | 6 | 2 | 8 |
| `admin-service` | Medium | 5 | 2 | 7 |
| `analytics-service` | High | 6 | 2 | 8 |
| `share-service` / BFF | Low | 2 | 1 | 3 |
| Frontend changes | Medium | 6 | 2 | 8 |
| Migration tooling and ETL | High | 6 | 4 | 10 |
| Platform/CI/observability setup | Medium | 5 | 2 | 7 |
| **Total** | | **113** | **42.5** | **155.5** |

### 16.3 Effort by phase

| Phase | Person-weeks | Calendar (team of 6) | Parallelism |
|---|---:|---|---|
| 0 Foundation | 12 | 3–4 weeks | Low — one platform track |
| 1 Edge and identity | 18 | 4–6 weeks | Medium — auth critical path |
| 2 Catalog and store | 30 | 5–7 weeks | High — store, catalog, media in parallel |
| 3 Commerce | 32 | 6–8 weeks | Low — order/payment are sequential |
| 4 Seller and admin | 42 | 6–8 weeks | High — five independent workstreams |
| 5 Decommission | 12 | 3–4 weeks | Low |
| **Total** | **146** | **27–37 weeks** | |

The phase plan (146) is slightly below the bottom-up service total (155.5) because platform libraries, CI and migration tooling are counted once in the service table but amortised across phases. Treat **146–156 person-weeks** as the planning range, with the difference held as contingency inside Phase 0 and Phase 3.

### 16.4 The cheaper alternative you should consciously reject

A **modular monolith** on Spring Boot — one deployable, seven or eight well-separated Maven modules, one Postgres database with schema-per-module — delivers roughly **70% of the strategic benefit for about 45% of the effort** (~65 person-weeks, ~14 weeks elapsed).

It gives you: type safety, transactions where they belong, a single deployment, real tests, and clear module boundaries that can later be extracted into services.

It does not give you: independent scaling of search, independent failure domains, per-service deployment cadence, or the operational experience of distributed systems.

**Recommendation:** if the goal is "escape the Node monolith and get a maintainable, testable system", the modular monolith is the better value. Choose true microservices if independent scaling, team autonomy, or a hard availability requirement justifies the operational cost. This document specifies the microservice target because that was the request; the modular monolith is the recommended fallback if the timeline or team shrinks.

### 16.5 Staffing ramp

| Month | Focus | Headcount |
|---|---|---|
| 1 | Platform, standards, first service | 3 (lead, 2 backend) + 0.5 DevOps |
| 2–3 | Auth, notification, store | 5 + 0.5 DevOps |
| 4–6 | Catalog, media, cart | 6 + QA |
| 7–9 | Order, payment | 6, no new scope |
| 10–12 | Seller/admin/analytics, decommission | 6 + 0.5 frontend |

Do not add engineers to Phase 3. It is the phase where coordination cost exceeds the benefit of another pair of hands.

## 17. Definition of done

### 17.1 Per service

A service is done when **all** of the following are true:

- [ ] Owns its schema; no cross-schema queries; Flyway migrations are forward-only and tested from empty.
- [ ] Every endpoint has an OpenAPI entry, an example request/response, and documented error codes.
- [ ] Unit, slice and integration tests pass; domain packages meet the coverage threshold.
- [ ] Contract tests pass for every known consumer.
- [ ] Authentication and authorisation are enforced server-side with the documented status codes (`401`/`403`/`404`).
- [ ] Input validation covers every field; errors are `ProblemDetail` with a stable `code`.
- [ ] Idempotency implemented for every retryable mutation.
- [ ] Events are published via the outbox; consumers are idempotent; DLQ configured.
- [ ] Structured logs, metrics, traces, health probes and at least three alerts exist.
- [ ] A runbook exists and has been exercised once.
- [ ] Image builds, is signed, has an SBOM, and runs as non-root with a read-only filesystem where possible.
- [ ] Secrets come from the secret manager; no credential in code or config.
- [ ] Performance smoke passes at the target p95 and response size.
- [ ] Rollback has been performed in staging.

### 17.2 Per feature (the 81 in §9)

- [ ] The behaviour matches the CSV description and the current UI, verified against the legacy implementation.
- [ ] Positive, negative and boundary cases are covered by automated tests.
- [ ] Permission matrix verified for guest, buyer, seller and admin.
- [ ] Works at 375 px, 768 px and 1280 px (for UI features).
- [ ] Khmer and English labels present where text is user-facing.
- [ ] No base64 payloads, no N+1 queries, no unbounded list responses.
- [ ] Product owner has signed off in staging.

### 17.3 Migration gates

| Gate | Question | Evidence |
|---|---|---|
| G0 Platform ready | Can we deploy, observe and roll back a service? | Trace, dashboard, rollback drill |
| G1 Identity ready | Can every existing user log in? | Replay report, zero failed logins |
| G2 Read parity | Do catalog reads match legacy? | Shadow-diff report < 0.1% |
| G3 Money safe | Does checkout reconcile to the cent? | Settlement reconciliation for 7 consecutive days |
| G4 Seller complete | Can a seller run a full day's business? | E2E journey + 5 pilot sellers |
| G5 Admin complete | Can an admin operate without the legacy app? | Ops checklist sign-off |
| G6 Decommission | Is the legacy app unused? | Zero traffic for 14 days, Mongo archived |

### 17.4 Release readiness

- [ ] All Phase gates for the scope are signed off.
- [ ] Error budget healthy.
- [ ] On-call briefed on new alerts and runbooks.
- [ ] Customer support briefed on any visible change.
- [ ] Data backup verified within 24 hours of the release.
- [ ] Rollback owner and decision threshold agreed.
- [ ] Post-release verification plan scheduled (1 h, 24 h, 7 days).

## 18. Appendices

### Appendix A. Event envelope and sample schemas

Every message uses the same envelope so consumers can route, deduplicate and trace without knowing the producer.

```json
{
  "id": "01937b3c-7d2e-7c3a-9a1f-2b4c6d8e0f12",
  "type": "order.placed.v1",
  "source": "order-service",
  "subject": "order/01937b3c-...",
  "time": "2026-12-06T09:15:22.431Z",
  "traceparent": "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
  "idempotencyKey": "order:01937b3c-...:placed",
  "version": 1,
  "data": {}
}
```

Rules:

- `id` is UUIDv7 and is the deduplication key on the consumer side.
- `type` is `domain.entity.verb.v1`; a breaking payload change bumps the suffix and runs both versions during the overlap.
- `traceparent` is propagated from the originating request so a consumer's spans join the same trace.
- `data` contains **ids and the minimal facts needed to react**, never a full aggregate snapshot. Consumers fetch current state if they need more.
- Events are facts in the past tense. `OrderPlaced`, not `PlaceOrder`.

**`order.placed.v1`**

```json
{
  "type": "order.placed.v1",
  "data": {
    "orderId": "01937b3c-...",
    "orderNumber": "KC-261206-A1B2C3",
    "buyerId": "01937a11-...",
    "storeId": "019379e0-...",
    "currency": "USD",
    "total": "84.50",
    "itemCount": 3,
    "lines": [
      { "orderItemId": "01937b3d-...", "productId": "019378aa-...", "quantity": 2, "unitPrice": "25.00" }
    ],
    "placedAt": "2026-12-06T09:15:22Z"
  }
}
```

**`stock.decremented.v1` / `stock.restored.v1`** (parity model, §21.9)

```json
{
  "type": "stock.decremented.v1",
  "data": {
    "orderId": "01937b3c-...",
    "storeId": "019379e0-...",
    "reason": "ORDER_PLACED",
    "lines": [{ "productId": "019378aa-...", "quantity": 2 }],
    "occurredAt": "2026-12-06T09:15:22Z"
  }
}
```

If the optional reservation ledger is enabled, publish `stock.reserved.v1`/`stock.released.v1` instead and keep the same line shape.

**`payment.succeeded.v1`**

```json
{
  "type": "payment.succeeded.v1",
  "data": {
    "paymentId": "01937b50-...",
    "orderId": "01937b3c-...",
    "provider": "PAYWAY",
    "providerTransactionId": "PW-88421903",
    "amount": "84.50",
    "currency": "USD",
    "paidAt": "2026-12-06T09:16:04Z"
  }
}
```

**`store.approved.v1`**

```json
{
  "type": "store.approved.v1",
  "data": {
    "storeId": "019379e0-...",
    "ownerId": "01937a11-...",
    "approvedBy": "01937000-...",
    "planCode": "STARTER",
    "approvedAt": "2026-12-06T03:00:00Z"
  }
}
```

**`email.requested.v1`** (drives `notification-service`)

```json
{
  "type": "email.requested.v1",
  "data": {
    "template": "order-placed",
    "to": "buyer@example.com",
    "locale": "km",
    "variables": { "orderNumber": "KC-261206-A1B2C3", "total": "84.50" }
  }
}
```

Consumer contract rules:

- Consumers must be idempotent by `id`; a duplicate delivery is normal, not an error.
- Unknown `type` values are logged and skipped, never crash the consumer.
- A message that fails five times goes to `dlq.<queue>` with the failure reason; replay is a manual, audited operation.
- Consumers never assume ordering across aggregate instances. Ordering is guaranteed per partition key (`orderId`, `storeId`) only.

### Appendix B. Environment variable mapping

All legacy settings are read through `apps/api/src/config/env.ts`. The table maps each to its Spring Boot equivalent. Secret values move to the secret manager; the variable name can stay identical to ease the transition.

| Legacy variable | Default | Spring property | Service | Secret |
|---|---|---|---|---|
| `PORT` | `3001` | `server.port` | all | No |
| `NODE_ENV` | `development` | `spring.profiles.active` | all | No |
| `MONGODB_URI` | — | `spring.datasource.url` (Postgres) | each owning service | Yes |
| `JWT_SECRET` | required, ≥32 chars | `khmercraft.security.jwt.private-key` (RSA) / `hmac-secret` | `auth-service` | **Yes** |
| `JWT_EXPIRES_IN_SECONDS` | `900` | `khmercraft.security.jwt.access-ttl` | `auth-service` | No |
| `REFRESH_TOKEN_EXPIRES_IN_DAYS` | `7` | `khmercraft.security.jwt.refresh-ttl` | `auth-service` | No |
| `RESET_TOKEN_EXPIRES_IN_MINUTES` | `30` | `khmercraft.security.reset-token-ttl` | `auth-service` | No |
| `MAX_FAILED_LOGINS` | `5` | `khmercraft.security.lockout.max-attempts` | `auth-service` | No |
| `ACCOUNT_LOCK_MINUTES` | `15` | `khmercraft.security.lockout.duration` | `auth-service` | No |
| `WEB_URL` | `http://localhost:4200` | `khmercraft.web.base-url` | `auth`, `notification` | No |
| `API_PUBLIC_URL` | `http://localhost:3001` | `khmercraft.api.public-url` | `auth`, `payment` | No |
| `CORS_ALLOWED_ORIGINS` | `WEB_URL` | `khmercraft.cors.allowed-origins` | `gateway` | No |
| `TRUST_PROXY` | `false` | `server.forward-headers-strategy` | `gateway` | No |
| `SMTP_HOST` | — | `spring.mail.host` | `notification-service` | Yes |
| `SMTP_PORT` | `587` | `spring.mail.port` | `notification-service` | No |
| `SMTP_USER` | — | `spring.mail.username` | `notification-service` | Yes |
| `SMTP_PASSWORD` | — | `spring.mail.password` | `notification-service` | **Yes** |
| `MAIL_FROM` | — | `khmercraft.mail.from` | `notification-service` | No |
| `GOOGLE_CLIENT_ID` | — | `spring.security.oauth2.client.registration.google.client-id` | `auth-service` | Yes |
| `GOOGLE_CLIENT_SECRET` | — | `...google.client-secret` | `auth-service` | **Yes** |
| `GOOGLE_OAUTH_REDIRECT_URI` | derived | `...google.redirect-uri` | `auth-service` | No |
| `TELEGRAM_CLIENT_ID` | — | `khmercraft.oauth.telegram.client-id` | `auth-service` | Yes |
| `TELEGRAM_CLIENT_SECRET` | — | `khmercraft.oauth.telegram.client-secret` | `auth-service` | **Yes** |
| `TELEGRAM_OAUTH_REDIRECT_URI` | derived | `khmercraft.oauth.telegram.redirect-uri` | `auth-service` | No |
| `PAYWAY_MERCHANT_ID` | — | `khmercraft.payment.payway.merchant-id` | `payment-service` | Yes |
| `PAYWAY_API_KEY` | — | `khmercraft.payment.payway.api-key` | `payment-service` | **Yes** |
| `PAYWAY_BASE_URL` | sandbox | `khmercraft.payment.payway.base-url` | `payment-service` | No |
| `PAYWAY_CALLBACK_URL` | derived | `khmercraft.payment.payway.callback-url` | `payment-service` | No |

New settings the target introduces:

| Property | Purpose | Default |
|---|---|---|
| `spring.datasource.hikari.maximum-pool-size` | Per-service pool | `10` |
| `khmercraft.security.jwt.issuer` | `iss` claim | `khmercraft-auth` |
| `khmercraft.security.jwt.audience` | `aud` claim | `khmercraft-web` |
| `khmercraft.media.base-url` | Public media origin (CDN) | `http://localhost:8085` |
| `khmercraft.media.max-upload-bytes` | Upload cap | `5242880` |
| `khmercraft.payment.timeout` | Gateway call timeout | `10s` |
| `khmercraft.payout.settlement-delay-days` | Hold before payout (also stored in `platform_settings.hold_days`) | `7` |
| `khmercraft.platform.commission-rate` | Fallback commission **percent** (also stored in `platform_settings.commission_rate`) | `3` |
| `khmercraft.order.stock-ledger-enabled` | Write the optional stock movement ledger | `false` |
| `management.tracing.sampling.probability` | Trace sample rate | `0.1` |

### Appendix C. Legacy dependency → Spring equivalent

| Legacy package | Role | Spring / Java replacement |
|---|---|---|
| `express` | HTTP framework | Spring Web MVC (or WebFlux for the gateway) |
| `mongoose` | ODM | Spring Data JPA + Hibernate + Flyway |
| `zod` | Validation | Jakarta Bean Validation + custom validators |
| `jsonwebtoken` | JWT | Spring Security OAuth2 Resource Server + Nimbus JOSE |
| `bcrypt` | Password hashing | `BCryptPasswordEncoder` (same hash format, so hashes migrate verbatim) |
| `helmet` | Security headers | Spring Security headers DSL at the gateway |
| `express-rate-limit` | Rate limiting | Bucket4j + Redis, or gateway `RequestRateLimiter` |
| `nodemailer` | Email | `JavaMailSender` + Thymeleaf templates |
| `multer` / base64 | Uploads | Presigned S3 uploads + `media-service` |
| `morgan` | Request logging | Micrometer + structured Logback JSON |
| `dotenv` | Config | Spring `@ConfigurationProperties` + Config Server |
| `vitest` / `supertest` | Tests | JUnit 5, MockMvc, Testcontainers |
| `swagger-jsdoc` | API docs | `springdoc-openapi` |
| `node-cron` | Scheduled jobs | `@Scheduled` with ShedLock for multi-instance safety |
| `axios` | Outbound HTTP | `RestClient` / `WebClient` + Resilience4j |
| `crypto.randomUUID` | IDs | UUIDv7 generator (`platform-common`) |

**Password migration note:** BCrypt hashes are portable, so users keep their passwords with no reset. Argon2 is a better target but requires rehashing on next login — do that opportunistically, never in a batch that locks users out.

### Appendix D. Glossary

| Term | Meaning in this document |
|---|---|
| **Aggregate** | A consistency boundary; one aggregate is modified in one transaction |
| **BFF** | Backend for frontend; composes several service calls into one client-shaped response |
| **Canary** | Routing a small traffic percentage to a new version and watching metrics |
| **Compensation** | An action that undoes a completed saga step (release stock, refund payment) |
| **DLQ** | Dead-letter queue for messages that repeatedly fail |
| **Idempotency key** | Client-supplied value that makes a retried mutation safe |
| **Outbox** | Table written in the same transaction as state, then relayed to the broker |
| **PITR** | Point-in-time recovery for the database |
| **Read model** | A denormalised projection built from events for fast queries |
| **Saga** | A multi-service workflow with explicit compensation, replacing a distributed transaction |
| **Shadow read** | Sending the same request to old and new systems and diffing the responses |
| **Strangler fig** | Incrementally replacing a system behind a routing layer until the old one is unused |
| **Token version (`ver`)** | Counter in the JWT; incrementing it invalidates all outstanding access tokens |
| **UUIDv7** | Time-ordered UUID; good index locality and safe to expose |

### Appendix E. Source references

Files audited to produce this document. Paths are relative to the repository root.

| Area | Files |
|---|---|
| Runtime composition | `docker-compose.yml`, `gateway/nginx.conf`, `apps/api/src/index.ts`, `apps/api/src/app.ts` |
| Configuration | `apps/api/src/config/env.ts`, `apps/api/.env.example`, `apps/api/AGENTS.md` |
| Authentication | `apps/api/src/modules/auth/*`, `apps/api/src/middleware/authenticate.ts`, `apps/api/src/middleware/authorize.ts` |
| Data models | `apps/api/models/*` (28 Mongoose schemas) |
| Orders | `apps/api/src/modules/orders/*`, `order-lifecycle.ts` |
| Payments | `apps/api/src/modules/payments/*`, `payway.gateway.ts` |
| Payouts | `apps/api/src/modules/payouts/*` |
| Catalog | `apps/api/src/modules/products/*`, `apps/api/src/routes/products*`, `apps/api/models/Product.ts` |
| Stores | `apps/api/src/modules/stores/*`, `apps/api/src/modules/store-categories/*`, `apps/api/src/modules/store-collections/*`, `apps/api/src/modules/warehouses/*` |
| Commerce | `apps/api/src/modules/cart/*`, `apps/api/src/modules/reviews/*`, `apps/api/src/modules/promotions/*` |
| POS | `apps/api/src/modules/pos/*` |
| Support and notifications | `apps/api/src/modules/support/*`, `apps/api/src/modules/notifications/*` |
| Admin | `apps/api/src/modules/admin/*`, `apps/api/src/modules/subscriptions/*` |
| Frontend | `apps/web/src/app/app.routes.ts`, `apps/web/src/app/admin/admin.routes.ts`, `apps/web/src/app/**` |
| Operations | `docs/DEPLOY.md`, `docs/features/khmer-craft-features.csv`, `README.md` |

The legacy code was audited to produce this document and is the source of the "current behaviour" statements in §2, §5 and §9. For the **target** system, §19–§23 are authoritative: where an earlier section or an appendix disagrees with them, they win. Update the document when a decision changes; an outdated blueprint is worse than none.

### Appendix F. How to read this document

| If you are… | Read |
|---|---|
| **An implementing agent** | **§19 → §20 → §21 → §22 → §23, then §5 for your service** |
| An engineering manager scoping the work | §1, §10, §15, §16 |
| The architect reviewing boundaries | §3, §5, §6, §7 |
| A backend engineer starting a service | §19–§22, §5 (your service), §6, §11, §12 |
| A security reviewer | §8, §12.8, §15.2, §19.3 |
| An SRE preparing production | §13, §14, §18A |
| A product owner checking completeness | §9, §17.2, §22.2 |
| A finance stakeholder | §3.10, §5.7, §13.6, §19.3 |

### Appendix G. Decisions previously left open

All eight decisions in the original blueprint are now **locked in §19.1** (D1–D16). Read that table, not this appendix. Only three items remain genuinely open because they affect scope rather than architecture:

1. **Contract testing tool:** Pact broker or plain OpenAPI diffing. Pact catches more, costs more setup.
2. **Frontend scope:** does the migration fund the missing screens (wishlist, address book, admin moderation), or do those ship as API-only first?
3. **POS offline behaviour:** v1 is online-only (§19.1 D15). Offline POS needs a local queue and conflict-resolution design that this document does not specify.

Record the answers in `docs/adr/`. Do not reopen a locked decision without updating §19.1 and the affected DDL.

---

---

## 19. Build specification (normative)

### 19.0 How to use this part

Sections 19–23 are **normative**. They exist so an implementer who has never seen the legacy repository can build a behaviourally correct system from this document alone. Where anything earlier in this document conflicts with §19–§23, **this part wins**; earlier sections explain *why*, this part says *what*.

Three rules for an implementing agent:

1. **Do not invent behaviour.** If a case is not covered here, implement the closest documented rule and record the gap as a `TODO(decision)` with the question. Never silently choose.
2. **Parity before improvement.** A feature marked *Parity* in §9 must reproduce the documented behaviour exactly, including status codes and error codes. Improvements marked *Parity + fix* are listed explicitly and are the only permitted deviations.
3. **Implement in the order of §22.** Later phases assume earlier ones exist.

Money rules use `BigDecimal` in Java. The legacy implementation uses JavaScript numbers with `Math.round(v * 100) / 100`; the Java equivalent is `setScale(2, RoundingMode.HALF_UP)` applied at every step where the legacy code rounds. **Never use `double` for money** — the legacy rounding only appears correct because every value is re-rounded at each boundary.

### 19.1 Locked decisions

These were open in Appendix G. They are now fixed for v1 so the build is deterministic. Changing one is a deliberate re-plan, not an implementation choice.

| # | Decision | Locked value | Consequence if changed |
|---:|---|---|---|
| D1 | Message broker | **RabbitMQ 4.x**, topic exchange `kc.events`, dead-letter exchange `kc.dlx` | Event contract is broker-neutral; swapping to Kafka touches only the adapter layer |
| D2 | Database | **PostgreSQL 17**, one cluster, one schema per service, one role per schema | Per-service clusters change only connection configuration |
| D3 | Public API shape | **Legacy paths preserved**; `/api/v1` aliases added | Dropping legacy paths forces an Angular rewrite |
| D4 | Identity | **RS256 JWT** access token, opaque refresh token in httpOnly cookie | HS256 would simplify key handling but break the gateway/legacy bridge |
| D5 | IDs | **UUIDv7** in database and API; `legacy_id text` on migrated tables | ObjectId-shaped ids break existing bookmarked URLs |
| D6 | Money | **USD only**, `numeric(14,2)`, HALF_UP | Multi-currency touches every money column and the payment adapter |
| D7 | Time | Store **UTC**; render in `Asia/Phnom_Penh` | — |
| D8 | Frontend | **New Next.js + TypeScript website** in its own project, `Psara-Frontend`; the Angular app is not reused (amended 2026-12-16 by the owner, ADR-0028) | Returning to the Angular app would make the website a copy of another project |
| D9 | Runtime | **Docker Compose on one VM** for v1; Kubernetes later | §14.3 applies unchanged |
| D10 | Search | **PostgreSQL full-text/trigram** for v1; OpenSearch optional at 50k+ products | The `ProductSearch` port isolates the swap |
| D11 | Media | **S3-compatible** object storage; MinIO locally | Local filesystem is acceptable only in dev |
| D12 | Pagination | **`page` (1-based) + `limit`**, matching the legacy API | 0-based paging would break the Angular paginator |
| D13 | Error body | **Legacy envelope** on legacy paths: `{ "error": { "code", "message", "details" } }` | RFC 9457-only would break the Angular error interceptor |
| D14 | Rate limiting | **Redis + Bucket4j** at the gateway | In-memory limiting breaks with more than one gateway replica |
| D15 | POS connectivity | **Online-only in v1** | Offline POS needs a device queue and conflict resolution (§Appendix G item 5) |
| D16 | Currency of PayWay | **USD** (`PAYWAY_CURRENCY = 'USD'`) | KHR would change the gateway payload and rounding |

### 19.2 Canonical enums

Copy these verbatim. Enum values are part of the API contract; renaming one is a breaking change.

| Enum | Values | Owner |
|---|---|---|
| `UserRole` | `BUYER`, `SELLER`, `ADMIN` | auth |
| `UserStatus` | `ACTIVE`, `SUSPENDED` | auth |
| `ProductStatus` | `ACTIVE`, `DRAFT`, `ARCHIVED` | catalog |
| `OrderStatus` | `PENDING`, `CONFIRMED`, `SHIPPED`, `DELIVERED`, `CANCELLED` | order |
| `PaymentStatus` | `PENDING`, `PAID`, `FAILED`, `REFUNDED` | order |
| `PaymentMethod` | `COD`, `ABA_PAYWAY`, `ABA_DEMO`, `STRIPE_SANDBOX`, `POS_CASH`, `POS_KHQR` | order |
| `OrderChannel` | `MARKETPLACE`, `POS` | order |
| `RefundStatus` | `NONE`, `PARTIAL`, `FULL` | order |
| `StatusActor` | `BUYER`, `SELLER`, `ADMIN`, `SYSTEM` | order |
| `SubscriptionPlan` | `STARTER`, `STANDARD`, `PREMIUM` | store |
| `PaidPlan` | `STANDARD`, `PREMIUM` | payment |
| `SubscriptionPaymentStatus` | `PENDING`, `PAID`, `FAILED`, `REFUNDED` | payment |
| `StoreTheme` | `FOREST`, `CLAY`, `GOLD`, `MIDNIGHT` | store |
| `OnboardingStatus` | `PENDING`, `COMPLETED` | store |
| `StoreVerificationStatus` | `UNVERIFIED`, `PENDING`, `VERIFIED` | store |
| `StorePaymentMethod` | `ABA`, `STRIPE`, `FREE` | store |
| `SellerApplicationStatus` | `DRAFT`, `SUBMITTED`, `UNDER_REVIEW`, `APPROVED`, `REJECTED`, `SUSPENDED` | store |
| `WarehouseType` | `SHOP`, `STORAGE`, `HOME`, `PICKUP_POINT` | store |
| `PayoutMethod` | `ABA`, `ACLEDA`, `WING`, `OTHER_BANK` | payout |
| `PayoutAccountStatus` | `PENDING_VERIFICATION`, `VERIFIED`, `REJECTED` | payout |
| `PayoutSchedule` | `WEEKLY`, `BIWEEKLY`, `MONTHLY` | payout |
| `SellerPayoutStatus` | `PENDING`, `PAID`, `CANCELLED` | payout |
| `CollectedBy` | `KHMERCRAFT`, `SELLER` | payout |
| `DiscountType` | `PERCENTAGE`, `FIXED` | promotion |
| `DiscountStatus` | `DRAFT`, `ACTIVE`, `SCHEDULED`, `EXPIRED` | promotion |
| `CampaignTheme` | `pchum-ben`, `water-festival`, `khmer-new-year`, `local-pride`, `general` | promotion |
| `CampaignStatus` | `ACTIVE`, `ARCHIVED`, `UPCOMING` | promotion |
| `SlidePlacement` | `HERO`, `BRAND_ADS` | promotion |
| `SlideStatus` | `DRAFT`, `PENDING_APPROVAL`, `APPROVED`, `PAUSED`, `REJECTED`, `EXPIRED` | promotion |
| `SlideTargetType` | `STORE`, `PRODUCT` | promotion |
| `ReviewModerationStatus` | `PENDING`, `APPROVED`, `REJECTED` | review |
| `PosRegisterStatus` | `ACTIVE`, `INACTIVE`, `MAINTENANCE` | pos |
| `PosShiftStatus` | `OPEN`, `CLOSED` | pos |
| `PosCashMovementType` | `IN`, `OUT`, `ADJUSTMENT` | pos |
| `PosRefundMethod` | `CASH`, `KHQR`, `STORE_CREDIT` | pos |
| `PosRefundStatus` | `COMPLETED`, `REJECTED` | pos |
| `SupportCategory` | `ORDER`, `MODERATION`, `BILLING`, `ADVERTISEMENT`, `TECHNICAL`, `OTHER` | support |
| `SupportPriority` | `LOW`, `MEDIUM`, `HIGH`, `URGENT` | support |
| `SupportStatus` | `DRAFT`, `OPEN`, `IN_PROGRESS`, `WAITING_FOR_SELLER`, `RESOLVED`, `CLOSED` | support |
| `SupportSenderRole` | `SELLER`, `ADMIN`, `SUPPORT` | support |

### 19.3 Business rules (BR)

Each rule is testable. The bracketed reference is the legacy source of truth.

**Money and pricing**

| ID | Rule |
|---|---|
| BR-01 | All monetary values are rounded to 2 decimals with HALF_UP at every arithmetic step. `round(x) = x.setScale(2, HALF_UP)`.[^cart] |
| BR-02 | Cart line price is always read from the current `product.price`. A price stored on a cart line is ignored. Deleted products are silently dropped from the response.[^cart] |
| BR-03 | Delivery fee is **flat per order**: `subtotal == 0 → 0`, `subtotal >= 50 → 0`, otherwise `3.50`.[^cart] |
| BR-04 | Cart total = `round(subtotal + deliveryFee)`. `itemCount` = sum of quantities. |
| BR-05 | Order totals are recomputed from the database at creation. `subtotal`, `deliveryFee`, `totalAmount` in the request body are **rejected** (strict schema), never ignored.[^orders] |
| BR-06 | Order line snapshots `productName`, `productImage`, `sellerId`, `sellerUserId`, `sellerName`, `storeName`, `price`, `quantity`, `subtotal` at creation. Later product edits must not change the order.[^order-model] |
| BR-07 | Marketplace order numbers are `KC-YYMMDD-XXXXXX`: UTC date of creation, then 6 uppercase base-36 characters. POS order numbers start `KC-POS-` and are generated by the same unique generator. Both must be unique.[^orders] |

**Inventory**

| ID | Rule |
|---|---|
| BR-08 | Order creation decrements `product.stock` by the ordered quantity and increments `product.sold_count` in the **same atomic statement**, guarded by `stock >= qty` and `status = 'ACTIVE'`. Zero rows updated means `409 INSUFFICIENT_STOCK`. The order service performs this through `POST /internal/stock/reserve` (§20.17), which does all lines in one catalog transaction; on a later order-write failure it calls `/internal/stock/release` with the same `orderId`.[^orders] |
| BR-09 | Duplicate lines for the same `productId` are merged (quantities summed) before reservation.[^orders] |
| BR-10 | If any line fails, every previously reserved line is released and no order is persisted.[^orders] |
| BR-11 | Cancelling an order increments `stock` and decrements `sold_count` exactly once for each line. The operation must be idempotent per order.[^orders] |
| BR-12 | `stock` may never go below zero. Enforce with a database check constraint as well as the conditional update. |
| BR-13 | Adding to cart requires `product.status = 'ACTIVE'` and `stock > 0`; the resulting line quantity must not exceed `stock`, else `409 INSUFFICIENT_STOCK` with `details: { available, requested }`.[^cart] |

**Orders**

| ID | Rule |
|---|---|
| BR-14 | Initial `paymentStatus`: `COD` and `ABA_PAYWAY` → `PENDING`; every other method → `PAID`.[^orders] |
| BR-15 | Initial `orderStatus` is `PENDING`; a `PENDING` status event is appended at creation. |
| BR-16 | Checkout either consumes the specified `items` (1–50 lines) or, when `items` is absent, the user's server-side cart. An empty cart is `400 CART_EMPTY`.[^orders] |
| BR-17 | Order visibility: the buyer sees orders where `buyerId` matches; a seller sees orders containing at least one line with `sellerUserId` matching; an admin sees all. Anything else is **404**, never 403. |
| BR-18 | A status change persists the new status and appends a `statusHistory` event carrying `status`, `at`, `by`, optional `byUserId`, optional `note` (≤500 chars).[^order-model] |

**Order lifecycle (§19.4)** governs which transitions are legal.

**Settlements and payouts**

| ID | Rule |
|---|---|
| BR-19 | Commission is a **percentage**, default `3` (range 0–50). `commission = round(base × rate / 100)`.[^payouts] |
| BR-20 | `base = max(0, storeGross − storeRefunded)` where `storeRefunded = round(order.refundedAmount × storeSubtotal / order.subtotal)` when `order.subtotal > 0`, else 0.[^payouts] |
| BR-21 | `net` is signed: if the payment was collected by KhmerCraft (`ABA_PAYWAY`, `ABA_DEMO`, `STRIPE_SANDBOX`) then `net = round(base − commission)`; if collected by the seller (`COD`) then `net = −commission`.[^payouts] |
| BR-22 | Only orders with `orderStatus = DELIVERED`, `paymentStatus = PAID`, `channel != POS`, `isVoided != true`, `refundStatus != FULL` contribute to a balance.[^payouts] |
| BR-23 | A line becomes `available` when `deliveredAt + holdDays ≤ now`; otherwise it is `onHold`. `deliveredAt` is the timestamp of the latest `DELIVERED` status event.[^payouts] |
| BR-24 | An order may belong to at most one payout whose status is `PENDING` or `PAID`. This is the double-payment guard; implement it with a partial unique index on `(store_id, order_id)` over those statuses. |
| BR-25 | Cancelling a payout releases its orders back to the store's available balance. |
| BR-26 | Platform defaults: `commissionRate = 3`, `payoutSchedule = WEEKLY`, `payoutWeekday = 5` (Friday), `holdDays = 7`, `minimumPayout = 10`.[^settings] |
| BR-27 | `nextPayoutDate` is the next occurrence of `payoutWeekday` on or after today. `BIWEEKLY` only accepts even week indices counted from the Unix epoch. `MONTHLY` uses the first matching weekday of the month.[^payouts] |
| BR-28 | A payout snapshots `storeName`, commission rate, lines, and the payout account. Later edits to any of them must not change an existing payout. |

**Subscriptions**

| ID | Rule |
|---|---|
| BR-29 | Plan prices are fixed server-side: `STANDARD = 12`, `PREMIUM = 29` USD, period `30` days. A price in a request body is never accepted. A paid plan is activated **only** by a settled PayWay payment; `POST /subscriptions/upgrade` can only downgrade to `STARTER` and answers `400 PAYMENT_REQUIRED` for a paid plan.[^subs] |
| BR-30 | Labels: `STANDARD` → "Growth", `PREMIUM` → "Professional". |
| BR-31 | The entitlement is computed at read time: `STARTER` stays `STARTER`; any other plan with `planExpiresAt` null or ≤ now reads as `STARTER`.[^subs] |
| BR-32 | A plan is granted only when its payment is confirmed. An abandoned QR leaves the store on its previous entitlement. |
| BR-33 | A renewal extends from `max(now, planExpiresAt)`, not from `now`, so paying early never loses time. |

**Reviews**

| ID | Rule |
|---|---|
| BR-34 | A review requires: the order belongs to the caller (else 404), the order contains the product (else `404 ORDER_ITEM_NOT_FOUND`), the order is `DELIVERED` (else `409 ORDER_NOT_DELIVERED`), and no review exists for `(buyerId, orderId, productId)` (else `409 ALREADY_REVIEWED`).[^reviews] |
| BR-35 | `verifiedPurchase` is always `true`; it is never read from the request. `moderationStatus` defaults to `APPROVED`.[^reviews] |
| BR-36 | Product and store ratings are recomputed from all `APPROVED` reviews, average rounded to **1 decimal**, `reviewCount` = count. Never increment in place.[^reviews] |
| BR-37 | Public review lists return only `APPROVED` reviews, plus a 1–5 `ratingBreakdown`, `total`, `page`, `limit`, `totalPages` (minimum 1).[^reviews] |

**Catalog**

| ID | Rule |
|---|---|
| BR-38 | Public product listing defaults to `status = ACTIVE`, `page = 1`, `limit = 12`, maximum `limit = 60`, `sort = newest`.[^catalog] |
| BR-39 | Sort keys: `newest` → `createdAt DESC`; `price-low` → `price ASC`; `price-high` → `price DESC`; `rating` → `rating DESC, reviewCount DESC`; `popular` → `soldCount DESC, rating DESC`.[^catalog] |
| BR-40 | Search is a case-insensitive substring match over `name`, `description`, `category`, `sellerName`, with regex metacharacters escaped so input is never a pattern.[^catalog] |
| BR-41 | Category, subcategory and location match either the display name or its slug form, where each hyphen matches any run of non-alphanumeric characters.[^catalog] |
| BR-42 | Collection `handmade-crafts` expands to categories `Handmade Crafts, Pottery, Weaving, Bamboo Products`; `agro-products` to `Rice Products, Palm Sugar, Local Food, Dried Fruits`. `under-5` caps `priceMax` at 5 (taking the stricter bound). `best-sellers` sorts `soldCount DESC, rating DESC`; `new-arrivals` sorts `createdAt DESC`; `top-picks` sorts `rating DESC, soldCount DESC`. A collection sort overrides the `sort` parameter.[^catalog] |
| BR-43 | A product's `sellerId`, `sellerUserId` and `sellerName` are always written from the authenticated seller's session and store, never from the request body.[^catalog] |
| BR-44 | Product lookup accepts either a UUID or a slug. Unknown → `404 PRODUCT_NOT_FOUND`. |
| BR-45 | Slugs are lowercase, non-alphanumeric runs replaced by a single hyphen, trimmed; uniqueness is enforced by the database. |

**Promotions**

| ID | Rule |
|---|---|
| BR-46 | Slide pricing: `billableDays = isFree ? max(0, days − freeDays) : days`; `totalPrice = round(billableDays × dailyRate)`; `days` is at least 1 and defaults to 7; default `freeDays = 7`, `dailyRate = 3`.[^promo] |
| BR-47 | A slide is live when `status = APPROVED`, `startDate ≤ now ≤ endDate`, and it is a house slide or requires no payment. **Legacy naming warning:** `isPaid` means *no payment is required* (`totalPrice = 0`), not "has been paid". Do not invert it. The target sets `isPaid` only after a settled PayWay payment; the legacy `POST /slides/:id/pay` marks it without charging and exists only for compatibility.[^promo] |
| BR-48 | Seller slides are created as `DRAFT` or `PENDING_APPROVAL`. A slide that is `APPROVED` or `REJECTED` cannot be edited by the seller (`400 CANNOT_EDIT`).[^promo] |
| BR-49 | `HERO` has no default fallback; `BRAND_ADS` falls back to the curated default slides when nothing is live.[^promo] |

**Identity**

| ID | Rule |
|---|---|
| BR-50 | Email is trimmed, lower-cased and unique. Password is 8–72 chars and must contain a lowercase letter, an uppercase letter and a digit.[^auth-val] |
| BR-51 | 5 consecutive failed logins lock the account for 15 minutes (both configurable).[^env] |
| BR-52 | Access token lifetime is 15 minutes; refresh token lifetime is 7 days. Both configurable.[^env] |
| BR-53 | `token_version` is embedded in the access token and bumped on password change, password reset and suspension. A mismatch invalidates the token immediately.[^user-model] |
| BR-54 | Email verification uses a 6-digit code, valid 10 minutes, at most 5 attempts. |
| BR-55 | Password reset tokens are single-use and valid 30 minutes; the database stores only a hash. |
| BR-56 | Any resource owned by another user returns **404**, not 403. This applies to stores, orders, reviews, payouts, POS registers, support cases and slides.[^pattern] |
| BR-57 | Archiving a product is refused with `409 PRODUCT_IN_OPEN_ORDERS` when any non-terminal order (`PENDING`, `CONFIRMED`, `SHIPPED`) contains it. The check is a read-only `order-service` query; otherwise the product is set to `status = ARCHIVED`, never hard-deleted. This is a target fix; legacy archives unconditionally.[^orders] |

[^cart]: `apps/api/src/modules/cart/cart.service.ts`
[^orders]: `apps/api/src/modules/orders/orders.service.ts`
[^order-model]: `apps/api/models/Order.ts`
[^payouts]: `apps/api/src/modules/payouts/payouts.service.ts`
[^settings]: `apps/api/models/PlatformSetting.ts`
[^subs]: `apps/api/src/modules/subscriptions/subscriptions.service.ts`
[^reviews]: `apps/api/src/modules/reviews/reviews.service.ts`
[^catalog]: `apps/api/src/modules/catalog/catalog.service.ts` and `catalog.validation.ts`
[^promo]: `apps/api/src/modules/promotions/promotions.service.ts`
[^auth-val]: `apps/api/src/modules/auth/auth.validation.ts`
[^env]: `apps/api/src/config/env.ts`
[^user-model]: `apps/api/models/User.ts`
[^pattern]: consistent across `orders`, `reviews`, `payouts`, `subscriptions`, `promotions`

### 19.4 State machines

**Order** — the transition table is the only authority; there is no "admin can do anything".

| From | To | Allowed actors |
|---|---|---|
| `PENDING` | `CONFIRMED` | `SELLER`, `ADMIN` |
| `PENDING` | `CANCELLED` | `BUYER`, `SELLER`, `ADMIN` |
| `CONFIRMED` | `SHIPPED` | `SELLER`, `ADMIN` |
| `CONFIRMED` | `CANCELLED` | `SELLER`, `ADMIN` |
| `SHIPPED` | `DELIVERED` | `SELLER`, `ADMIN` |
| `DELIVERED` | — | terminal |
| `CANCELLED` | — | terminal |

A buyer **cannot** cancel after the seller has confirmed. Illegal transition → `409 ILLEGAL_TRANSITION`; requesting the current status → `409 ALREADY_IN_STATUS`. `CANCELLED` is the only status that releases stock.

**Seller application**

```text
DRAFT ──submit──▶ SUBMITTED ──review──▶ UNDER_REVIEW ──▶ APPROVED
                                              └────────▶ REJECTED
APPROVED ──suspend──▶ SUSPENDED
```

**Promotion slide**

```text
DRAFT ──submit──▶ PENDING_APPROVAL ──approve──▶ APPROVED ──expire──▶ EXPIRED
                          └──reject──▶ REJECTED
APPROVED ──pause──▶ PAUSED ──resume──▶ APPROVED
```

**Payout**

```text
PENDING ──mark paid──▶ PAID
PENDING ──cancel──▶ CANCELLED   (releases its orders back to the balance)
```

**Subscription payment** — `PENDING → PAID | FAILED`; a paid record may later become `REFUNDED`.

### 19.5 Canonical request validation

Implement as Jakarta Bean Validation alongside the exact messages below where the legacy contract is observable, and the listed status code on failure.

| Endpoint | Field | Rule | On failure |
|---|---|---|---|
| register | `name` | 2–100 chars, trimmed | 422 |
| register | `email` | valid email, ≤254, lower-cased | 422 `VALIDATION_ERROR` |
| register | `password` | 8–72, lower + upper + digit | 422 |
| register | `confirmPassword` | equals `password` | 422 on `confirmPassword` |
| register | `phone` | 8–30, optional | 422 |
| register-seller | + `storeName` | 2–120 | 422 |
| register-seller | + `category` | 2–80 | 422 |
| register-seller | + `description` | ≤2000, optional | 422 |
| login | `expectedRole` | one of `BUYER,SELLER,ADMIN`, optional | `401 INVALID_CREDENTIALS` if the account role differs (deliberately not disclosed) |
| change-password | `newPassword` | must differ from `currentPassword` | 422 |
| create-order | `items` | 1–50 entries, `quantity` 1–999 | 422 |
| create-order | `deliveryInfo.fullName` | 2–120 | 422 |
| create-order | `deliveryInfo.phone` | 6–30 | 422 |
| create-order | `deliveryInfo.province` / `city` | 2–80 | 422 |
| create-order | `deliveryInfo.address` | 4–300 | 422 |
| create-order | `deliveryInfo.note` | ≤500, optional | 422 |
| create-order | `paymentMethod` | enum `PaymentMethod` | 422 |
| transition | `status` | enum `OrderStatus` | 422 |
| transition | `note` | ≤500, optional | 422 |
| list products | `limit` | 1–60, default 12 | 422 |
| list products | `page` | ≥1, default 1 | 422 |
| list products | `priceMin`/`priceMax` | 0–1,000,000; `min ≤ max` | 422 |
| add to cart | `quantity` | integer 1–999, default 1 | 422 |
| update cart item | `quantity` | integer 1–999 | 422 |
| create review | `rating` | integer 1–5 | 422 |
| create review | `comment` | required, 1–2000 chars, trimmed | 422 |
| create review | `images` | ≤6 entries, each a URL ≤2048 chars, optional | 422 |
| list product reviews | `page`/`limit` | page ≥1; limit 1–50, default 10 | 422 |
| any body endpoint | unknown field | rejected where the legacy schema is `.strict()` (register, login, order, review) | 422 |

Status-code conventions used throughout: `400` malformed request that is not a field error, `401` missing/invalid token, `403` authenticated but wrong role or unapproved seller, `404` missing **or not owned**, `409` domain conflict (stock, duplicate, state), `422` validation, `429` rate limited, `500` unexpected.

### 19.6 Canonical response shapes

These are the exact DTOs the Angular app consumes. Field names are part of the contract.

**Auth success (login and verify-email)**

```json
{
  "message": "Signed in successfully",
  "user": { "id": "uuid", "name": "Sokha", "email": "sokha@example.com", "phone": "+855...", "role": "BUYER", "status": "ACTIVE", "emailVerified": true },
  "token": "<jwt>",
  "accessToken": "<jwt>"
}
```

The access token is returned under **both** `token` and `accessToken` for legacy compatibility, and both tokens are also set as httpOnly cookies: `khmercraft_access` (15 min) and `khmercraft_refresh` (7 days), `SameSite=Lax` in development and `Strict` in production, `Secure` in production, `Path=/`. Browsers authenticate with the cookie; `Authorization: Bearer <jwt>` is also accepted, and the body token exists for non-browser clients.

- `POST /auth/register` returns `201 {message,email}` and starts no session.
- `POST /auth/register-seller` returns `201 {message,user,token,accessToken,store{id,slug,storeName}}`.
- `POST /auth/refresh` returns `200 {message,user}` and rotates both cookies; it does **not** echo a token in the body.
- `POST /auth/logout` returns `200 {message}` and clears both cookies.

**Product list item** — note `image: null`, `hasImage: true`, and no `images` array.

```json
{
  "id": "uuid",
  "name": "Handwoven Silk Krama",
  "slug": "handwoven-silk-krama",
  "description": "...",
  "price": 42.00,
  "compareAtPrice": null,
  "category": "Weaving",
  "subcategory": "Silk",
  "sellerId": "uuid",
  "sellerName": "Angkor Silk",
  "storeName": "Angkor Silk Studio",
  "location": "Siem Reap",
  "image": null,
  "images": [],
  "variants": [],
  "rating": 4.6,
  "reviewCount": 12,
  "stock": 8,
  "warehouseId": null,
  "soldCount": 31,
  "status": "ACTIVE",
  "hasImage": true,
  "createdAt": "2026-11-02T08:00:00.000Z",
  "updatedAt": "2026-12-01T09:30:00.000Z"
}
```

**Product detail** — same fields, but `image` and `images` carry CDN URLs, `variants` carries `{ label, imageUrl }`, and `related` is included.

**Product list envelope**

```json
{
  "products": [ /* items */ ],
  "total": 128,
  "page": 1,
  "limit": 12,
  "totalPages": 11,
  "appliedFilters": {
    "search": null, "category": null, "subcategory": null, "storeId": null,
    "location": null, "collection": null, "priceMin": null, "priceMax": null,
    "sort": "newest", "status": "ACTIVE"
  }
}
```

**Cart**

```json
{
  "id": "uuid",
  "userId": "uuid",
  "items": [
    {
      "id": "uuid",
      "productId": "uuid",
      "productName": "Handwoven Silk Krama",
      "productSlug": "handwoven-silk-krama",
      "productImage": "https://cdn/.../card.webp",
      "sellerId": "uuid",
      "sellerName": "Angkor Silk",
      "storeName": "Angkor Silk Studio",
      "price": 42.00,
      "quantity": 2,
      "subtotal": 84.00,
      "stock": 8,
      "status": "ACTIVE"
    }
  ],
  "subtotal": 84.00,
  "deliveryFee": 0.00,
  "total": 84.00,
  "itemCount": 2,
  "createdAt": "2026-12-01T10:00:00.000Z",
  "updatedAt": "2026-12-02T10:00:00.000Z"
}
```

**Order**

```json
{
  "id": "uuid",
  "orderNumber": "KC-261206-A1B2C3",
  "buyerId": "uuid",
  "buyerName": "Sokha Chan",
  "buyerPhone": "+85512345678",
  "items": [
    {
      "productId": "uuid",
      "productName": "Handwoven Silk Krama",
      "productImage": "https://cdn/.../full.webp",
      "sellerId": "uuid",
      "sellerUserId": "uuid",
      "sellerName": "Angkor Silk",
      "storeName": "Angkor Silk Studio",
      "price": 42.00,
      "quantity": 2,
      "subtotal": 84.00
    }
  ],
  "deliveryInfo": {
    "fullName": "Sokha Chan", "phone": "+85512345678",
    "province": "Siem Reap", "city": "Siem Reap",
    "address": "Wat Bo village, house 12", "note": null
  },
  "paymentMethod": "ABA_PAYWAY",
  "paymentStatus": "PENDING",
  "orderStatus": "PENDING",
  "hasPaymentTranId": true,
  "subtotal": 84.00,
  "deliveryFee": 0.00,
  "totalAmount": 84.00,
  "statusHistory": [
    { "status": "PENDING", "at": "...", "by": "BUYER", "note": null }
  ],
  "createdAt": "...",
  "updatedAt": "..."
}
```

**Review list**

```json
{
  "reviews": [
    {
      "id": "uuid", "buyerName": "Sokha C.", "productId": "uuid",
      "productName": "Handwoven Silk Krama", "rating": 5,
      "comment": "Beautiful weave", "images": ["https://cdn/..."],
      "verifiedPurchase": true, "sellerResponse": null,
      "createdAt": "..."
    }
  ],
  "ratingBreakdown": { "1": 0, "2": 0, "3": 1, "4": 2, "5": 9 },
  "total": 12, "page": 1, "limit": 10, "totalPages": 2
}
```

**Subscription**

```json
{
  "storeId": "uuid", "storeName": "Angkor Silk Studio",
  "plan": "PREMIUM", "effectivePlan": "PREMIUM",
  "expiresAt": "2027-01-05T00:00:00.000Z", "active": true,
  "prices": { "STANDARD": 12, "PREMIUM": 29 }, "periodDays": 30
}
```

**Payout account** — `accountNumber` is masked as `•••• 1234` unless the caller is the owner making a full request.

**Error**

```json
{ "error": { "code": "INSUFFICIENT_STOCK", "message": "Only 3 left in stock", "details": { "available": 3, "requested": 5 } } }
```

`details` is omitted when empty. The Angular interceptor reads `error.code` first, then `error.message`.

### 19.7 ABA PayWay adapter contract

The merchant account is **KHQR-only**: a purchase returns a QR payload as JSON, not a hosted checkout URL. Nothing redirects the browser. This is verified behaviour; do not build a redirect flow.

**Base URL:** sandbox or production from `PAYWAY_BASE_URL`.

**Create a transaction:** `POST {base}/api/payment-gateway/v1/payments/purchase`, `multipart/form-data`.

Fields, in this exact order (the order is part of the hash):

```text
req_time, merchant_id, tran_id, amount, items, shipping, firstname, lastname,
email, phone, type, payment_option, return_url, cancel_url, continue_success_url,
return_deeplink, currency, custom_fields, return_params, payout, lifetime,
additional_params, google_pay_token, skip_success_page
```

Rules:

- `req_time` = UTC `yyyyMMddHHmmss` (`20261206091522`).
- `tran_id` = `("KC" + base36(now) + 10 hex chars).toUpperCase()` truncated to **20 characters**; unique per attempt.
- `amount` = `toFixed(2)`; `currency = "USD"` only. KHR is rejected by the gateway.
- `items` = Base64 of `[{"name","quantity","price"}]`.
- `return_url` = Base64 of the server callback URL; `cancel_url` and `continue_success_url` = Base64 of the web URLs; `return_deeplink` = Base64 of `{"web_url": "<successUrl>"}`.
- `type = "purchase"`, `payment_option = "abapay_khqr_deeplink"`, `lifetime = "30"` (minutes).
- Empty fields are omitted from the form but **still occupy their slot in the hash input**.
- `hash` = Base64(HMAC-SHA512(concatenation of the field values in the order above, `PAYWAY_API_KEY`)).
- If the response `status.code != "00"`, return `502 PAYWAY_REQUEST_FAILED` and log the gateway message.
- A successful response has `qrImage` (`data:image/png;base64,…`), `qrString` (EMVCo payload), optional `abapay_deeplink`, `app_store`, `play_store`. Expiry = now + 30 min.

**Check a transaction:** `POST {base}/api/payment-gateway/v1/payments/check-transaction-2`, JSON body:

```json
{ "req_time": "yyyyMMddHHmmss", "merchant_id": "…", "tran_id": "…", "hash": "…" }
```

`hash = Base64(HMAC-SHA512(req_time + merchant_id + tran_id, API_KEY))`.

Read the outcome from `data.payment_status_code`, **not** from the top-level `status` (that only says the lookup worked):

| Code | Meaning | Mapped status |
|---:|---|---|
| `0` | Approved | `PAID` |
| `2` | Pending | `PENDING` |
| `3` | Declined | `FAILED` |
| `4` | Refunded | `REFUNDED` |
| `7` | Cancelled | `FAILED` |
| lookup `status.code = 6` | Unknown `tran_id` (normal for ~2 s after creation) | `PENDING` |

**Settlement rule:** a webhook or browser return is only a trigger. The service must call `check-transaction-2` and settle from its answer, guarded by a unique constraint on `tran_id`. A `PENDING` lookup is not a failure and must not cancel the order.

### 19.8 Event catalog

Canonical names use the Appendix A envelope and `.v1` suffix. All are published through the outbox, after commit. "Consumers" is the minimum set that must react; adding a consumer is not a breaking change.

| Event | Producer | Consumers | Payload keys |
|---|---|---|---|
| `user.registered.v1` | auth | notification, store | `userId, email, name, role, locale` |
| `user.verified.v1` | auth | notification | `userId, email` |
| `user.password.changed.v1` | auth | notification | `userId, email` |
| `user.suspended.v1` | auth | all (token cache invalidation), notification | `userId, reason, byUserId` |
| `user.profile.updated.v1` | auth | analytics | `userId, changed[]` |
| `store.created.v1` | store | catalog, analytics, admin | `storeId, ownerId, name, slug` |
| `store.updated.v1` | store | catalog, analytics | `storeId, name, slug, changed[]` |
| `store.approved.v1` | store | notification, catalog | `storeId, ownerId, approvedBy` |
| `store.rejected.v1` | store | notification | `storeId, ownerId, reason` |
| `product.created.v1` | catalog | analytics, search | `productId, storeId, name, price, category` |
| `product.updated.v1` | catalog | analytics, search | `productId, storeId, changed[]` |
| `product.archived.v1` | catalog | analytics, search | `productId, storeId` |
| `stock.decremented.v1` | catalog | analytics | `orderId, storeId, lines[{productId,quantity}]` |
| `stock.restored.v1` | catalog | analytics | `orderId, storeId, lines[{productId,quantity}]` |
| `order.placed.v1` | order | payment, notification, analytics, payout (no-op until delivered) | `orderId, orderNumber, buyerId, storeId, total, itemCount, lines[]` |
| `order.status.changed.v1` | order | notification, analytics | `orderId, orderNumber, from, to, by, at` |
| `order.cancelled.v1` | order | payment, catalog, analytics, notification | `orderId, orderNumber, reason, by` |
| `order.delivered.v1` | order | payout, notification, review | `orderId, storeId, buyerId, deliveredAt` |
| `payment.succeeded.v1` | payment | order, notification, analytics, payout | `paymentId, orderId, provider, providerTransactionId, amount, currency, paidAt` |
| `payment.failed.v1` | payment | order, notification | `paymentId, orderId, reason` |
| `payment.refunded.v1` | payment | order, payout, analytics, notification | `paymentId, orderId, amount, refundedAt` |
| `subscription.paid.v1` | payment | store, notification, analytics | `paymentId, storeId, plan, periodStart, periodEnd, amount` |
| `payout.created.v1` | payout | notification, analytics | `payoutId, storeId, amount, lineCount` |
| `payout.paid.v1` | payout | notification, analytics | `payoutId, storeId, amount, reference, paidAt` |
| `payout.cancelled.v1` | payout | analytics | `payoutId, storeId, reason` |
| `slide.submitted.v1` | promotion | notification, admin | `slideId, storeId, title` |
| `slide.approved.v1` | promotion | payment, notification | `slideId, storeId, startDate, endDate, totalPrice` |
| `slide.rejected.v1` | promotion | notification | `slideId, storeId, reason` |
| `review.created.v1` | review | notification, analytics | `reviewId, productId, storeId, rating, buyerName` |
| `review.replied.v1` | review | notification | `reviewId, storeId, buyerId` |
| `review.flagged.v1` | review | admin, notification | `reviewId, storeId, reason` |
| `pos.sale.completed.v1` | pos | analytics, catalog | `posOrderId, storeId, shiftId, total, paymentMethod, lines[]` |
| `pos.refund.completed.v1` | pos | analytics, catalog | `refundId, posOrderId, storeId, amount, lines[]` |
| `pos.shift.closed.v1` | pos | analytics | `shiftId, storeId, expectedCash, actualCash, variance` |
| `support.case.opened.v1` | support | notification, admin | `caseId, storeId?, buyerId?, subject, priority` |
| `support.message.added.v1` | support | notification | `caseId, senderRole, preview` |
| `support.case.resolved.v1` | support | notification | `caseId, resolution, resolvedBy` |
| `media.ready.v1` | media | catalog, store | `mediaId, ownerId, url, variants` |
| `email.requested.v1` | any | notification | `template, to, locale, variables` |
| `notification.created.v1` | notification | — (delivered via SSE) | `notificationId, userId, type, title` |

Ordering is guaranteed per `orderId` / `storeId` / `payoutId` only. Consumers must never assume global order.

## 20. Endpoint contract catalog

Every endpoint the Angular app calls. `Auth` column: `—` public, `A` any authenticated user, `B/S/AD` buyer/seller/admin, `own` ownership required (returns 404 if not owned). Response shapes `{…}` refer to §19.6.

### 20.1 Authentication (`/auth` and `/api/auth`)

Both prefixes mount the same handlers. Implement both for compatibility.

| Method | Path | Auth | Request | Success | Errors |
|---|---|---|---|---|---|
| POST | `/auth/register` | — | `{name,email,password,confirmPassword,phone?}` | `201 {message,email}` — **no session** | `409 EMAIL_IN_USE`, `422 VALIDATION_ERROR`, `503 EMAIL_NOT_CONFIGURED` |
| POST | `/auth/register-seller` | — | `{name,email,password,confirmPassword,phone?,storeName,category,description?}` | `201 {message,user,token,accessToken,store{id,slug,storeName}}` + cookies | `409 EMAIL_IN_USE`, `401 INVALID_CREDENTIALS` (existing buyer, wrong password), `422`, `503 EMAIL_NOT_CONFIGURED` when a new account is created |
| GET | `/auth/google` | — | `returnUrl?` | `302` to Google | `503 OAUTH_NOT_CONFIGURED` |
| GET | `/auth/google/callback` | — | `code`, `state` | `302` to `${WEB_URL}${returnUrl}` with cookies set | `302` to `/login?oauthError=google` on any failure |
| GET | `/auth/telegram` | — | `returnUrl?` | `302` to Telegram | `503 OAUTH_NOT_CONFIGURED` |
| GET | `/auth/telegram/callback` | — | Telegram payload | `302` to `${WEB_URL}${returnUrl}` with cookies set | `302` to `/login?oauthError=telegram` on any failure |
| POST | `/auth/verify-email` | — | `{email,code}` (6 digits) | `200 {message,user,token,accessToken}` + cookies | `400 INVALID_CODE` |
| POST | `/auth/resend-code` | — | `{email}` | `200 {message}` (always, prevents enumeration) | `503 EMAIL_NOT_CONFIGURED` |
| POST | `/auth/login` | — | `{email,password,expectedRole?}` | `200 {message,user,token,accessToken}` + cookies | `401 INVALID_CREDENTIALS` (incl. role mismatch), `403 ACCOUNT_INACTIVE`, `403 EMAIL_NOT_VERIFIED`, `423 ACCOUNT_LOCKED` |
| POST | `/auth/refresh` | refresh cookie | — | `200 {message,user}` + rotated cookies | `401 INVALID_REFRESH_TOKEN` (also used on reuse; the family is revoked) |
| POST | `/auth/logout` | — | — | `200 {message}` + cookies cleared | — |
| POST | `/auth/forgot-password` | — | `{email}` | `200 {message}` (may include `resetToken` in dev) | `503 EMAIL_NOT_CONFIGURED` |
| POST | `/auth/reset-password` | — | `{token,password,confirmPassword}` | `200 {message}` | `400 INVALID_RESET_TOKEN` |
| PATCH | `/auth/change-password` | A | `{currentPassword,newPassword,confirmPassword}` | `200 {message}` | `400 WRONG_PASSWORD`, `422` |
| GET | `/auth/me` | A | — | `200 {user}` | `401` |

Seller registration creates the account **and** a store with `onboardingStatus=COMPLETED`, `verificationStatus=UNVERIFIED`, `subscriptionPlan=STARTER`, and starts a session. If the email already belongs to an active `BUYER`, the same endpoint upgrades that account to `SELLER` when the supplied password matches (a wrong password is `401 INVALID_CREDENTIALS`). The response includes the store so the dashboard can redirect immediately.

### 20.2 Catalog

| Method | Path | Auth | Request | Success | Errors |
|---|---|---|---|---|---|
| GET | `/api/products` | — | query: `search,category,subcategory,storeId,location,collection,priceMin,priceMax,sort,page,limit,status` | `200` product list envelope | `422` on bad paging/price |
| GET | `/api/products/mine` | S/AD | query: `page,limit,status,search` | `200` list envelope, seller-scoped | `403` |
| GET | `/api/products/:id` | — | id or slug | `200` product detail + `related[]` | `404 PRODUCT_NOT_FOUND` |
| GET | `/api/products/:id/image` | — | — | `200` image bytes (`image/*`, long cache) or `302` to CDN | `404 IMAGE_NOT_FOUND` |
| GET | `/api/products/:id/reviews` | — | query `page,limit,sort=newest\|oldest\|highest\|lowest` | `200` review list | `404 PRODUCT_NOT_FOUND` |
| POST | `/api/products` | S/AD | `{name,description?,price,compareAtPrice?,category,subcategory?,location?,image?,images?,variants?,stock?,warehouseId?,status?}` | `201` product detail | `403`, `409 SLUG_TAKEN`, `422` |
| PATCH | `/api/products/:id` | S/AD own | any subset of the create fields, plus `status` | `200` product detail | `404`, `409 SLUG_TAKEN`, `422` |
| DELETE | `/api/products/:id` | S/AD own | — | `200 {archived:true}` (soft delete) | `404`, `409 PRODUCT_IN_OPEN_ORDERS` |
| GET | `/api/categories` | — | — | `200 {categories:[{name,slug,productCount,subcategories:[{name,slug,productCount}]}],total}` | — |
| GET | `/api/sellers` | — | — | `200 {sellers:[{id,slug,name,storeName,location,productCount,rating,reviewCount,soldCount,hasAccount}],total}` (derived from active products, sorted by `soldCount`) | — |

Rules for the product payload: `sellerId`, `sellerUserId`, `sellerName` and `storeName` are **server-derived** and stripped from input (BR-43). `name` 2–200, `price` > 0 and ≤ 1,000,000, `stock` 0–1,000,000 (default 0), `description` ≤ 4000, `images` ≤ 10, `variants` ≤ 12 with `label` 1–60, `status` ∈ `ACTIVE|DRAFT|ARCHIVED` (default `ACTIVE`). `images` and `variants[].image` accept a URL or a base64 data URI in the legacy system; in the new system they accept **media ids or CDN URLs only** (the migration accepts data URIs during the transition). `storeCategoryId`/`storeSubcategoryId` are not accepted by the legacy endpoint; add them only as a documented new field, never silently.

### 20.3 Cart

All cart routes require authentication and operate on the caller's single cart.

| Method | Path | Auth | Request | Success | Errors |
|---|---|---|---|---|---|
| GET | `/api/cart` | A | — | `200` cart | — |
| POST | `/api/cart/items` | A | `{productId,quantity}` | `200` cart | `404 PRODUCT_NOT_FOUND`, `409 OUT_OF_STOCK`, `409 INSUFFICIENT_STOCK` |
| PATCH | `/api/cart/items/:itemId` | A | `{quantity}` | `200` cart | `404 CART_ITEM_NOT_FOUND`, `409 INSUFFICIENT_STOCK` |
| DELETE | `/api/cart/items/:itemId` | A | — | `200` cart | `404 CART_ITEM_NOT_FOUND` |
| DELETE | `/api/cart/clear` | A | — | `200` empty cart | — |

Adding an existing product **increments** the quantity; the sum is validated against stock, not the increment (BR-13).

### 20.4 Orders

| Method | Path | Auth | Request | Success | Errors |
|---|---|---|---|---|---|
| POST | `/api/orders` | A | `{items?[{productId,quantity}],deliveryInfo,paymentMethod}` | `201` order | `400 CART_EMPTY`, `404 PRODUCT_NOT_FOUND`, `409 INSUFFICIENT_STOCK`, `422` |
| GET | `/api/orders/my-orders` | A | query `page,limit,status` | `200 {orders[],total,page,limit,totalPages}` | `422` |
| GET | `/api/orders/seller` | S/AD | query `page,limit,status` | `200 {orders[],total,page,limit,totalPages}` with `myItems[]`, `myTotal`, `availableActions[]` | `403` |
| GET | `/api/orders/:id` | A (buyer owner, seller with a line, or AD) | — | `200` order | `404 ORDER_NOT_FOUND` |
| PATCH | `/api/orders/:id/status` | per lifecycle | `{status,note?}` | `200` order | `404 ORDER_NOT_FOUND`, `409 ILLEGAL_TRANSITION`, `409 ALREADY_IN_STATUS` |

`POST /api/orders` with `{items}` present ignores the cart; without `items` it consumes the cart and clears it on success. **It always returns `201`, including COD.** For `ABA_PAYWAY` the client then calls the payment checkout endpoint using the returned `id`.

Seller-scoped order rows add `myItems[]` (only this store's lines), `myTotal` (their subtotal), and `availableActions[]` (the transitions legal for the caller), so the seller UI never recomputes permissions. Buyer rows omit them.

`:id` accepts either the order UUID or the `KC-YYMMDD-XXXXXX` order number. The checkout-success deep link `/checkout/pay/:orderNumber` depends on this, so keep the lookup in both `GET` and `PATCH`.

Parity quirk: `GET /api/orders/my-orders` validates `status` but the legacy query does not filter on it. Filtering is a safe target fix; if you keep the quirk, document it in the OpenAPI description.

### 20.5 Payments and subscriptions

| Method | Path | Auth | Request | Success | Errors |
|---|---|---|---|---|---|
| POST | `/api/payments/aba-payway/checkout` | A own | `{orderId}` | `200 {tranId,orderNumber,amount,currency,qrImage,qrString,deeplink,appStore,playStore,expiresAt}` | `404 ORDER_NOT_FOUND`, `400 ALREADY_PAID`, `409 ORDER_NOT_PAYABLE`, `502 PAYWAY_REQUEST_FAILED`, `503 PAYMENT_UNAVAILABLE` |
| GET | `/api/payments/aba-payway/status/:orderId` | A own | — | `200 {orderNumber,paymentStatus,orderStatus,paid}` | `404 ORDER_NOT_FOUND` |
| POST | `/api/payments/aba-payway/callback` | public | PayWay payload | `200 {received:true}` **always** | Never returns 4xx; an unknown or malformed `tran_id` is logged and ignored |
| POST | `/api/subscriptions/checkout` | S own | `{storeId,plan:'STANDARD'\|'PREMIUM'}` | `200 {tranId,amount,currency,qrImage,qrString,deeplink,expiresAt,paymentId,storeId,plan,planLabel,periodDays}` | `404 STORE_NOT_FOUND`, `422` |
| POST | `/api/subscriptions/upgrade` | S own | `{storeId,plan:'STARTER'\|'STANDARD'\|'PREMIUM'}` | `200` subscription view when downgrading to `STARTER`; paid plans return `400 PAYMENT_REQUIRED` | `404`, `422` |
| GET | `/api/subscriptions/payments/:paymentId/status` | S own | — | `200 {status,plan,paidAt?}` | `404` |
| POST | `/api/subscriptions/payments/:paymentId/simulate` | dev only | — | `200 {status:'PAID'}` | `404` outside the dev profile |
| GET | `/api/subscriptions/:storeId` | S own | — | `200 {storeId,storeName,plan,effectivePlan,expiresAt,active,prices:{STANDARD,PREMIUM},periodDays}` | `404 STORE_NOT_FOUND` |
| GET | `/api/subscriptions/:storeId/payments` | S own | query `page,limit` | `200` payment history | `404` |

There is **no `checkoutUrl`**: this merchant is KHQR-only, so the response carries the QR payload and the client renders it. The callback is a **trigger, not a settlement**: it always answers `200` so PayWay stops retrying, then the payment page's polling (or the callback itself) calls `check-transaction-2` and settles from ABA's answer. Only that settlement path may set an order to `PAID` or grant a plan, and it is idempotent by `tran_id`. Paying never advances `orderStatus`.

### 20.6 Reviews

| Method | Path | Auth | Request | Success | Errors |
|---|---|---|---|---|---|
| POST | `/api/reviews` | A (eligibility enforced) | `{orderId,productId,rating,comment,images?}` (≤6 images) | `201` review | `404 ORDER_NOT_FOUND`, `404 ORDER_ITEM_NOT_FOUND`, `409 ORDER_NOT_DELIVERED`, `409 ALREADY_REVIEWED`, `422` |
| GET | `/api/products/:id/reviews` | — | see §20.2 | `200` review list | `404` |
| GET | `/api/sellers/my-stores/:storeId/reviews` | S own | query `rating?,sort=newest\|oldest` | `200` seller review list | `404` |
| POST | `/api/sellers/my-stores/:storeId/reviews/:reviewId/reply` | S own | `{response}` 1–2000 | `200` review | `404`, `409 ALREADY_REPLIED` |
| POST | `/api/sellers/my-stores/:storeId/reviews/:reviewId/flag` | S own | `{reason?}` | `200 {flagged:true}` | `404` |

Review JSON: `{id,buyerName,productId,productName,rating,comment,images[],verifiedPurchase,sellerResponse,createdAt}`. The product review list returns `{reviews[],ratingBreakdown:{1..5},total,page,limit,totalPages}`, sorted `newest` (default), `oldest`, `highest`, `lowest`, and only `APPROVED` reviews. Aggregates are recomputed from approved reviews, never incremented in place, and rounded to one decimal.

### 20.7 Sellers, stores and applications

| Method | Path | Auth | Request | Success | Errors |
|---|---|---|---|---|---|
| GET | `/api/sellers/stores` | — | query `page,limit` | `200 {stores[],pagination:{total,page,limit,totalPages}}` | `422` |
| GET | `/api/sellers/stores/:storeId` | — | id or slug | `200` public store shape (no products, no payout data) | `404 STORE_NOT_FOUND` |
| GET | `/api/sellers/my-stores` | A | — | `200` array of owner store views | — |
| POST | `/api/sellers/my-stores` | A | `{storeName,storeDescription?,appearance?,location?,phoneNumber?,category?,logoUrl?,bannerUrl?,subscriptionPlan?,paymentMethod?}` | `201 {store,roleChanged,pendingPlan}` + reissued cookies when `roleChanged` | `403 ACCOUNT_INACTIVE`, `403 EMAIL_NOT_VERIFIED`, `409 SLUG_TAKEN`, `422` |
| GET | `/api/sellers/my-stores/:storeId` | own | — | `200` store (private view) | `404` |
| PUT | `/api/sellers/my-stores/:storeId/profile` | own | any of `storeName,storeDescription,appearance,storeTagline,announcement,theme,showContact,featuredProductIds(max 12),location,phoneNumber,category,logoUrl,bannerUrl,storeAvatarUrl,storeCoverImages(max 10)` | `200` store | `404`, `422` |
| GET | `/api/sellers/my-stores/:storeId/orders` | own | query `search,status,dateRange=7d\|30d\|month,page,limit` | `200` order list | `404` |
| GET | `/api/sellers/my-stores/:storeId/customers` | own | query `page,limit,search` | `200` aggregated customers | `404` |
| GET | `/api/sellers/my-stores/:storeId/customers/:customerId` | own | — | `200` customer detail + orders | `404` |
| GET | `/api/sellers/my-stores/:storeId/finance` | own | — | `200 {available,onHold,grossSales,commission,nextPayoutDate}` | `404` |
| GET | `/api/sellers/my-stores/:storeId/analytics` | own | query `period=today\|7d\|30d\|all` (default `30d`) | `200` sales series + top products | `404` |
| GET | `/api/sellers/my-stores/:storeId/notifications` | own | — | `200` array of derived items `{id,type,icon,title,message,date,read:false}` from recent orders, low stock (≤5) and slide updates | `404` |
| POST | `/api/sellers/apply` | A | `{firstName,lastName,phoneNumber,province,primaryCategory}` | `201` application | `409 ALREADY_APPLIED`, `422` |
| GET | `/api/sellers/apply` | AD | query `status,page,limit` | `200` application queue | — |
| PATCH | `/api/sellers/apply/:applicationId` | AD | `{decision:UNDER_REVIEW\|APPROVED\|REJECTED\|SUSPENDED,rejectionReason?,adminNotes?}` | `200` application | `404`, `422` (rejection requires reason) |

The store directory lists every store with `onboardingStatus = COMPLETED`; `isVerified` is a badge on the card, not a filter. Creating a store does **not** grant a paid plan: `subscriptionPlan` is always persisted as `STARTER`, the requested plan is echoed as `pendingPlan`, and the seller buys it through the subscription QR. The account becomes `SELLER` (and the session cookies are reissued) only when the onboarding call includes `subscriptionPlan` or `paymentMethod`.

### 20.8 Store categories, collections and warehouses

**Store categories** — a seller's own taxonomy, separate from the marketplace taxonomy.

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/store-categories/stores/:storeId` | — | — | `200` visible category tree |
| GET | `/api/store-categories/my-stores/:storeId` | own | — | `200` full category tree |
| POST | `/api/store-categories/my-stores/:storeId` | own | `{name,description?,imageUrl?}` | `201` category |
| PATCH | `/api/store-categories/my-stores/:storeId/reorder` | own | `{orderedIds:string[]}` (1–200) | `200` tree |
| PATCH | `/api/store-categories/my-stores/:storeId/:categoryId` | own | `{name?,description?,imageUrl?,visible?,sortOrder?}` | `200` category |
| DELETE | `/api/store-categories/my-stores/:storeId/:categoryId` | own | — | `200 {deleted:true}` |
| POST | `/api/store-categories/my-stores/:storeId/:categoryId/subcategories` | own | `{name}` | `201` subcategory |
| PATCH | `/api/store-categories/my-stores/:storeId/:categoryId/subcategories/reorder` | own | `{orderedIds}` | `200` category |
| PATCH | `/api/store-categories/my-stores/:storeId/:categoryId/subcategories/:subcategoryId` | own | `{name?,visible?,sortOrder?}` | `200` subcategory |
| DELETE | `/api/store-categories/my-stores/:storeId/:categoryId/subcategories/:subcategoryId` | own | — | `200 {deleted:true}` |

**Store collections** — curated product groups inside a store.

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/store-collections/stores/:storeId` | — | — | `200` visible collections |
| GET | `/api/store-collections/stores/:storeId/:collectionId` | — | — | `200` collection + products |
| GET | `/api/store-collections/my-stores/:storeId` | own | — | `200` all collections |
| POST | `/api/store-collections/my-stores/:storeId` | own | `{name,description?,coverImage?,productIds?,visible?}` | `201` collection |
| PATCH | `/api/store-collections/my-stores/:storeId/:collectionId` | own | `{name?,description?,coverImage?,productIds?,visible?,sortOrder?}` | `200` collection |
| DELETE | `/api/store-collections/my-stores/:storeId/:collectionId` | own | — | `200 {deleted:true}` |

**Warehouses** — physical stock locations.

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/warehouses/my-stores/:storeId` | own | — | `200` warehouses |
| POST | `/api/warehouses/my-stores/:storeId` | own | `{name,type?,province,district?,commune?,addressLine?,notes?,contactName?,phoneNumber?,openingHours?,isDefault?}` | `201` warehouse |
| PATCH | `/api/warehouses/my-stores/:storeId/:warehouseId` | own | any create field + `isActive?` | `200` warehouse |
| DELETE | `/api/warehouses/my-stores/:storeId/:warehouseId` | own | — | `200 {deleted:true}` |

Exactly one warehouse per store may be `isDefault`; setting a new default clears the previous one in the same transaction.

### 20.9 Promotions

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/promotions/active` | — | query `placement=HERO\|BRAND_ADS` (default `BRAND_ADS`) | `200` **array** of slides; `BRAND_ADS` falls back to curated defaults when none are live, `HERO` returns `[]` |
| GET | `/api/promotions/campaigns` | — | — | `200` **array** of campaigns |
| POST | `/api/promotions/slides/apply` | S own | `{storeId,campaignId?,badge?,title,subtitle?,imageUrl?,targetType,targetId,buttonText?,startDate,days,isDraft?}` | `201` slide |
| GET | `/api/promotions/slides/my` | S | — | `200` **array** of the caller's slides |
| PATCH | `/api/promotions/slides/:id` | own | `{title?,subtitle?,imageUrl?,targetType?,targetId?,startDate?,days?}` | `200` slide |
| POST | `/api/promotions/slides/:id/submit` | own | — | `200` slide (`PENDING_APPROVAL`) |
| DELETE | `/api/promotions/slides/:id` | own | — | `200 {deleted:true}` |
| POST | `/api/promotions/slides/:id/pay` | own | — | `200` slide with `isPaid=true` — **legacy marks it paid without charging** (see below) |
| POST | `/api/promotions/campaigns` | AD | `{title,theme?,kicker?,description,bannerImage?,startDate,endDate,isFree,dailyRate?}` | `201` campaign |
| PATCH | `/api/promotions/campaigns/:id` | AD | `{title?,theme?,kicker?,description?,status?,isFree?,dailyRate?}` | `200` campaign |
| GET | `/api/promotions/admin/slides` | AD | query `status?,placement?` (no pagination) | `200` **array** with `isLive` per slide |
| PATCH | `/api/promotions/admin/slides/:id/review` | AD | `{status:'APPROVED'\|'REJECTED',rejectionReason?}` | `200` slide |
| PUT | `/api/promotions/admin/slides/reorder` | AD | `{placement,ids:string[]}` (1–100) | `200 {slides[]}` |
| POST | `/api/promotions/admin/slides` | AD | `{placement,badge?,title,subtitle?,imageUrl,targetUrl,buttonText?,theme?,startDate?,endDate?,publish?}` | `201` house slide |
| PATCH | `/api/promotions/admin/slides/:id` | AD | any house-slide field | `200` slide |
| PATCH | `/api/promotions/admin/slides/:id/status` | AD | `{status:'APPROVED'\|'PAUSED'\|'DRAFT'}` | `200` slide |
| DELETE | `/api/promotions/admin/slides/:id` | AD | — | `200 {deleted:true}` |

`targetUrl` must be a same-site path: `/^\/(?!\/)/`. Rejection requires a reason. Pricing follows BR-46.

> **Warning:** `POST /api/promotions/slides/:id/pay` in the legacy API only flips `isPaid` and stamps `paidAt`; it charges nothing. Keep that behaviour for the compatibility path, but the target implementation must settle the charge through PayWay before setting `isPaid` (BR-47), or the feature is free advertising. A `TODO(decision)` is acceptable only if the deploy is non-production.

**Seller store-discounts** (legacy paths live under `/api/sellers`; owned by `promotion-service`)

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/sellers/my-stores/:storeId/promotions` | own | — | `200` array of `{id,name,code,type,value,appliesTo,productIds,startDate,endDate,status,usageCount}` |
| POST | `/api/sellers/my-stores/:storeId/promotions` | own | `{name,code?,type:'PERCENTAGE'\|'FIXED',value,appliesTo:'ALL_PRODUCTS'\|'SPECIFIC_PRODUCTS',productIds?,startDate,endDate}` | `201` discount |
| DELETE | `/api/sellers/my-stores/:storeId/promotions/:promotionId` | own | — | `200 {success:true}` |

Returned `status` is computed at read time: `EXPIRED` if `endDate < now`, `SCHEDULED` if `startDate > now`, otherwise `ACTIVE` (the stored value is ignored for display). Defaults when omitted: `type=PERCENTAGE`, `value=10`, `appliesTo=ALL_PRODUCTS`, `endDate=start+7 days`. These discounts are **not** applied by the cart or checkout in v1.

### 20.10 POS

All POS routes are scoped to a store the caller owns.

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/sellers/my-stores/:storeId/pos/registers` | own | — | `200` registers |
| POST | `/api/sellers/my-stores/:storeId/pos/registers` | own | `{name,registerNumber,location?,settings?}` | `201` register |
| PATCH | `/api/sellers/my-stores/:storeId/pos/registers/:registerId` | own | `{name?,location?,status?,settings?}` | `200` register |
| GET | `/api/sellers/my-stores/:storeId/pos/shift` | own | query `registerId` | `200` open shift or `null` |
| POST | `/api/sellers/my-stores/:storeId/pos/shift/open` | own | `{startingCash,registerId?,notes?}` | `201` shift | `400 SHIFT_ALREADY_OPEN` |
| POST | `/api/sellers/my-stores/:storeId/pos/shift/close` | own | `{actualCash,notes?}` | `200` shift with `variance` |
| POST | `/api/sellers/my-stores/:storeId/pos/shift/cash-movement` | own | `{type:'IN'\|'OUT'\|'ADJUSTMENT',amount,reason}` | `200` shift | `400 INVALID_AMOUNT`, `404` when no shift is open |
| GET | `/api/sellers/my-stores/:storeId/pos/shifts` | own | query `page,limit` | `200 {shifts,total,page,totalPages}` |
| POST | `/api/sellers/my-stores/:storeId/pos/orders` | own | `{items:[{productId,quantity,variant?}],paymentMethod:'POS_CASH'\|'POS_KHQR'\|'CASH'\|'KHQR',cashReceived?,discountAmount?,discountCode?,taxAmount?,customerName?,customerPhone?,customerId?,registerId?,notes?}` | `201` POS order |
| GET | `/api/sellers/my-stores/:storeId/pos/orders` | own | query `search?,status?,shiftId?,page,limit` | `200 {orders,total,page,totalPages}` |
| POST | `/api/sellers/my-stores/:storeId/pos/orders/:orderId/refund` | own | `{items:[{productId,quantity}],reason,refundMethod}` | `201` refund |
| POST | `/api/sellers/my-stores/:storeId/pos/orders/:orderId/void` | own | `{reason}` | `200` order with `isVoided=true` |
| GET | `/api/sellers/my-stores/:storeId/pos/refunds` | own | — | `200` latest 50 refunds |
| GET | `/api/sellers/my-stores/:storeId/pos/reports` | own | query `startDate?,endDate?` | `200` sales/cash summary |
| GET | `/api/sellers/my-stores/:storeId/pos/khqr/settings` | own | — | `200 {bakongAccountId,merchantName,city}` |
| PUT | `/api/sellers/my-stores/:storeId/pos/khqr/settings` | own | `{bakongAccountId,merchantName,city?}` | `200` settings |
| POST | `/api/sellers/my-stores/:storeId/pos/khqr/generate` | own | `{amount,items?,customerName?,customerPhone?}` | `200 {mode:'BAKONG'\|'PAYWAY',tranId,amount,currency,qrString,qrImage,expiresAt,storeId,storeName,payTo?,merchantName?}` | `400 INVALID_AMOUNT`, `409 KHQR_NOT_SET_UP` |
| GET | `/api/sellers/my-stores/:storeId/pos/khqr/check/:tranId` | own | — | `200 {status:'PENDING'\|'PAID'\|'EXPIRED'}` |
| POST | `/api/sellers/my-stores/:storeId/pos/khqr/simulate/:tranId` | dev only | — | `200 {status:'PAID'}` |

POS rules: opening a shift when one is already open for that register is `400 SHIFT_ALREADY_OPEN`. Closing computes `expectedCash = startingCash + cashSales + cashIn − cashOut − refundsTotal` (an `ADJUSTMENT` rewrites `expectedCash` directly), and `variance = actualCash − expectedCash`. POS sales are stored with `channel=POS` and an order number beginning `KC-POS-`, so they never collide with marketplace numbers. They decrement stock through the same `catalog` path as marketplace orders but are excluded from settlement (BR-22).

### 20.11 Support cases

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/sellers/my-stores/:storeId/support-cases` | own | query `status?,page,limit` | `200` cases |
| POST | `/api/sellers/my-stores/:storeId/support-cases` | own | `{subject,category,description,priority,orderId?}` | `201` case |
| POST | `/api/sellers/my-stores/:storeId/support-cases/:caseId/reply` | own | `{message}` | `201` case with the new message |

New for admin/buyer (feature 67): `GET /api/admin/support-cases`, `PATCH /api/admin/support-cases/:id` with `{status,resolution?}`, and buyer-side `POST /api/support-cases`.

### 20.12 Payouts

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/payouts/settings` | A | — | `200` platform settings view |
| GET | `/api/payouts/my-stores/:storeId` | own | — | `200 {available,onHold,grossSales,commission,lines[]}` |
| PUT | `/api/payouts/my-stores/:storeId/account` | own | `{method,bankName?,accountName,accountNumber,phone?,khqrImage?}` | `200` masked account |
| GET | `/api/payouts/:payoutId` | own/AD | — | `200` payout |
| GET | `/api/payouts/admin/balances` | AD | query `page,limit` | `200` per-store balances |
| PUT | `/api/payouts/admin/settings` | AD | `{commissionRate?,payoutSchedule?,payoutWeekday?,holdDays?,minimumPayout?}` | `200` settings |
| GET | `/api/payouts/admin/accounts` | AD | query `status?,page,limit` | `200` accounts |
| PATCH | `/api/payouts/admin/accounts/:accountId` | AD | `{status:'VERIFIED'\|'REJECTED',reason?}` | `200` account |
| GET | `/api/payouts/admin/payouts` | AD | query `status?,storeId?,page,limit` | `200` payouts |
| POST | `/api/payouts/admin/payouts` | AD | `{storeId,paid?:{reference?,proofUrl,note?}}` | `201` payout |
| POST | `/api/payouts/admin/payouts/run-due` | AD | `{dryRun?}` | `200 {created[],skipped[]}` |
| POST | `/api/payouts/admin/payouts/:payoutId/paid` | AD | `{reference?,proofUrl,note?}` | `200` payout |
| POST | `/api/payouts/admin/payouts/:payoutId/cancel` | AD | `{reason}` (≥3 chars) | `200` payout |

`proofUrl` accepts an image or PDF data URL up to 5 MB. `accountNumber` is masked unless the response is the owner's own full view.

### 20.13 Admin

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/admin/overview` | AD | — | `200 {users,sellers,orders,revenue,pendingApprovals,recentOrders[]}` |
| GET | `/api/admin/users` | AD | query `search,role?,status?,page,limit` | `200` users |
| PATCH | `/api/admin/users/:userId/status` | AD | `{status:'ACTIVE'\|'SUSPENDED',reason?}` | `200 {user}` |
| GET | `/api/admin/sellers` | AD | query `status?,plan?,page,limit` | `200` sellers with metrics |
| GET | `/api/admin/subscription-payments` | AD | query `status?,page,limit` | `200` subscription payments |
| GET | `/api/admin/orders` | AD | query `status?,storeId?,buyerId?,from?,to?,page,limit` | `200` orders |
| GET | `/api/admin/products` | AD | query `status?,reported?,page,limit` | `200` products |
| POST | `/api/admin/products/:id/unpublish` | AD | `{reason}` | `200` product |
| GET | `/api/admin/settings` | AD | — | `200` settings |
| PUT | `/api/admin/settings` | AD | same body as `/api/payouts/admin/settings` plus `planPrices?` | `200` settings |
| GET | `/api/admin/reports` | AD | query `type=sales\|sellers\|products\|growth,from,to,format=json\|csv` | `200` report or `202 {jobId}` |

Suspending a user bumps `token_version` and revokes refresh tokens immediately (BR-53).

**Parity note:** the legacy API currently exposes only `GET /overview`, `GET /sellers`, `GET /subscription-payments` and `PATCH /users/:userId/status`. Every other row above is a **new** endpoint required by the admin screens in §2.5 and features 60–70. Build them to this contract, but do not label them as parity or expect legacy response fixtures for them.

### 20.14 Share and system

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/share/product/:id` | — | — | `200` HTML Open Graph preview page (or `404` HTML fallback for missing/archived); `Cache-Control: 300s`, `X-Robots-Tag: noindex` |
| GET | `/api/share/store/:idOrSlug` | — | query `category?,sub?` | `200` HTML Open Graph preview page (or `404` HTML fallback); same headers |
| GET | `/` | — | — | `200 {name,status}` |
| GET | `/health` | — | — | `200 {status:'ok'}` (no database check) |
| GET | `/ready` | — | — | `200` if the database is reachable, `503` otherwise |
| GET | `/api-docs` | — | — | Swagger UI, non-production only |
| GET | `/api-docs.json` | — | — | OpenAPI document, non-production only |

### 20.15 Gateway routing summary

Route by longest prefix first. `/api/auth` and `/auth` both go to `auth-service`; `/api/products` and `/api/categories` to `catalog-service`; `/api/cart` to `cart-service`; `/api/orders` to `order-service`; `/api/payments` and `/api/subscriptions` to `payment-service`; `/api/payouts` to `payout-service`; `/api/promotions` to `promotion-service`; `/api/reviews` to `review-service`; `/api/sellers`, `/api/store-categories`, `/api/store-collections`, `/api/warehouses` to `store-service` (sub-paths `/orders`, `/reviews`, `/pos`, `/support-cases`, `/finance`, `/analytics` are rewritten to their owning service); `/api/admin` to `admin-service`; `/api/share` to `share-service`; `/api/addresses`, `/api/wishlist` to `auth-service`; `/api/notifications` to `notification-service`; `/api/media` to `media-service`; `/api/support-cases` to `support-service`; `/api/seller` to `analytics-service`.

Critically, `GET /api/sellers/my-stores/{id}/orders` must be rewritten by the gateway to `order-service`, not handled by `store-service`. Define these rewrites explicitly in the gateway configuration and cover each with a contract test.

### 20.16 Endpoints for gap-filling features (24, 36, 37, 41, 43, 54, 64, 74, 75)

These endpoints do not exist in the legacy backend. They are the minimum additions required by §9.7 and must be built exactly as specified so the frontend work is predictable.

**Buyer profile and address book** (`auth-service`)

| Method | Path | Auth | Request | Success | Errors |
|---|---|---|---|---|---|
| PATCH | `/api/auth/me` | A | `{name?,phone?,locale?,avatarMediaId?}` | `200 {user}` | `422` |
| GET | `/api/addresses` | A | — | `200 {addresses[]}` (default first) | — |
| POST | `/api/addresses` | A | `{label,fullName,phone,province,city,address,note?,isDefault?}` | `201` address | `422`, `409 ADDRESS_LIMIT` (max 20) |
| PATCH | `/api/addresses/:id` | own | any create field | `200` address | `404`, `422` |
| DELETE | `/api/addresses/:id` | own | — | `204` | `404` |
| POST | `/api/addresses/:id/default` | own | — | `200` address, previous default cleared | `404` |

Email changes are **not** accepted here; they require `POST /api/auth/change-email` plus re-verification and are out of scope for v1.

**Wishlist** (`auth-service`)

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/wishlist` (alias `/api/v1/users/me/wishlist`) | A | — | `200 {items:[product summary]}` |
| POST | `/api/wishlist` | A | `{productId}` | `201 {added:true}` (idempotent) |
| DELETE | `/api/wishlist/:productId` | A | — | `204` (idempotent) |
| POST | `/api/wishlist/merge` | A | `{productIds:string[]}` (≤200) | `200 {merged:number}` |

The product summary uses the §19.6 list-item shape. Unknown or archived products are skipped silently on merge.

**Subscription plans** (`payment-service`)

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/subscriptions/plans` | — | — | `200 {plans:[{code,label,price,periodDays,features[]}]}` |

Returns exactly `STANDARD` (Growth, 12.00, 30) and `PREMIUM` (Professional, 29.00, 30). `STARTER` is represented as `price: 0` and is not purchasable.

**Seller dashboard composition** (`analytics-service`, feature 43)

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/seller/dashboard` | S | — | `200 {salesToday,sales30d,ordersByStatus,lowStock[],recentOrders[],balance}` |

Cached 30 s per store. Every nested field is owned by another service; the endpoint composes them with per-call timeouts and returns partial data with an `degraded: []` list rather than failing the whole page.

**Media** (`media-service`)

| Method | Path | Auth | Request | Success | Errors |
|---|---|---|---|---|---|
| POST | `/api/media/presign` | A | `{filename,contentType,byteSize,kind:'IMAGE'\|'DOCUMENT'}` | `200 {mediaId,uploadUrl,headers,expiresAt}` | `413 FILE_TOO_LARGE`, `415 UNSUPPORTED_MEDIA_TYPE` |
| POST | `/api/media/:id/complete` | own | — | `200 {media}` | `404`, `409 UPLOAD_NOT_FOUND` |
| GET | `/api/media/:id` | — | — | `200 {media}` | `404` |
| DELETE | `/api/media/:id` | own | — | `204` | `404`, `409 MEDIA_IN_USE` |

`media` JSON: `{id,kind,status,contentType,byteSize,width,height,url,variants:{thumb,card,full}}`. A product may reference a media id only after `status=READY`.

**Admin categories** (`catalog-service`)

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/admin/categories` | AD | — | `200` full tree including inactive |
| POST | `/api/admin/categories` | AD | `{name,slug?,parentId?,sortOrder?,active?}` | `201` category |
| PATCH | `/api/admin/categories/:id` | AD | `{name?,sortOrder?,active?}` | `200` category |
| DELETE | `/api/admin/categories/:id` | AD | — | `200 {deactivated:true}` (never a hard delete) |

A category with products cannot be deleted; `DELETE` deactivates it and its children. Slugs are immutable after creation.

**Notifications** (`notification-service`)

| Method | Path | Auth | Request | Success |
|---|---|---|---|---|
| GET | `/api/notifications` | A | query `page,limit,unreadOnly` | `200 {notifications[],unreadCount,total,page,limit,totalPages}` |
| PATCH | `/api/notifications/:id/read` | own | — | `200 {read:true}` (idempotent) |
| POST | `/api/notifications/read-all` | A | — | `200 {updated:number}` |
| GET | `/api/notifications/stream` | A | — | `200 text/event-stream` (SSE; heartbeat every 25 s) |

Notification JSON: `{id,type,title,body,data,readAt,createdAt}`. `type` values are the event names in Appendix A, e.g. `order.placed.v1`.

### 20.17 Internal service endpoints (never public)

These are service-to-service contracts. The gateway must reject any external request whose path starts with `/internal`. Callers authenticate with mTLS or a short-lived signed service token; every endpoint is idempotent and has a 2 s timeout.

| Method | Path | Caller | Request | Response |
|---|---|---|---|---|
| GET | `/internal/users/{id}` | any | — | `{id,name,email,phone,role,status}` |
| POST | `/internal/users/batch` | store, order, payout | `{ids[]}` (≤100) | `{users[]}` |
| GET | `/internal/stores/{id}` | catalog, order, review | — | `{id,name,slug,ownerId,logoUrl,verified}` |
| GET | `/internal/stores/by-owner/{userId}` | auth, payout | — | `{stores[]}` |
| POST | `/internal/products/batch` | cart, order | `{ids[]}` (≤100) | `{products[]}` with `id,name,slug,price,image,stock,status,sellerId,sellerName,storeName` |
| POST | `/internal/stock/reserve` | order | `{orderId,lines[{productId,quantity}]}` | `200 {lines[{productId,name,price,quantity,subtotal,sellerId,sellerUserId,sellerName,storeName}]}`; `409 INSUFFICIENT_STOCK` with `details` |
| POST | `/internal/stock/release` | order | `{orderId,lines[]}` | `200 {released:true}` (idempotent per `orderId`) |
| GET | `/internal/orders/open-for-product/{productId}` | catalog | — | `{open:boolean,count}` |
| GET | `/internal/carts/{userId}` | order | — | cart payload (§19.6) |
| DELETE | `/internal/carts/{userId}` | order | — | `204`, idempotent |
| GET | `/internal/media/{id}` | catalog, store | — | `{id,url,variants,status}` |

**Reservation semantics.** `POST /internal/stock/reserve` decrements every line in **one catalog transaction**: all succeed or none do. It is keyed by `orderId`, so a retry returns the original result instead of decrementing twice. If `order-service` later fails to persist the order, it calls `/internal/stock/release` with the same `orderId`; release is idempotent and only restores stock once.

**Public error parity.** Internal 409 `INSUFFICIENT_STOCK` is surfaced to the buyer as 409 with `details: {available, requested}`. Internal failures never leak service names or stack traces.

## 21. DDL addendum

§6.2 defines the core tables. This section adds the tables it omits, and corrects two constraints that cannot be expressed as written. Apply everything here **in addition to** §6.2; the two together are the complete schema.

### 21.1 Corrections to §6.2

**Payout double-payment guard.** The partial index in §6.2 is invalid PostgreSQL. Replace it with a status column on the line:

```sql
ALTER TABLE payout_lines
    ADD COLUMN status VARCHAR(10) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE','RELEASED'));

CREATE UNIQUE INDEX ux_payout_line_active_order
    ON payout_lines (order_id) WHERE status = 'ACTIVE';
```

Cancelling a payout sets its lines to `RELEASED` in the same transaction that sets the payout to `CANCELLED`.

**Stock can never go negative.** Add the check if the table was created without it:

```sql
ALTER TABLE products
    ADD CONSTRAINT ck_products_stock_non_negative CHECK (stock >= 0),
    ADD CONSTRAINT ck_products_price_positive CHECK (price > 0),
    ADD CONSTRAINT ck_products_sold_non_negative CHECK (sold_count >= 0);
```

**Cart lines carry no price.** §6.2 already omits it; do not add one. If a `unit_price` column exists in an early draft, drop it. Prices are joined from `products` at read time (BR-02).

**Order number uniqueness across channels.** `orders.order_number` and `pos_orders.order_number` are separate tables but share the `KC-` namespace prefix family, so both must be unique and generated from the same sequence-backed generator to avoid collision. Marketplace numbers use `KC-YYMMDD-XXXXXX`; POS numbers use `KC-POS-...` (BR-07).

**Support cases gain buyer/admin scope and a resolution.** Apply to the §6.2 table:

```sql
ALTER TABLE support_cases
    ADD COLUMN buyer_user_id UUID,
    ADD COLUMN order_id UUID,
    ADD COLUMN resolution TEXT,
    ADD COLUMN resolved_at TIMESTAMPTZ,
    ADD COLUMN resolved_by UUID;
CREATE INDEX ix_support_cases_store ON support_cases (store_id, status, created_at DESC);
CREATE INDEX ix_support_cases_buyer ON support_cases (buyer_user_id, created_at DESC);
```

### 21.2 Shared tables (create in every service schema)

```sql
CREATE TABLE outbox_events (
    id              UUID PRIMARY KEY,
    aggregate_type  VARCHAR(80)  NOT NULL,
    aggregate_id    UUID         NOT NULL,
    event_type      VARCHAR(120) NOT NULL,
    event_version   INT          NOT NULL DEFAULT 1,
    payload         JSONB        NOT NULL,
    headers         JSONB        NOT NULL DEFAULT '{}',
    occurred_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at    TIMESTAMPTZ,
    attempts        INT          NOT NULL DEFAULT 0,
    last_error      TEXT
);
CREATE INDEX ix_outbox_unpublished ON outbox_events (occurred_at)
    WHERE published_at IS NULL;

CREATE TABLE idempotency_keys (
    key             VARCHAR(120) PRIMARY KEY,
    user_id         UUID,
    endpoint        VARCHAR(200) NOT NULL,
    request_hash    CHAR(64)     NOT NULL,
    response_status INT,
    response_body   JSONB,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ  NOT NULL
);
CREATE INDEX ix_idempotency_expiry ON idempotency_keys (expires_at);
```

Every state-changing handler that can be retried writes to `outbox_events` in the **same transaction** as its domain change. The relay (`@Scheduled` every 500 ms or `pg_notify`) publishes with publisher confirms and sets `published_at`. Consumers de-duplicate on `(consumer_group, event_id)` in their own `processed_events` table.

### 21.3 media-service

```sql
CREATE TABLE media_assets (
    id                UUID PRIMARY KEY,
    legacy_id         VARCHAR(24) UNIQUE,
    owner_user_id     UUID         NOT NULL,
    store_id          UUID,
    kind              VARCHAR(20)  NOT NULL DEFAULT 'IMAGE'
        CHECK (kind IN ('IMAGE','DOCUMENT')),
    status            VARCHAR(20)  NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','READY','FAILED','DELETED')),
    original_filename VARCHAR(255),
    content_type      VARCHAR(100) NOT NULL,
    byte_size         BIGINT       NOT NULL CHECK (byte_size > 0),
    checksum_sha256   CHAR(64)     NOT NULL,
    storage_key       TEXT         NOT NULL UNIQUE,
    cdn_url           TEXT,
    width             INT,
    height            INT,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at        TIMESTAMPTZ
);
CREATE INDEX ix_media_owner ON media_assets (owner_user_id, created_at DESC);

CREATE TABLE media_variants (
    id          UUID PRIMARY KEY,
    media_id    UUID NOT NULL REFERENCES media_assets(id) ON DELETE CASCADE,
    name        VARCHAR(20) NOT NULL CHECK (name IN ('thumb','card','full')),
    storage_key TEXT        NOT NULL,
    cdn_url     TEXT        NOT NULL,
    width       INT, height INT, byte_size BIGINT,
    UNIQUE (media_id, name)
);

CREATE TABLE upload_sessions (
    id            UUID PRIMARY KEY,
    media_id      UUID NOT NULL REFERENCES media_assets(id) ON DELETE CASCADE,
    presigned_url TEXT NOT NULL,
    expires_at    TIMESTAMPTZ NOT NULL,
    completed_at  TIMESTAMPTZ
);
```

Limits: images ≤ 5 MB, types `image/jpeg`, `image/png`, `image/webp`; documents (payout proof) ≤ 5 MB, additionally `application/pdf`. SVG is rejected.

### 21.4 POS tables

```sql
CREATE TABLE pos_orders (
    id              UUID PRIMARY KEY,
    order_number    VARCHAR(40) NOT NULL UNIQUE,
    store_id        UUID        NOT NULL,
    seller_user_id  UUID        NOT NULL,
    register_id     UUID        NOT NULL,
    shift_id        UUID        NOT NULL,
    cashier_id      UUID        NOT NULL,
    cashier_name    VARCHAR(160) NOT NULL,
    payment_method  VARCHAR(20) NOT NULL CHECK (payment_method IN ('POS_CASH','POS_KHQR')),
    subtotal        NUMERIC(14,2) NOT NULL,
    discount_amount NUMERIC(14,2) NOT NULL DEFAULT 0,
    total_amount    NUMERIC(14,2) NOT NULL,
    cash_received   NUMERIC(14,2),
    change_due      NUMERIC(14,2),
    khqr_tran_id    VARCHAR(64),
    note            VARCHAR(500),
    is_voided       BOOLEAN     NOT NULL DEFAULT FALSE,
    void_reason     VARCHAR(500),
    voided_at       TIMESTAMPTZ,
    voided_by       UUID,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_pos_orders_shift ON pos_orders (shift_id, created_at DESC);
CREATE INDEX ix_pos_orders_store ON pos_orders (store_id, created_at DESC);

CREATE TABLE pos_order_lines (
    id           UUID PRIMARY KEY,
    order_id     UUID NOT NULL REFERENCES pos_orders(id) ON DELETE CASCADE,
    product_id   UUID NOT NULL,
    product_name VARCHAR(200) NOT NULL,
    quantity     INT NOT NULL CHECK (quantity > 0),
    unit_price   NUMERIC(14,2) NOT NULL,
    line_total   NUMERIC(14,2) NOT NULL
);

CREATE TABLE pos_cash_movements (
    id          UUID PRIMARY KEY,
    shift_id    UUID NOT NULL REFERENCES pos_shifts(id) ON DELETE CASCADE,
    type        VARCHAR(12) NOT NULL CHECK (type IN ('IN','OUT','ADJUSTMENT')),
    amount      NUMERIC(14,2) NOT NULL CHECK (amount > 0),
    reason      VARCHAR(300) NOT NULL,
    created_by  UUID NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE pos_refunds (
    id            UUID PRIMARY KEY,
    order_id      UUID NOT NULL REFERENCES pos_orders(id),
    store_id      UUID NOT NULL,
    shift_id      UUID NOT NULL,
    amount        NUMERIC(14,2) NOT NULL CHECK (amount > 0),
    reason        VARCHAR(500) NOT NULL,
    refund_method VARCHAR(20) NOT NULL CHECK (refund_method IN ('CASH','KHQR','STORE_CREDIT')),
    status        VARCHAR(20) NOT NULL DEFAULT 'COMPLETED'
        CHECK (status IN ('COMPLETED','REJECTED')),
    created_by    UUID NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_pos_refund_completed ON pos_refunds (order_id)
    WHERE status = 'COMPLETED';

CREATE TABLE pos_refund_lines (
    id         UUID PRIMARY KEY,
    refund_id  UUID NOT NULL REFERENCES pos_refunds(id) ON DELETE CASCADE,
    product_id UUID NOT NULL,
    quantity   INT NOT NULL CHECK (quantity > 0),
    line_total NUMERIC(14,2) NOT NULL
);
```

A void cancels an unpaid or same-shift cash sale and restores stock; a refund requires the sale to exist and returns the selected lines. Both are idempotent by `order_id` for voids and by the partial unique index for refunds.

### 21.5 admin-service

```sql
CREATE TABLE admin_audit_log (
    id            UUID PRIMARY KEY,
    actor_user_id UUID NOT NULL,
    actor_email   VARCHAR(255) NOT NULL,
    action        VARCHAR(80) NOT NULL,
    entity_type   VARCHAR(60) NOT NULL,
    entity_id     VARCHAR(64),
    before        JSONB,
    after         JSONB,
    reason        VARCHAR(500),
    ip            INET,
    user_agent    TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_entity ON admin_audit_log (entity_type, entity_id, created_at DESC);
CREATE INDEX ix_audit_actor ON admin_audit_log (actor_user_id, created_at DESC);
```

Every admin mutation in §20.13, plus payout settings, seller approval and slide review, writes one row. The endpoint that performs the change returns before the audit insert only if both are in the same transaction — they must be.

### 21.6 analytics-service

```sql
CREATE TABLE dim_store (
    store_id     UUID PRIMARY KEY,
    store_name   VARCHAR(160) NOT NULL,
    owner_id     UUID NOT NULL,
    plan         VARCHAR(20) NOT NULL,
    province     VARCHAR(80),
    created_at   TIMESTAMPTZ NOT NULL,
    verified_at  TIMESTAMPTZ
);

CREATE TABLE dim_product (
    product_id   UUID PRIMARY KEY,
    store_id     UUID NOT NULL,
    name         VARCHAR(200) NOT NULL,
    category     VARCHAR(80) NOT NULL,
    status       VARCHAR(20) NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL
);

CREATE TABLE fact_sales (
    id            UUID PRIMARY KEY,
    order_id      UUID NOT NULL,
    order_line_id UUID NOT NULL UNIQUE,
    order_number  VARCHAR(20) NOT NULL,
    store_id      UUID NOT NULL,
    product_id    UUID NOT NULL,
    buyer_id      UUID,
    channel       VARCHAR(20) NOT NULL,
    payment_method VARCHAR(20) NOT NULL,
    status        VARCHAR(20) NOT NULL,
    quantity      INT NOT NULL,
    gross         NUMERIC(14,2) NOT NULL,
    refunded      NUMERIC(14,2) NOT NULL DEFAULT 0,
    commission    NUMERIC(14,2) NOT NULL DEFAULT 0,
    net           NUMERIC(14,2) NOT NULL,
    ordered_at    TIMESTAMPTZ NOT NULL,
    delivered_at  TIMESTAMPTZ
);
CREATE INDEX ix_fact_sales_store_time ON fact_sales (store_id, ordered_at DESC);
CREATE INDEX ix_fact_sales_product_time ON fact_sales (product_id, ordered_at DESC);

CREATE TABLE daily_rollups (
    store_id  UUID NOT NULL,
    day       DATE NOT NULL,
    orders    INT NOT NULL DEFAULT 0,
    units     INT NOT NULL DEFAULT 0,
    gross     NUMERIC(14,2) NOT NULL DEFAULT 0,
    refunded  NUMERIC(14,2) NOT NULL DEFAULT 0,
    net       NUMERIC(14,2) NOT NULL DEFAULT 0,
    PRIMARY KEY (store_id, day)
);

CREATE TABLE report_jobs (
    id           UUID PRIMARY KEY,
    type         VARCHAR(30) NOT NULL CHECK (type IN ('SALES','SELLERS','PRODUCTS','GROWTH')),
    params       JSONB NOT NULL DEFAULT '{}',
    status       VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','RUNNING','DONE','FAILED')),
    file_url     TEXT,
    error        TEXT,
    requested_by UUID NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ
);
CREATE INDEX ix_report_jobs_requester ON report_jobs (requested_by, created_at DESC);
```

`fact_sales` is append-only and idempotent on `order_line_id`. Status changes update the row's `status`, `refunded` and `delivered_at`; they never insert a second row. Rollups are rebuilt for the affected day after each batch, so a late refund corrects history.

### 21.7 notification-service

```sql
CREATE TABLE email_templates (
    code        VARCHAR(80) NOT NULL,
    locale      VARCHAR(10) NOT NULL DEFAULT 'en',
    subject     VARCHAR(255) NOT NULL,
    body_html   TEXT NOT NULL,
    body_text   TEXT,
    version     INT NOT NULL DEFAULT 1,
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    updated_by  UUID,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (code, locale)
);
```

Required template codes: `verify-email`, `password-reset`, `order-placed`, `order-confirmed`, `order-shipped`, `order-delivered`, `order-cancelled`, `review-reply`, `seller-welcome`, `seller-approved`, `seller-rejected`, `payout-paid`, `subscription-activated`, `support-reply`. `email_logs.template_code` references this table logically; **do not** add a foreign key, because logs outlive template edits.

### 21.8 store-service additions

```sql
CREATE TABLE store_hours (
    store_id UUID NOT NULL,
    weekday  SMALLINT NOT NULL CHECK (weekday BETWEEN 0 AND 6),
    opens    TIME,
    closes   TIME,
    closed   BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (store_id, weekday)
);

CREATE TABLE store_followers (
    store_id   UUID NOT NULL,
    buyer_id   UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (store_id, buyer_id)
);
```

`store_followers` backs feature 22's follow button; if the legacy UI has no follow button, leave it unused rather than inventing UI.

**Store discounts** (owned by `promotion-service`, managed through the seller-scoped routes):

```sql
CREATE TABLE discounts (
    id              UUID PRIMARY KEY,
    legacy_id       VARCHAR(24) UNIQUE,
    store_id        UUID NOT NULL,
    seller_user_id  UUID NOT NULL,
    name            VARCHAR(120) NOT NULL,
    code            VARCHAR(40),
    type            VARCHAR(12) NOT NULL DEFAULT 'PERCENTAGE'
        CHECK (type IN ('PERCENTAGE','FIXED')),
    value           NUMERIC(14,2) NOT NULL CHECK (value >= 0),
    applies_to      VARCHAR(20) NOT NULL DEFAULT 'ALL_PRODUCTS'
        CHECK (applies_to IN ('ALL_PRODUCTS','SPECIFIC_PRODUCTS')),
    product_ids     UUID[] NOT NULL DEFAULT '{}',
    start_date      TIMESTAMPTZ NOT NULL,
    end_date        TIMESTAMPTZ NOT NULL,
    status          VARCHAR(12) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('DRAFT','ACTIVE','SCHEDULED','EXPIRED')),
    usage_count     INT NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (end_date > start_date)
);
CREATE INDEX ix_discounts_store ON discounts (store_id, created_at DESC);
CREATE UNIQUE INDEX ux_discounts_code ON discounts (store_id, upper(code))
    WHERE code IS NOT NULL;
```

### 21.9 Deliberately not carried over

| Legacy artefact | Decision |
|---|---|
| `inventory_reservations` + lines (§6.2) | Optional. v1 uses parity stock decrement (BR-08). Create the tables only if implementing reservation expiry. |
| `orders.order_sagas` (§6.2) | Optional. v1 compensates with the idempotent `/internal/stock/reserve` and `/internal/stock/release` calls keyed by `orderId` (§20.17); a saga row is only needed for richer multi-step compensation and replay. |
| `discounts` collection | Keep the table (§21.8): sellers manage codes through `/api/sellers/my-stores/:storeId/promotions`. The cart and checkout do **not** redeem them in v1, so `usage_count` never increments. Do not build a pricing engine for them without a new BR. |
| `ABA_DEMO`, `STRIPE_SANDBOX` | Keep the enum values for historical orders; do not expose them at checkout. |
| Base64 image columns | Migrate bytes to media-service, then drop. The API must never return base64 again. |

## 22. Build order, acceptance tests and seed data

### 22.1 Build phases

Build strictly in order. Each phase ends with a running service, a migrated schema and its acceptance tests green. Do not start a phase whose dependency is red.

| Phase | Deliverable | Depends on | Exit criteria |
|---|---|---|---|
| P0 | Parent POM, `platform/bom`, `docker-compose.yml`, Postgres roles/schemas, RabbitMQ, Redis, MinIO, Eureka, Config Server, Gateway skeleton, CI pipeline | — | `docker compose up` starts every infrastructure container; `mvn -q verify` passes on the empty modules; health endpoints green |
| P1 | `auth-service` | P0 | Register, login, refresh, logout, verify, reset, change password, `/me`, profile patch, addresses, wishlist pass AUTH-1…AUTH-12; JWT validates at the gateway |
| P2 | `catalog-service` read side + `categories` seed | P1 | List, search, filter, sort, detail, image proxy pass CAT-1…CAT-10 with the seed catalogue |
| P3 | `store-service` read side (store directory/detail) | P1 | Store list and detail pass STORE-1…STORE-4 |
| P4 | `cart-service` | P2, P3 | Add/update/remove/clear and totals pass CART-1…CART-8 |
| P5 | `order-service` | P4 | Checkout, stock, lifecycle, lists pass ORD-1…ORD-14 |
| P6 | `payment-service` PayWay + subscriptions | P5 | Checkout, callback idempotency, plan activation, `/subscriptions/plans` pass PAY-1…PAY-10 |
| P7 | `store-service` write side + `media-service` | P3 | Product CRUD, profile, categories, collections, warehouses, uploads pass STORE-5…STORE-16 and MEDIA-1…MEDIA-5 |
| P8 | `review-service` | P5, P7 | Eligibility, uniqueness, aggregates, reply/flag pass REV-1…REV-8 |
| P9 | `payout-service` | P5, P7 | Commission, hold window, double-pay guard, run-due pass PAYOUT-1…PAYOUT-12 |
| P10 | `promotion-service` | P7, P9 | Slide pricing, review flow, live selection pass PROMO-1…PROMO-8 |
| P11 | `pos-service` | P7 | Register, shift, sale, refund, void, report pass POS-1…POS-12 |
| P12 | `support-service`, `notification-service`, `analytics-service`, `share-service`, `admin-service` | all | SUPPORT-1…4, NOTIF-1…4, ANA-1…6, ADMIN-1…8 green |
| P13 | Gateway rewrites, contract suite, cutover rehearsal | all | Full suite green; legacy URL parity report shows zero unexplained differences |

### 22.2 Acceptance tests

Each row is one automated test. "Given" describes the fixture; "then" is the observable assertion. These are the minimum; add more, never fewer.

**Auth (AUTH)**

| ID | Given | Then |
|---|---|---|
| AUTH-1 | new valid registration | `201 {message,email}`, **no session**; verifying the code then returns `{message,user,token,accessToken}` + cookies |
| AUTH-2 | duplicate email with different case | `409 EMAIL_IN_USE` |
| AUTH-3 | password missing a digit | `422`, field error on `password` |
| AUTH-4 | 5 wrong passwords, then a correct one | 5 wrong attempts return `401 INVALID_CREDENTIALS`; the next attempt (even with the correct password) returns `423 ACCOUNT_LOCKED` until the 15-minute lock expires |
| AUTH-5 | suspended user logs in | `403 ACCOUNT_INACTIVE` |
| AUTH-6 | `expectedRole=SELLER` on a buyer | `401 INVALID_CREDENTIALS` (role not disclosed) |
| AUTH-7 | valid refresh cookie | new access token, refresh rotated, old refresh rejected afterwards |
| AUTH-8 | reuse an already-rotated refresh | `401 INVALID_REFRESH_TOKEN`, whole family revoked |
| AUTH-9 | password changed | existing access token fails with `401 TOKEN_STALE` (token_version mismatch) |
| AUTH-10 | verify with wrong code 5 times | subsequent attempts return `400 INVALID_CODE`; correct code must be re-issued |
| AUTH-11 | forgot password for unknown email | still `202`, no email sent, no timing leak |
| AUTH-12 | seller registration | user `SELLER`, store created with `onboardingStatus=COMPLETED`, `subscriptionPlan=STARTER`, session started |

**Catalog (CAT)**

| ID | Given | Then |
|---|---|---|
| CAT-1 | 30 active products | default list returns 12, `total=30`, `totalPages=3` |
| CAT-2 | `limit=1000` | `422`, limit capped at 60 |
| CAT-3 | search `silk` with mixed case | matches name/description/category/sellerName, case-insensitive |
| CAT-4 | search `.*` | treated literally, no wildcard explosion, 200 |
| CAT-5 | `sort=price-low` | ascending by price |
| CAT-6 | `sort=popular` | descending by `soldCount` then rating |
| CAT-7 | `collection=under-5` with `priceMax=100` | effective max price is 5 |
| CAT-8 | detail by slug and by UUID | identical payload |
| CAT-9 | detail of a `DRAFT` product as anonymous | `404 PRODUCT_NOT_FOUND` |
| CAT-10 | list | no base64 in the response; `image` is a URL or `null` |

**Store (STORE)**

| ID | Given | Then |
|---|---|---|
| STORE-1 | public directory | every store with `onboardingStatus=COMPLETED`, paginated; unverified stores appear with `isVerified=false` |
| STORE-2 | store detail | public fields only, no payout or email |
| STORE-3 | create store as buyer with a plan in the body | role becomes `SELLER`, slug unique, cookies reissued, `pendingPlan` echoed and persisted plan still `STARTER` |
| STORE-4 | edit another seller's store | `404 STORE_NOT_FOUND` |
| STORE-5 | create product with `sellerId` in body | body field rejected/ignored, server sets the owner |
| STORE-6 | edit product owned by another | `404` |
| STORE-7 | archive product referenced by an open order | `409 PRODUCT_IN_OPEN_ORDERS` |
| STORE-8 | update profile with empty body | `422` |
| STORE-9 | set a second default warehouse | previous default cleared atomically |
| STORE-10 | reorder categories with an unknown id | `422` |
| STORE-11 | delete a category containing subcategories | subcategories removed, products unlinked not deleted |
| STORE-12 | collection with products from another store | `422` |
| STORE-13 | seller support case | `201`, case number generated |
| STORE-14 | reply to a closed case | `409 CASE_CLOSED` |
| STORE-15 | finance endpoint | `available`, `onHold`, `nextPayoutDate` match PAYOUT tests |
| STORE-16 | analytics with an unknown `period` | behaves as `all` (no crash); default is `30d` |

**Cart (CART)**

| ID | Given | Then |
|---|---|---|
| CART-1 | empty cart | subtotal 0, delivery 0, total 0, `itemCount` 0 |
| CART-2 | add qty 2 of a $20 product | subtotal 40, delivery 3.50, total 43.50 |
| CART-3 | subtotal exactly 50 | delivery 0 |
| CART-4 | add same product twice | one line, quantity summed |
| CART-5 | qty beyond stock | `409 INSUFFICIENT_STOCK` with `details` |
| CART-6 | product archived after being added | line dropped from response, no error |
| CART-7 | price changed after add | response uses the new price |
| CART-8 | remove last item | empty cart, `itemCount` 0 |

**Orders (ORD)**

| ID | Given | Then |
|---|---|---|
| ORD-1 | COD checkout from cart | `201`, `PENDING`/`PENDING`, cart cleared, stock decremented, `sold_count` incremented |
| ORD-2 | PayWay checkout | `201`, payment `PENDING` |
| ORD-3 | request with `totalAmount` in body | `422`, never silently ignored |
| ORD-4 | two buyers race for the last unit | exactly one `201`, the other `409 INSUFFICIENT_STOCK` |
| ORD-5 | duplicate product ids in `items` | merged before reservation |
| ORD-6 | one line out of stock | no order persisted, no stock left decremented |
| ORD-7 | seller confirms | `CONFIRMED`, history row appended |
| ORD-8 | buyer cancels after confirm | `409 ILLEGAL_TRANSITION` |
| ORD-9 | cancel from `PENDING` | stock restored once, `sold_count` decremented |
| ORD-10 | cancel twice | second call is a no-op/`409`, stock not double-restored |
| ORD-11 | other buyer reads the order | `404` |
| ORD-12 | seller with one line in the order reads it | `200` |
| ORD-13 | order number | matches `^KC-\d{6}-[0-9A-Z]{6}$` and is unique |
| ORD-14 | page 2 of buyer orders | correct slice, newest first |

**Payments (PAY)**

| ID | Given | Then |
|---|---|---|
| PAY-1 | checkout on an unpaid order | PayWay payload has USD, positive amount, unique `tranId` |
| PAY-2 | checkout on a paid order | `409 ORDER_NOT_PAYABLE` |
| PAY-3 | valid signed callback | order `PAID`, event published once |
| PAY-4 | same callback replay | `200`, no second transition, no duplicate event |
| PAY-5 | callback with bad signature | `400 SIGNATURE_INVALID`, order untouched |
| PAY-6 | callback for unknown `tran_id` | `404`, no side effect |
| PAY-7 | subscription checkout | `STANDARD` is $12, `PREMIUM` $29, 30 days |
| PAY-8 | subscription paid | store plan and `planExpiresAt` set |
| PAY-9 | store expires | reads as `STARTER` without a scheduler |
| PAY-10 | renew before expiry | new expiry = old expiry + 30 days |

**Reviews (REV)**

| ID | Given | Then |
|---|---|---|
| REV-1 | delivered order | `201`, `verifiedPurchase=true`, `APPROVED` |
| REV-2 | same buyer/order/product again | `409 ALREADY_REVIEWED` |
| REV-3 | undelivered order | `409 ORDER_NOT_DELIVERED` |
| REV-4 | product not in the order | `404 ORDER_ITEM_NOT_FOUND` |
| REV-5 | another buyer's order | `404 ORDER_NOT_FOUND` |
| REV-6 | `verifiedPurchase` in body | `422` (strict schema) |
| REV-7 | 7 images | `422` |
| REV-8 | new review | product rating and count recomputed, average 1 decimal |

**Payouts (PAYOUT)**

| ID | Given | Then |
|---|---|---|
| PAYOUT-1 | 3% commission, $100 delivered online order | commission 3.00, net 97.00 |
| PAYOUT-2 | COD order | net `-3.00`, reduces the balance |
| PAYOUT-3 | delivered 1 day ago, hold 7 | in `onHold`, not `available` |
| PAYOUT-4 | delivered 8 days ago | in `available` |
| PAYOUT-5 | partially refunded order | gross reduced by the store's prorated share |
| PAYOUT-6 | fully refunded order | excluded |
| PAYOUT-7 | POS order | excluded |
| PAYOUT-8 | create payout, then create again for the same order | second line blocked by the unique index |
| PAYOUT-9 | cancel payout | lines released, balance restored |
| PAYOUT-10 | mark paid | status `PAID`, `paidAt` set, account snapshot unchanged afterwards |
| PAYOUT-11 | account number in a list response | masked `•••• 1234` |
| PAYOUT-12 | run-due on a Friday with balances | creates payouts only above `minimumPayout` |

**Promotions (PROMO)**

| ID | Given | Then |
|---|---|---|
| PROMO-1 | 10 days, free, 7 free days, rate 3 | total 9.00 |
| PROMO-2 | 5 days, free, 7 free days | total 0.00, treated as paid/free |
| PROMO-3 | not free, 10 days | total 30.00 |
| PROMO-4 | seller edits an approved slide | `400 CANNOT_EDIT` |
| PROMO-5 | admin rejects without reason | `422` |
| PROMO-6 | `targetUrl=https://evil.example` | `422` |
| PROMO-7 | active endpoint | only live, approved, paid-or-house slides, ordered by `sortOrder` |
| PROMO-8 | BRAND_ADS with nothing live | falls back to the default slides |
| PROMO-9 | seller creates a discount with only `name` and dates | defaults `PERCENTAGE`, `value=10`, `ALL_PRODUCTS`, `endDate=start+7d` |
| PROMO-10 | stored discount is `ACTIVE` but `endDate` passed | read returns `EXPIRED` |
| PROMO-11 | delete another seller's discount | `404 NOT_FOUND` |

**POS (POS)**

| ID | Given | Then |
|---|---|---|
| POS-1 | open shift twice | second `400 SHIFT_ALREADY_OPEN` |
| POS-2 | close shift | `expectedCash` and `variance` match the formula |
| POS-3 | cash sale | stock decremented, order in shift totals, excluded from settlement |
| POS-4 | KHQR sale before payment | sale `PENDING`, stock not decremented until paid |
| POS-5 | refund a sale twice | second blocked by the partial unique index |
| POS-6 | void a sale | stock restored, shift totals reduced |
| POS-7 | cash movement OUT | reduces `expectedCash` |
| POS-8 | sale with insufficient stock | `409`, shift unchanged |
| POS-9 | report for a range | matches the sum of included sales and refunds |
| POS-10 | register with duplicate number in a store | `409` |
| POS-11 | another seller's register | `404` |
| POS-12 | KHQR simulate in production profile | endpoint absent (`404`) |

**Support, notifications, analytics, admin, security**

| ID | Given | Then |
|---|---|---|
| SUPPORT-1 | buyer opens a case | `201`, visible to admin, not to other sellers |
| SUPPORT-2 | status `OPEN → RESOLVED` | allowed; `OPEN → WAITING_FOR_SELLER` allowed; reverse from `CLOSED` rejected |
| SUPPORT-3 | reply | message appended with author role |
| SUPPORT-4 | unknown case | `404` |
| NOTIF-1 | order placed | buyer gets one in-app notification |
| NOTIF-2 | same event delivered twice | one notification (consumer de-dup) |
| NOTIF-3 | mark read | `readAt` set, idempotent |
| NOTIF-4 | email failure | logged, retried, other notifications unaffected |
| ANA-1 | one paid order | `fact_sales` has one row per line |
| ANA-2 | status replay | no duplicate fact row |
| ANA-3 | refund | fact row updated, rollup rebuilt |
| ANA-4 | seller analytics | only that store's data |
| ANA-5 | admin overview | counts match the database |
| ANA-6 | report `from > to` | `422` |
| ADMIN-1 | suspend user | user cannot refresh, `token_version` bumped, audit row written |
| ADMIN-2 | approve seller | store verification updated, welcome email queued |
| ADMIN-3 | reject without reason | `422` |
| ADMIN-4 | unpublish product | product `ARCHIVED`, reason visible to seller |
| ADMIN-5 | change commission | new payouts use it, existing payouts unchanged |
| ADMIN-6 | non-admin hits admin route | `403` |
| ADMIN-7 | admin changes settings | audit row with before/after |
| SEC-1 | SQL-ish search input | stored safely, no error, no injection |
| SEC-2 | 61 requests/min on login | `429` from the gateway |
| SEC-3 | expired access token | `401`, refresh still works |
| SEC-4 | cross-tenant read on any service | `404` |

### 22.3 Seed data

Load through `db/seed/V1__seed.sql` or a `CommandLineRunner` gated to the `dev` profile. Idempotent: re-running must not duplicate.

**Accounts** (BCrypt cost 12)

| Email | Password | Role | Notes |
|---|---|---|---|
| `admin@khmercraft.dev` | `Admin#12345` | `ADMIN` | verified |
| `seller@khmercraft.dev` | `Seller#12345` | `SELLER` | owns Angkor Silk Studio |
| `seller2@khmercraft.dev` | `Seller#12345` | `SELLER` | owns Kampot Pottery |
| `buyer@khmercraft.dev` | `Buyer#12345` | `BUYER` | verified |

**Stores**

| Store | Slug | Plan | Theme | Location | Verification |
|---|---|---|---|---|---|
| Angkor Silk Studio | `angkor-silk-studio` | `PREMIUM` | `FOREST` | Siem Reap | `VERIFIED` |
| Kampot Pottery | `kampot-pottery` | `STARTER` | `CLAY` | Kampot | `VERIFIED` |

**Categories** (marketplace taxonomy)

`Handmade Crafts` → `Pottery`, `Weaving`, `Bamboo Products`
`Agro Products` → `Rice Products`, `Palm Sugar`, `Local Food`, `Dried Fruits`

**Products** (prices in USD; images use a placeholder URL)

| Name | Category | Price | Compare at | Stock | Sold | Store |
|---|---|---:|---:|---:|---:|---|
| Handwoven Silk Krama | Weaving | 42.00 | — | 8 | 31 | Angkor Silk |
| Lotus Silk Scarf | Weaving | 29.00 | 35.00 | 12 | 18 | Angkor Silk |
| Bamboo Storage Basket | Bamboo Products | 12.00 | — | 25 | 7 | Angkor Silk |
| Wood-Fired Stoneware Bowl | Pottery | 18.50 | — | 15 | 9 | Kampot Pottery |
| Kampot Palm Sugar (500 g) | Palm Sugar | 4.50 | — | 60 | 44 | Kampot Pottery |
| Jasmine Rice 5 kg | Rice Products | 9.75 | — | 40 | 22 | Kampot Pottery |

The seed must include at least one product under $5 so the `under-5` collection has a non-empty result in tests.

**Platform settings**

```json
{ "commissionRate": 3, "payoutSchedule": "WEEKLY", "payoutWeekday": 5,
  "holdDays": 7, "minimumPayout": 10 }
```

**Payout accounts:** one `VERIFIED` ABA account for Angkor Silk ending in `1234`, one `PENDING_VERIFICATION` for Kampot Pottery.

**Orders:** leave empty. Tests create their own orders; seeded orders would make stock assertions flaky.

### 22.4 Per-service completion checklist

A service is done when **all** of these are true. This is in addition to §17.

- [ ] Flyway migrations apply from an empty schema and are reversible in dev.
- [ ] Every §20 endpoint for the service exists, with both legacy and `/api/v1` paths where listed.
- [ ] Every BR that names the service has a test.
- [ ] Domain events are written through the outbox in the same transaction.
- [ ] Every consumer handler is idempotent.
- [ ] OpenAPI 3.1 document is generated and committed.
- [ ] Error responses match §19.6 for every documented failure.
- [ ] Ownership checks return 404, proven by a test.
- [ ] No base64, token, password hash or account number appears in logs.
- [ ] `docker compose up` + `mvn verify` green from a clean checkout.

## 23. Agent operating instructions

This section is for the implementing agent. It assumes the agent has this file and an empty repository, and nothing else.

### 23.1 Non-negotiable rules

1. **The document is the specification.** Do not browse the legacy repository to "check" behaviour. Everything needed is in §19–§23. If something is genuinely missing, follow §23.4.
2. **Path and field parity.** Legacy URLs in §20 must keep their exact paths, methods, status codes, JSON field names and error codes. `/api/v1` aliases are additive.
3. **No invented features.** Build only what §9 and §20 describe. If a screen needs data no endpoint returns, add a `TODO(decision)` — do not add an endpoint.
4. **Money is `BigDecimal`.** No `double`, no `float`, no `Math.round` equivalents on primitives. Round at the same boundaries as BR-01.
5. **Ownership is 404.** Never return 403 for another tenant's resource.
6. **Transactions are local.** One service, one database transaction. Cross-service consistency goes through the outbox and idempotent consumers.
7. **No base64 in responses.** Media is referenced by URL or id, never inlined.
8. **Secrets never in code or logs.** No tokens, password hashes, full account numbers or PII in log lines.
9. **Migrations are forward-only.** Flyway `V<n>__description.sql`; never edit an applied migration.
10. **Tests accompany code.** A phase is not complete until its §22.2 tests pass.

### 23.2 Working loop

For each endpoint in §20, in the order of §22.1:

1. **Read** the endpoint row, its request validation row in §19.5, its response shape in §19.6, and every BR it references.
2. **Write the Flyway migration** if the table is missing. Start from §6.2 and §21; do not invent columns that §21 does not justify.
3. **Write the domain model** (JPA entity or jOOQ record) with the enum from §19.2.
4. **Write the service method** with the business rule inline or in a named policy class (`OrderStateMachine`, `CommissionCalculator`, `SlidePricer`, `DeliveryFee`). One rule, one place.
5. **Write the controller** with Bean Validation matching §19.5 and the exact success status.
6. **Write the error mapping** so every documented failure returns its `code`.
7. **Write the tests** from §22.2, plus one ownership test and one validation test.
8. **Publish events** through the outbox in the same transaction, using the Appendix A envelope.
9. **Export OpenAPI** to `contracts/openapi/<service>.yaml`.
10. **Run the service's tests and the contract diff**, then move on.

Never implement a controller that calls another service synchronously inside a write transaction. Reads may call other services through a client with a timeout, a circuit breaker and a documented fallback.

### 23.3 Module skeleton

Follow §11 exactly. A new service is:

```text
services/<name>-service/
├── pom.xml
└── src/main/java/dev/khmercraft/<name>/
    ├── <Name>Application.java
    ├── api/            # controllers, request/response DTOs
    ├── domain/         # entities, enums, policies
    ├── repo/           # Spring Data repositories
    ├── service/        # use cases, @Transactional
    ├── event/          # outbox writers, consumers
    └── config/         # security, clients, properties
└── src/main/resources/
    ├── application.yml
    └── db/migration/
```

Package root is `dev.khmercraft`. DTOs are Java records. Controllers return `ResponseEntity<T>` only when the status differs from 200/201. Mapping is explicit (no reflective mapper surprises).

### 23.4 When the document is silent

Do **not** guess silently. Do this instead:

1. Choose the option that preserves legacy behaviour, if any legacy behaviour is documented.
2. If none is documented, choose the simplest option consistent with §19.
3. Mark the code with:

```java
// TODO(decision): <question>. Default applied: <choice>. See docs/adr/open-questions.md.
```

4. Append the question to `docs/adr/open-questions.md` with the endpoint, the options and the default you applied.
5. Continue. Do not block the phase.

A `TODO(decision)` is not a failure; an undocumented guess is.

### 23.5 Conflict resolution

Precedence, highest first:

1. §19–§23 (normative build spec).
2. §9 (feature coverage) for *what* must exist.
3. §5–§8 (design) and §6/§21 (schema).
4. §2 (audit of the legacy system).
5. Appendices.

Inside §19: a numbered BR beats prose; an explicit enum beats an example; §19.6 beats an illustrative JSON elsewhere.

If two normative statements still conflict, prefer the one that preserves the legacy API, and record the conflict in `open-questions.md`.

### 23.6 Commands

```bash
# infrastructure
docker compose -f deploy/compose/docker-compose.dev.yml up -d

# build everything
./mvnw -q verify

# one service, with dependencies
./mvnw -q -pl services/order-service -am test

# run a service against dev infrastructure
./mvnw -pl services/order-service spring-boot:run -Dspring-boot.run.profiles=dev

# apply migrations only
./mvnw -pl services/order-service flyway:migrate

# contract check (OpenAPI diff against contracts/)
./mvnw -q -pl contracts verify
```

A clean checkout must pass `./mvnw -q verify` with only Docker running. If it needs a manual step, fix the build rather than documenting the step.

### 23.7 Required completion report

When a phase is done, report exactly:

```text
Phase: P<n> — <name>
Endpoints: <count> implemented, listed by method+path
BRs covered: BR-xx … BR-yy
Tests: <count> added, all green (`./mvnw -q -pl <module> -am test`)
Migrations: <files>
Events published: <types>
Events consumed: <types>
Deviations: none | list with TODO(decision) ids
Contract diff: clean | list of intentional differences
```

A phase with unexplained contract differences is not done.

### 23.8 Cold-start checklist

An agent starting from zero does this, in order:

1. Read §19.1 (locked decisions) and §19.2 (enums).
2. Create the repository layout from §11 and the parent POM.
3. Bring up infrastructure from §14 and the compose file described there.
4. Seed §22.3 on an empty database.
5. Implement phases P1 → P13 from §22.1, running the matching §22.2 tests at each gate.
6. At P13, run the full suite and produce the §23.7 report for every service.

Do not begin P1 before `docker compose up` and the empty `mvn verify` are green.

### 23.9 What this document guarantees

- Every one of the 81 CSV features is mapped to a service and an implementation note in §9.
- Every endpoint the Angular app calls has a contract in §20.
- Every non-obvious business rule has a numbered, testable statement in §19.3.
- Every table needed for those endpoints exists in §6.2 or §21.
- Every phase has acceptance tests and seed data in §22.
- The remaining unknowns are enumerated in `docs/adr/open-questions.md` by the implementer, not hidden in the build.

If a gap is found that violates any of these, that is a defect in this document: fix the document in the same change as the code.

---

*End of document. 81 of 81 features covered in §9; 16 domain services plus platform specified in §5; contracts in §20; schema in §6 and §21; build order and acceptance tests in §22.*
