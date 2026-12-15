# KhmerCraft — User Flows and System Flow Diagrams

> **Status:** ACTIVE (descriptive) · **Owner:** Software Engineering Lead · **Last reviewed:** P1
> **Derived from:** spec §9 (features), §19.2–§19.4 (enums, BRs, state machines), §19.8 (events), §20 (endpoints), §22.1 (phases).
> **Precedence:** this file explains *how the product behaves end to end*. It adds no rules. If it ever disagrees with spec §19–§23, the spec wins and this file is corrected in the same change (AGENTS.md §2).

Diagrams use [Mermaid](https://mermaid.js.org/). They render on GitHub, and in VS Code with a Mermaid preview extension.

---

## Contents

1. [Actors and system context](#1-actors-and-system-context)
2. [The marketplace loop](#2-the-marketplace-loop)
3. [Identity flows](#3-identity-flows)
4. [Buyer journey](#4-buyer-journey)
5. [Order and payment state](#5-order-and-payment-state)
6. [Seller journey](#6-seller-journey)
7. [Money: settlement and payouts](#7-money-settlement-and-payouts)
8. [Admin journey](#8-admin-journey)
9. [Event flow between services](#9-event-flow-between-services)
10. [Flow → phase map](#10-flow--phase-map)
11. [Gaps found while mapping the flows](#11-gaps-found-while-mapping-the-flows)

---

## 1. Actors and system context

| Actor | Goal | Client |
|---|---|---|
| **Guest** | Browse products and stores without an account | Marketplace web |
| **Buyer** (`BUYER`) | Buy, pay, track orders, review | Marketplace web |
| **Seller** (`SELLER`) | Run a store online and in person (POS), get paid | Seller portal |
| **Admin** (`ADMIN`) | Approve, moderate, monitor, pay sellers, configure | Admin console |
| **ABA PayWay** (external) | Takes KHQR payments for orders, subscriptions and slides | — |
| **SYSTEM** (`StatusActor.SYSTEM`) | Scheduled jobs and event consumers: expiry, emails, ratings, ledgers, reports | — |

```mermaid
flowchart LR
    subgraph People
        G[Guest]
        B[Buyer]
        S[Seller]
        AD[Admin]
    end

    subgraph Clients["Angular clients (unchanged)"]
        WEB[Marketplace web]
        SP["Seller portal + POS"]
        ADM[Admin console]
    end

    G --> WEB
    B --> WEB
    S --> SP
    AD --> ADM

    WEB --> GW
    SP --> GW
    ADM --> GW
    GW["API Gateway<br/>routing · CORS · rate limit · JWT pre-check"]

    GW --> IDN["Identity<br/>auth-service"]
    GW --> COM["Commerce<br/>catalog · store · cart · order · payment"]
    GW --> GRO["Growth<br/>review · promotion · pos · payout · support"]
    GW --> FN["Shared functions<br/>media · notification · analytics · admin · share"]

    COM --> ABA[("ABA PayWay / KHQR")]
    GRO --> ABA

    IDN -. outbox events .-> MQ[(RabbitMQ)]
    COM -. outbox events .-> MQ
    GRO -. outbox events .-> MQ
    MQ -.-> FN
    MQ -.-> COM
    MQ -.-> GRO

    FN --> MAIL["Email<br/>SMTP dev / SES prod"]
    FN --> OBJ[("MinIO / S3<br/>images")]
```

Each service owns its own database (A-5). Services exchange data through APIs and events only.

---

## 2. The marketplace loop

Every one of the 81 features sits somewhere on this loop.

```mermaid
flowchart LR
    A["Seller opens store<br/>and lists products"] --> B["Buyer discovers<br/>browse · search · store pages"]
    B --> C["Buyer orders<br/>cart → checkout"]
    C --> D["Buyer pays<br/>COD or ABA KHQR"]
    D --> E["Seller fulfils<br/>confirm → ship → deliver"]
    E --> F["Buyer reviews<br/>ratings update"]
    E --> G["Money settles<br/>7-day hold → available"]
    G --> H["Admin pays out<br/>seller net minus 3% commission"]
    H --> A
    F --> B

    X["Admin oversees<br/>approvals · moderation · settings · reports"] -.-> A
    X -.-> E
    X -.-> H
```

---

## 3. Identity flows

Owner: `auth-service` (+ `notification-service` for email). Phase **P1**.

### 3.1 Register and verify email (buyer)

```mermaid
sequenceDiagram
    autonumber
    actor U as Visitor
    participant A as auth-service
    participant N as notification-service

    U->>A: POST /api/auth/register {name, email, password}
    A->>A: validate (BR-50), unique lower(email), BCrypt cost 12, role BUYER
    A->>A: save user + hashed 6-digit code + outbox row (one transaction)
    A-->>U: 201 {message, email} — no session yet
    A--)N: user.registered.v1
    N-->>U: email with code (10 min, max 5 attempts — BR-54)

    U->>A: POST /api/auth/verify-email {email, code}
    alt code correct
        A-->>U: 200 user + access token + refresh cookie — session starts here
        A--)N: user.verified.v1
    else wrong or expired code
        A-->>U: 400 INVALID_CODE
        U->>A: POST /api/auth/resend-code — replaces the previous code
    end
```

A buyer can browse and check out while `emailVerified=false` (parity). Creating a **store** needs a verified email when mail is configured (`403 EMAIL_NOT_VERIFIED`).

### 3.2 Login, authenticated calls, refresh, logout

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant GW as Gateway
    participant A as auth-service
    participant SV as Any domain service

    U->>A: POST /api/auth/login {email, password}
    alt 5 consecutive failures
        A-->>U: locked for 15 minutes (BR-51)
    else credentials valid
        A-->>U: access JWT 15 min (role, sid, token_version) + refresh cookie 7 days (BR-52)
    end

    U->>GW: API call with Bearer token
    GW->>GW: verify signature and expiry, coarse role routing
    GW->>SV: forward
    SV->>SV: @PreAuthorize role check, token_version check (BR-53), ownership check
    SV-->>U: 200, or 404 for someone else's resource (BR-56), 403 only for wrong role

    U->>A: POST /api/auth/refresh (cookie) when access token expires
    alt refresh token is the current one
        A-->>U: new access token + rotated refresh cookie
    else a rotated token is reused
        A->>A: revoke the whole token family
        A-->>U: 401 — must log in again
    end

    U->>A: POST /api/auth/logout
    A->>A: revoke refresh family, denylist jti in Redis until expiry
    A-->>U: cookie cleared, client routes to /
```

Admin login uses `/api/auth/admin/login`, which rejects non-`ADMIN` roles with `403` and issues a shorter 10-minute access token.

### 3.3 Forgot and reset password

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant A as auth-service
    participant N as notification-service

    U->>A: POST /api/auth/forgot-password {email}
    A-->>U: 202 always — never reveals whether the account exists
    opt account exists
        A->>A: store SHA-256 hash of a reset token, 30 min TTL (BR-55)
        A--)N: email.requested.v1 template password-reset
        N-->>U: email with reset link
    end
    U->>A: POST /api/auth/reset-password {token, newPassword}
    A->>A: single-use check, new hash, bump token_version, revoke all refresh families
    A-->>U: 200 — every device must log in again
```

Change password (`PATCH /api/auth/change-password`) checks the current password, rejects the last 3 hashes, and revokes every **other** session but keeps the current one.

---

## 4. Buyer journey

### 4.1 Journey overview

```mermaid
flowchart TD
    H["Homepage<br/>products · live slides · stores"] --> L["Product listing<br/>search · filter · sort · collections"]
    H --> SD[Store directory] --> ST[Store page]
    L --> PD["Product detail<br/>gallery · stock · seller · reviews"]
    ST --> PD
    PD -->|save| W["Wishlist<br/>localStorage when anonymous,<br/>merged on login"]
    PD -->|add to cart| IN{Logged in?}
    IN -->|no| AU["Register / login"] --> C
    IN -->|yes| C["Cart<br/>server-priced totals"]
    C --> CO["Checkout<br/>address + payment method"]
    CO -->|COD| OC[Order confirmation]
    CO -->|ABA_PAYWAY| QR["KHQR payment screen<br/>scan in ABA app"] --> OC
    OC --> MO["My orders<br/>status timeline"]
    MO -->|only while PENDING| CAN[Cancel order]
    MO -->|after DELIVERED| RV[Write review]
    MO --> SC[Open support case]
    MO --> NT["Notifications<br/>email + in-app"]
```

### 4.2 Discovery (public read path)

```mermaid
sequenceDiagram
    autonumber
    actor B as Guest or Buyer
    participant GW as Gateway / BFF
    participant K as catalog-service
    participant P as promotion-service
    participant S as store-service
    participant R as review-service

    B->>GW: open homepage
    par three parallel calls, cached 60 s
        GW->>K: GET /api/products
        GW->>P: GET /api/promotions/active
        GW->>S: GET /api/sellers
    end
    GW-->>B: homepage payload (image URLs, no base64)

    B->>K: GET /api/products?search&category&priceMin&priceMax&sort&page&limit
    K-->>B: page of summaries (default 12, max 60 — BR-38…BR-42)
    B->>K: GET /api/products/:idOrSlug
    K-->>B: product detail (404 PRODUCT_NOT_FOUND if unknown)
    B->>R: GET /api/products/:id/reviews
    R-->>B: APPROVED reviews + ratingBreakdown 1–5 (BR-37)
    B->>S: GET /api/sellers/stores/:storeId
    S-->>B: public store profile, product grid from catalog
```

### 4.3 Cart rules

All cart routes need login. There is one cart per user.

```mermaid
flowchart TD
    ADD["POST /api/cart/items {productId, quantity}"] --> P1{"Product exists?"}
    P1 -->|no| E1["404 PRODUCT_NOT_FOUND"]
    P1 -->|yes| P2{"ACTIVE and stock > 0?"}
    P2 -->|no| E2["409 OUT_OF_STOCK"]
    P2 -->|yes| P3{"existing qty + new qty ≤ stock?"}
    P3 -->|no| E3["409 INSUFFICIENT_STOCK<br/>details: available, requested"]
    P3 -->|yes| OK["Line saved: productId + quantity only"]
    OK --> T["Every GET /api/cart recomputes:<br/>price = current product price (BR-02)<br/>deleted products dropped silently<br/>subtotal = Σ lines, HALF_UP (BR-01)<br/>deliveryFee = 0 if subtotal is 0 or ≥ 50, else 3.50 (BR-03)<br/>total = subtotal + deliveryFee (BR-04)"]
```

Promotions and store discount codes are **not** applied to the cart or checkout in v1.

### 4.4 Checkout (place order saga)

```mermaid
sequenceDiagram
    autonumber
    actor B as Buyer
    participant O as order-service
    participant C as cart-service
    participant K as catalog-service
    participant P as payment-service
    participant N as notification-service

    B->>O: POST /api/orders {items?, deliveryInfo, paymentMethod} + optional Idempotency-Key
    O->>O: reject client totals (BR-05), replay stored response if key seen
    alt items omitted
        O->>C: GET /internal/carts/{userId}
        C-->>O: cart lines (empty → 400 CART_EMPTY, BR-16)
    end
    O->>O: merge duplicate productIds (BR-09)
    O->>K: POST /internal/stock/reserve {orderId, lines}
    K->>K: one transaction: stock -= qty, sold_count += qty where stock ≥ qty and ACTIVE (BR-08)
    alt every line reserved
        K-->>O: line snapshots: name, price, seller, store
        O->>O: one local transaction: order PENDING + lines + statusHistory + outbox (BR-06, BR-15)
        O->>C: DELETE /internal/carts/{userId} (best effort, idempotent)
        O-->>B: 201 order KC-YYMMDD-XXXXXX (always 201, also for COD)
        O--)N: order.placed.v1 → confirmation email
    else any line short
        K-->>O: 409 INSUFFICIENT_STOCK
        O->>O: nothing persisted, earlier lines released (BR-10)
        O-->>B: 409 INSUFFICIENT_STOCK {available, requested}
    end
    opt paymentMethod = ABA_PAYWAY
        B->>P: POST /api/payments/aba-payway/checkout {orderId}
        P-->>B: {tranId, qrImage, qrString, deeplink, expiresAt}
        Note over B,P: continues in 4.5
    end
```

If saving the order fails after stock was reserved, `order-service` calls `POST /internal/stock/release` with the same `orderId`. Release is idempotent and restores stock once.

### 4.5 ABA PayWay payment settlement

```mermaid
sequenceDiagram
    autonumber
    actor B as Buyer
    participant APP as ABA mobile app
    participant P as payment-service
    participant ABA as ABA PayWay
    participant O as order-service

    B->>APP: scan KHQR / open deeplink
    APP->>ABA: pay
    par callback path
        ABA->>P: POST /api/payments/aba-payway/callback
        P-->>ABA: 200 {received:true} always — a trigger, not proof
    and polling path
        loop every few seconds until paid or expired
            B->>P: GET /api/payments/aba-payway/status/:orderId
            P-->>B: {paymentStatus, orderStatus, paid}
        end
    end
    P->>ABA: check-transaction-2 (tran_id)
    ABA-->>P: APPROVED
    P->>P: settle(tranId) once — unique tran_id guard
    P--)O: payment.succeeded.v1
    O->>O: paymentStatus PENDING → PAID (orderStatus unchanged)

    Note over P,O: QR expires unpaid → expiry job cancels the order and releases stock
```

Paying **never** moves `orderStatus` forward. Only the seller or admin does that.

### 4.6 Cancellation and refund

```mermaid
flowchart TD
    REQ["PATCH /api/orders/:id/status {status: CANCELLED}"] --> V{"Caller allowed?<br/>see 5.1"}
    V -->|"buyer and order is CONFIRMED or later"| X1["409 ILLEGAL_TRANSITION"]
    V -->|"not owner"| X2["404 ORDER_NOT_FOUND"]
    V -->|yes| CN["Order → CANCELLED<br/>history row + order.cancelled.v1"]
    CN --> STK["catalog: stock += qty, sold_count -= qty<br/>exactly once per order (BR-11)"]
    CN --> PD{"Was payment PAID?"}
    PD -->|no| DONE["Done — COD or unpaid QR"]
    PD -->|yes| RF["payment-service: separate refund record<br/>payment.refunded.v1"]
    RF --> OR["order: paymentStatus REFUNDED"]
    RF --> PO["payout: ledger line reversed"]
```

### 4.7 Review

```mermaid
flowchart TD
    R["POST /api/reviews {orderId, productId, rating, comment, images ≤ 6}"] --> A{"Order belongs to caller?"}
    A -->|no| E1["404 ORDER_NOT_FOUND"]
    A -->|yes| B{"Order contains the product?"}
    B -->|no| E2["404 ORDER_ITEM_NOT_FOUND"]
    B -->|yes| C{"Order DELIVERED?"}
    C -->|no| E3["409 ORDER_NOT_DELIVERED"]
    C -->|yes| D{"Already reviewed this order+product?"}
    D -->|yes| E4["409 ALREADY_REVIEWED"]
    D -->|no| OK["201 review<br/>verifiedPurchase = true, APPROVED (BR-35)"]
    OK --> AGG["Recompute product + store rating<br/>avg of APPROVED, 1 decimal (BR-36)"]
    OK --> EV["review.created.v1 → seller notified"]
    EV --> SR["Seller: one public reply, or flag abuse"]
```

---

## 5. Order and payment state

### 5.1 Order status (the only authority for transitions — spec §19.4)

```mermaid
stateDiagram-v2
    [*] --> PENDING: order placed (BR-15)
    PENDING --> CONFIRMED: SELLER, ADMIN
    PENDING --> CANCELLED: BUYER, SELLER, ADMIN
    CONFIRMED --> SHIPPED: SELLER, ADMIN
    CONFIRMED --> CANCELLED: SELLER, ADMIN (buyer can no longer cancel)
    SHIPPED --> DELIVERED: SELLER, ADMIN
    DELIVERED --> [*]
    CANCELLED --> [*]
```

- An illegal jump returns `409 ILLEGAL_TRANSITION`. Asking for the current status returns `409 ALREADY_IN_STATUS`.
- Every change appends `statusHistory {status, at, by, byUserId?, note?}` (BR-18) and emits `order.status.changed.v1`.
- `CANCELLED` is the only status that releases stock.

### 5.2 Payment status (on the order)

```mermaid
stateDiagram-v2
    [*] --> PENDING: COD or ABA_PAYWAY (BR-14)
    [*] --> PAID: any other method, e.g. POS_CASH
    PENDING --> PAID: PayWay settled, or COD order DELIVERED
    PENDING --> FAILED: payment.failed.v1
    PAID --> REFUNDED: paid order cancelled → refund
```

The order status tracks **fulfilment** and the payment status tracks **money**. Neither is inferred from the other.

---

## 6. Seller journey

### 6.1 Becoming a seller

```mermaid
flowchart TD
    LP["/become-a-seller landing page"] --> Q{"Has an account?"}
    Q -->|no| RS["POST /api/auth/register-seller"]
    RS --> RS2["SELLER user + store via outbox<br/>onboarding COMPLETED · UNVERIFIED · STARTER<br/>session starts immediately"]
    Q -->|"yes, a BUYER"| UP{"Use register-seller<br/>with the same password?"}
    UP -->|yes| RS2
    UP -->|"no, onboarding form"| MS["POST /api/sellers/my-stores<br/>needs verified email"]
    MS --> RC{"Body has subscriptionPlan<br/>or paymentMethod?"}
    RC -->|yes| RO["role → SELLER, cookies reissued<br/>plan stays STARTER, requested plan echoed as pendingPlan"]
    RC -->|no| BO["Store created, role unchanged"]
    RS2 --> DASH[Seller dashboard]
    RO --> DASH
    DASH --> APPLY["Optional: POST /api/sellers/apply<br/>admin review → verified badge"]
    DASH --> PLAN["Optional: buy Growth / Professional plan — 6.3"]
    DASH --> SETUP["Store setup — 6.4"]
```

### 6.2 Seller application (verification badge)

```mermaid
stateDiagram-v2
    [*] --> DRAFT
    DRAFT --> SUBMITTED: seller submits
    SUBMITTED --> UNDER_REVIEW: admin picks up
    UNDER_REVIEW --> APPROVED: admin → store.approved.v1, welcome email
    UNDER_REVIEW --> REJECTED: admin, reason required → store.rejected.v1
    APPROVED --> SUSPENDED: admin
```

### 6.3 Subscription plan purchase

```mermaid
sequenceDiagram
    autonumber
    actor S as Seller
    participant P as payment-service
    participant ABA as ABA PayWay
    participant ST as store-service

    S->>P: GET /api/subscriptions/plans
    P-->>S: STANDARD "Growth" $12 / 30 d, PREMIUM "Professional" $29 / 30 d (BR-29, BR-30)
    S->>P: POST /api/subscriptions/checkout {storeId, plan}
    P->>P: price from server constants, never from the request
    P-->>S: KHQR {tranId, qrImage, expiresAt, paymentId}
    S->>ABA: pay with ABA app
    loop until paid or expired
        S->>P: GET /api/subscriptions/payments/:paymentId/status
    end
    P->>ABA: check-transaction-2
    P->>P: settle once by tran_id
    P--)ST: subscription.paid.v1 {plan, periodStart, periodEnd}
    ST->>ST: planExpiresAt = max(now, planExpiresAt) + 30 days (BR-33)
    Note over S,ST: Abandoned QR → store keeps its previous plan (BR-32)<br/>Expired plan reads as STARTER at read time, no job needed (BR-31)
```

`POST /api/subscriptions/upgrade` can only downgrade to `STARTER`. For a paid plan it returns `400 PAYMENT_REQUIRED`.

### 6.4 Store setup and image upload

```mermaid
sequenceDiagram
    autonumber
    actor S as Seller
    participant M as media-service
    participant OBJ as MinIO / S3
    participant ST as store-service
    participant K as catalog-service

    S->>M: POST /api/media/presign {filename, contentType, byteSize}
    M-->>S: {mediaId, uploadUrl} (≤ 5 MB, jpeg/png/webp, else 413 / 415)
    S->>OBJ: PUT file to uploadUrl (browser → storage directly)
    S->>M: POST /api/media/:id/complete
    M->>M: validate, build thumb / card / full variants
    M--)ST: media.ready.v1
    M--)K: media.ready.v1
    S->>ST: PUT /api/sellers/my-stores/:storeId/profile {name, logoUrl, bannerUrl, theme, hours…}
    ST--)K: store.updated.v1 (denormalised store name refreshed)
```

Other setup steps: store categories, collections and warehouses (§20.8), and the payout bank account `PUT /api/payouts/my-stores/:storeId/account`, which an admin then verifies.

### 6.5 Product lifecycle

```mermaid
stateDiagram-v2
    [*] --> DRAFT: POST /api/products (save as draft)
    [*] --> ACTIVE: POST /api/products (publish)
    DRAFT --> ACTIVE: seller publishes
    ACTIVE --> DRAFT: seller unpublishes
    ACTIVE --> ARCHIVED: DELETE — refused 409 PRODUCT_IN_OPEN_ORDERS if a PENDING/CONFIRMED/SHIPPED order has it (BR-57)
    DRAFT --> ARCHIVED: DELETE
    ARCHIVED --> [*]
```

- `sellerId`, `sellerUserId` and `sellerName` always come from the session, never the body (BR-43).
- Edits use optimistic locking. A conflicting edit returns `409`.
- Every change emits `product.created/updated/archived.v1` so search can reindex.
- Only `ACTIVE` products appear to buyers and can be added to a cart.

### 6.6 Fulfilling an order (seller side)

```mermaid
flowchart LR
    N["order.placed.v1<br/>seller notified"] --> L["GET /api/orders/seller<br/>rows carry myItems, myTotal,<br/>availableActions"]
    L --> D[Open order detail]
    D --> C1{"Can fulfil?"}
    C1 -->|yes| CF[Confirm] --> SH[Ship] --> DL[Mark delivered]
    C1 -->|no| CX["Cancel<br/>stock returned, refund if paid"]
    DL --> E1["order.delivered.v1<br/>→ payout ledger, review eligibility,<br/>COD becomes PAID"]
```

The seller UI uses `availableActions[]` from the server and never computes permissions itself.

### 6.7 In-store POS

```mermaid
flowchart TD
    R["Register exists<br/>ACTIVE"] --> O["Open shift<br/>startingCash<br/>(400 SHIFT_ALREADY_OPEN if one is open)"]
    O --> SALE["POS sale<br/>POST .../pos/orders"]
    SALE --> PM{Payment}
    PM -->|POS_CASH| CASH["cashReceived → change due"]
    PM -->|POS_KHQR| KQ["generate KHQR → customer scans →<br/>poll check/:tranId until PAID"]
    CASH --> REC["Order KC-POS-…, channel POS<br/>stock decremented via catalog<br/>pos.sale.completed.v1"]
    KQ --> REC
    REC --> SALE
    REC --> RF["Refund items / void order<br/>(reason required)"]
    O --> MV["Cash movement IN / OUT / ADJUSTMENT"]
    SALE --> CL["Close shift<br/>actualCash"]
    MV --> CL
    RF --> CL
    CL --> VAR["expected = starting + cashSales + cashIn − cashOut − refunds<br/>variance = actual − expected<br/>pos.shift.closed.v1"]
```

POS sales share stock with the online store but are **excluded from payouts** (BR-22), because the seller already holds the money.

### 6.8 Promotion slides (paid homepage advertising)

```mermaid
stateDiagram-v2
    [*] --> DRAFT: POST /api/promotions/slides/apply (isDraft)
    [*] --> PENDING_APPROVAL: apply and submit
    DRAFT --> PENDING_APPROVAL: submit → slide.submitted.v1
    PENDING_APPROVAL --> APPROVED: admin approves → slide.approved.v1
    PENDING_APPROVAL --> REJECTED: admin, reason required
    APPROVED --> PAUSED: admin
    PAUSED --> APPROVED: admin resumes
    APPROVED --> EXPIRED: endDate passed
    REJECTED --> [*]
    EXPIRED --> [*]
```

- **Price** (BR-46): `billableDays = isFree ? max(0, days − freeDays) : days`, and `total = billableDays × $3`. The defaults are 7 days and 7 free days.
- **Live** (BR-47): approved, inside its dates, and either paid through PayWay or free.
- **Locked** (BR-48): a seller can't edit an `APPROVED` or `REJECTED` slide (`400 CANNOT_EDIT`).
- **Fallback** (BR-49): `BRAND_ADS` falls back to curated defaults when nothing is live. `HERO` returns `[]`.

### 6.9 Seller dashboard at a glance

```mermaid
flowchart LR
    DB["GET /api/seller/dashboard<br/>cached 30 s, partial data + degraded[] on timeout"] --> A1["analytics: sales today / 30 d"]
    DB --> A2["order: orders by status, recent orders"]
    DB --> A3["catalog: low stock ≤ 5"]
    DB --> A4["payout: available / on-hold balance"]
```

---

## 7. Money: settlement and payouts

Owner: `payout-service`. Phase **P9**.

### 7.1 From delivered order to seller's bank

```mermaid
flowchart TD
    D["order.delivered.v1<br/>+ order paid"] --> Q{"Counts toward balance? (BR-22)<br/>DELIVERED · PAID · channel ≠ POS ·<br/>not voided · refund ≠ FULL"}
    Q -->|no| SKIP[Ignored]
    Q -->|yes| LINE["Ledger line per store<br/>base = storeGross − storeRefunded (BR-20)<br/>commission = base × 3% (BR-19)"]
    LINE --> WHO{"Who collected the money? (BR-21)"}
    WHO -->|"KhmerCraft (ABA_PAYWAY)"| POS["net = base − commission<br/>positive: platform owes seller"]
    WHO -->|"Seller (COD)"| NEG["net = − commission<br/>negative: seller owes platform"]
    POS --> HOLD{"deliveredAt + 7 days ≤ now? (BR-23)"}
    NEG --> HOLD
    HOLD -->|no| OH[onHold]
    HOLD -->|yes| AV[available]
    AV --> RUN["Admin: run-due on payout weekday (Friday)<br/>skips stores below $10 minimum"]
    RUN --> PO["Payout PENDING<br/>snapshots store, rate, lines, account (BR-28)<br/>order in at most one PENDING/PAID payout (BR-24)"]
    PO --> PAID["Admin transfers money, marks PAID with proof<br/>payout.paid.v1 → seller notified"]
    PO --> CAN["Admin cancels (reason)<br/>orders return to available (BR-25)"]
    RFD["payment.refunded.v1"] -. reverses .-> LINE
```

### 7.2 Payout status

```mermaid
stateDiagram-v2
    [*] --> PENDING: admin creates / run-due
    PENDING --> PAID: admin marks paid (reference, proof)
    PENDING --> CANCELLED: admin cancels, orders released
    PAID --> [*]
    CANCELLED --> [*]
```

### 7.3 Worked example

| Order | Method | Store subtotal | Commission 3% | Seller net | Effect on balance |
|---|---|---:|---:|---:|---|
| KC-…A | ABA_PAYWAY | 40.00 | 1.20 | **+38.80** | platform owes seller |
| KC-…B | COD | 100.00 | 3.00 | **−3.00** | seller owes platform (PAYOUT-2) |
| KC-POS-…C | POS_CASH | 25.00 | — | — | excluded (BR-22) |
| **Balance** | | | | **+35.80** | paid on the next Friday run once both lines are past the 7-day hold |

---

## 8. Admin journey

### 8.1 What the admin works on

```mermaid
flowchart TD
    AL["/api/auth/admin/login<br/>ADMIN only, 10-min token"] --> OV["Overview dashboard<br/>users · sellers · orders · revenue · pending approvals"]
    OV --> U["Users<br/>search · suspend / reactivate<br/>(suspend = token_version bump, instant logout)"]
    OV --> SA["Seller applications<br/>approve / reject with reason"]
    OV --> SL["Sellers<br/>plan · status · GMV · CSV export"]
    OV --> PR["Product moderation<br/>reported queue · unpublish with reason"]
    OV --> CT["Marketplace categories<br/>2-level tree · deactivate, never delete"]
    OV --> OR["Order monitoring<br/>read-only, all stores"]
    OV --> PM["Promotions<br/>campaigns · approve/reject slides · house slides · reorder"]
    OV --> MO["Money<br/>verify payout accounts · run-due · mark paid · cancel<br/>subscription payments"]
    OV --> SP["Support cases & disputes"]
    OV --> ST["Platform settings<br/>commission · payout day · hold days · minimum · plan prices"]
    OV --> RP["Reports<br/>sales · sellers · products · growth<br/>large ones → async job + download URL"]
```

Every admin action writes an audit row with the actor, reason and IP.

### 8.2 Support case lifecycle

```mermaid
stateDiagram-v2
    [*] --> OPEN: seller or buyer opens case → support.case.opened.v1
    OPEN --> IN_PROGRESS: admin picks up
    IN_PROGRESS --> WAITING_FOR_SELLER: admin asks seller
    WAITING_FOR_SELLER --> RESOLVED: resolution recorded → support.case.resolved.v1
    WAITING_FOR_SELLER --> CLOSED
    RESOLVED --> [*]
    CLOSED --> [*]
```

Each reply notifies the other side (`support.message.added.v1`). A dispute resolution can trigger a refund through `payment-service` as a saga, never with direct database writes.

---

## 9. Event flow between services

All events go through the transactional outbox and are published after commit (A-14). Consumers are idempotent on `event_id`. Ordering is guaranteed only per `orderId`, `storeId` or `payoutId`. The table is spec §19.8 grouped by flow.

```mermaid
flowchart LR
    subgraph Producers
        AUTH[auth]
        STORE[store]
        CAT[catalog]
        ORD[order]
        PAY[payment]
        POUT[payout]
        PROMO[promotion]
        REV[review]
        POS[pos]
        SUP[support]
        MED[media]
    end

    subgraph Consumers
        NOTIF[notification]
        ANA[analytics]
        CATc[catalog]
        STOREc[store]
        ORDc[order]
        PAYc[payment]
        POUTc[payout]
        REVc[review]
        ADMc[admin]
    end

    AUTH -->|user.registered / verified / suspended| NOTIF
    AUTH -->|user.registered| STOREc
    STORE -->|store.created / updated / approved| CATc
    STORE -->|store.approved / rejected| NOTIF
    CAT -->|product.* / stock.*| ANA
    ORD -->|order.placed / status.changed| NOTIF
    ORD -->|order.cancelled| CATc
    ORD -->|order.cancelled| PAYc
    ORD -->|order.delivered| POUTc
    ORD -->|order.delivered| REVc
    PAY -->|payment.succeeded / failed / refunded| ORDc
    PAY -->|payment.succeeded / refunded| POUTc
    PAY -->|subscription.paid| STOREc
    POUT -->|payout.created / paid| NOTIF
    PROMO -->|slide.approved| PAYc
    PROMO -->|slide.submitted| ADMc
    REV -->|review.created / replied| NOTIF
    REV -->|review.flagged| ADMc
    POS -->|pos.sale / refund.completed| CATc
    SUP -->|support.case.* / message.added| NOTIF
    MED -->|media.ready| CATc
    MED -->|media.ready| STOREc
    ORD & PAY & POS & POUT & REV -.->|almost everything| ANA
```

### 9.1 How a user gets notified

```mermaid
sequenceDiagram
    autonumber
    participant SV as Any service
    participant MQ as RabbitMQ
    participant N as notification-service
    participant MAIL as Email provider
    actor U as User

    SV->>SV: state change + outbox row (same transaction)
    SV--)MQ: event (after commit)
    MQ--)N: deliver
    N->>N: dedupe on event_id, store notification row
    par email
        N->>MAIL: render Thymeleaf template, send (retries, DLQ, delivery log)
        MAIL-->>U: email
    and in-app
        N--)U: SSE push on /api/notifications/stream (poll fallback 60 s)
    end
    U->>N: PATCH /api/notifications/:id/read
```

---

## 10. Flow → phase map

| Flow in this document | Services | Phase (spec §22.1) |
|---|---|---|
| 3 Identity, profile, addresses, wishlist | auth | **P1** |
| 4.2 Discovery: products, categories | catalog (read) | P2 |
| 4.2 Discovery: store directory and detail | store (read) | P3 |
| 4.3 Cart | cart | P4 |
| 4.4 Checkout, 4.6 cancellation, 5.1 order states, 6.6 fulfilment | order | P5 |
| 4.5 PayWay settlement, 6.3 subscriptions | payment | P6 |
| 6.1 seller onboarding, 6.4 store setup and media, 6.5 products | store (write), media | P7 |
| 4.7 Reviews | review | P8 |
| 7 Settlement and payouts | payout | P9 |
| 6.8 Promotion slides, campaigns, store discounts | promotion | P10 |
| 6.7 POS | pos | P11 |
| 8.2 Support, 9.1 notifications, 6.9 and 8.1 dashboards, reports, settings, share pages | support, notification, analytics, admin, share | P12 |
| Legacy URL parity, cutover | gateway | P13 |

The flows only work end to end after their phase ships. For example, a buyer can check out in P5, but PayWay payment works only from P6 and review emails only from P12.

---

## 11. Gaps found while mapping the flows

These are **not** decisions. They are questions the spec doesn't fully answer. Each belongs in [`../decisions/open-questions.md`](../decisions/open-questions.md) before the phase that needs it starts (A-23).

| # | Gap | Where it bites | Spec references |
|---|---|---|---|
| UF-1 | **Multi-store orders have one status.** An order can contain lines from several stores (each line snapshots its own seller, BR-06, BR-17), but `orderStatus` is a single field. It isn't clear who may confirm, ship or deliver a mixed order, or what happens when one store cancels. | P5 order lifecycle, P9 payout lines | §19.4, BR-06, BR-17, §20.4 `myItems` |
| UF-2 | **Store directory filter.** §9 #21 says "approved stores only". §20.7 lists every store with `onboardingStatus = COMPLETED` and treats `isVerified` as a badge only. §20 outranks §9, so §20.7 applies, and §9 should be noted as superseded. | P3 | §9 #21, §20.7 |
| UF-3 | **Subscription event name.** §9 #42 says `SubscriptionActivated.v1`, but the normative §19.8 says `subscription.paid.v1`. This file uses §19.8. | P6 | §9 #42, §19.8 |
| UF-4 | **What admin "unpublish" sets.** `POST /api/admin/products/:id/unpublish` hides a product with a reason, but the resulting `ProductStatus` (`DRAFT` vs `ARCHIVED`) is not stated. | P12 | §9 #63, §20.13 |

---

*If you change a flow, change the spec section it came from first. This document follows the spec, never the other way round.*
