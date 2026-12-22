-- P9-T1: payout-service schema (spec §6.2 payout tables + §21.1 correction).
-- Deviations from §6.2, each recorded in docs/decisions/open-questions.md (Q-74…Q-77):
--   * payable_ledger is unique per (order_id, store_id), not (order_id, seller_user_id): an order is
--     settled per store (legacy linesForOrder), and one seller may own several stores (Q-74).
--   * payable_ledger carries the order snapshot needed to show and pay a line without calling
--     order-service per row (PHASE-P9 §2.5).
--   * payout_lines carries store_id and the §21.1 status column; the active-line guard is
--     UNIQUE (store_id, order_id) WHERE status = 'ACTIVE' (BR-24 wording, §21.1 mechanism) (Q-75).
--   * payout_stores, order_refunds and payout_audit are local support tables (Q-76, Q-77).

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
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_payout_account_khqr_not_data_uri CHECK (khqr_image_url IS NULL OR khqr_image_url !~* '^\s*data:')
);
CREATE INDEX ix_payout_accounts_status ON payout_accounts (status, updated_at DESC);

CREATE TABLE platform_settings (
    id UUID PRIMARY KEY,
    key VARCHAR(40) NOT NULL UNIQUE,
    commission_rate NUMERIC(5,2) NOT NULL DEFAULT 3 CHECK (commission_rate BETWEEN 0 AND 50),
    payout_schedule VARCHAR(20) NOT NULL DEFAULT 'WEEKLY'
        CHECK (payout_schedule IN ('WEEKLY','BIWEEKLY','MONTHLY')),
    payout_weekday INT NOT NULL DEFAULT 5 CHECK (payout_weekday BETWEEN 0 AND 6),
    hold_days INT NOT NULL DEFAULT 7 CHECK (hold_days BETWEEN 0 AND 60),
    minimum_payout NUMERIC(14,2) NOT NULL DEFAULT 10 CHECK (minimum_payout BETWEEN 0 AND 10000),
    updated_by UUID,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
-- BR-26 defaults, seeded once (§22.3).
INSERT INTO platform_settings (id, key) VALUES ('018f0000-0000-7000-8000-00000000ab01', 'platform');

-- Store names for admin views, kept from store-service lookups so balances read local tables only.
CREATE TABLE payout_stores (
    store_id UUID PRIMARY KEY,
    name VARCHAR(160) NOT NULL,
    slug VARCHAR(160),
    owner_user_id UUID NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE payable_ledger (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL,
    seller_user_id UUID NOT NULL,
    order_id UUID NOT NULL,
    order_number VARCHAR(20) NOT NULL,
    payment_method VARCHAR(20) NOT NULL,
    collected_by VARCHAR(20) NOT NULL CHECK (collected_by IN ('KHMERCRAFT','SELLER')),
    delivered_at TIMESTAMPTZ NOT NULL,
    order_subtotal NUMERIC(14,2) NOT NULL,
    order_total NUMERIC(14,2) NOT NULL,
    order_refunded NUMERIC(14,2) NOT NULL DEFAULT 0,
    gross NUMERIC(14,2) NOT NULL,
    refunded NUMERIC(14,2) NOT NULL DEFAULT 0,
    commission NUMERIC(14,2) NOT NULL,
    net NUMERIC(14,2) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','AVAILABLE','IN_PAYOUT','PAID','REVERSED')),
    available_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (order_id, store_id)
);
CREATE INDEX ix_ledger_available ON payable_ledger (store_id, status, available_at);
CREATE INDEX ix_ledger_order ON payable_ledger (order_id);

-- payment.refunded.v1, one row per event, so refunds count once whatever the arrival order.
CREATE TABLE order_refunds (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    order_id UUID NOT NULL,
    amount NUMERIC(14,2) NOT NULL CHECK (amount >= 0),
    refunded_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_order_refunds_order ON order_refunds (order_id);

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
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_payout_proof_not_data_uri CHECK (proof_url IS NULL OR proof_url !~* '^\s*data:')
);
CREATE INDEX ix_seller_payouts_store ON seller_payouts (store_id, created_at DESC);
CREATE INDEX ix_seller_payouts_status ON seller_payouts (status, created_at DESC);

CREATE TABLE payout_lines (
    id UUID PRIMARY KEY,
    payout_id UUID NOT NULL REFERENCES seller_payouts(id) ON DELETE CASCADE,
    store_id UUID NOT NULL,
    order_id UUID NOT NULL,
    order_number VARCHAR(20) NOT NULL,
    payment_method VARCHAR(20) NOT NULL,
    collected_by VARCHAR(20) NOT NULL CHECK (collected_by IN ('KHMERCRAFT','SELLER')),
    delivered_at TIMESTAMPTZ NOT NULL,
    gross NUMERIC(14,2) NOT NULL,
    refunded NUMERIC(14,2) NOT NULL DEFAULT 0,
    commission NUMERIC(14,2) NOT NULL,
    net NUMERIC(14,2) NOT NULL,
    status VARCHAR(10) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','RELEASED'))
);
CREATE INDEX ix_payout_lines_payout ON payout_lines (payout_id);

-- BR-24 double-payment guard (§21.1): an order's store share is in at most one active payout.
CREATE UNIQUE INDEX ux_payout_line_active_order
    ON payout_lines (store_id, order_id) WHERE status = 'ACTIVE';

-- Feature 68: an audit row on every admin action (settings, account review, create, paid, cancel).
CREATE TABLE payout_audit (
    id UUID PRIMARY KEY,
    actor_id UUID NOT NULL,
    action VARCHAR(40) NOT NULL,
    target_id UUID,
    detail JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_payout_audit_target ON payout_audit (target_id, created_at DESC);
