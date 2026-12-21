CREATE TABLE payment_intents (
    id UUID PRIMARY KEY,
    order_id UUID,
    subscription_id UUID,
    promotion_slide_id UUID,
    buyer_id UUID,
    idempotency_key VARCHAR(120) NOT NULL UNIQUE,
    amount NUMERIC(14,2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'USD',
    method VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','PAID','FAILED','EXPIRED','REFUNDED')),
    expires_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_payment_intents_order ON payment_intents (order_id);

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
    currency VARCHAR(3) NOT NULL DEFAULT 'USD',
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
CREATE INDEX ix_refunds_payment ON refunds (payment_id, created_at DESC);

CREATE TABLE subscription_payments (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    store_id UUID NOT NULL,
    user_id UUID NOT NULL,
    plan VARCHAR(20) NOT NULL CHECK (plan IN ('STANDARD','PREMIUM')),
    amount NUMERIC(14,2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'USD',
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

CREATE TABLE store_subscriptions (
    store_id UUID PRIMARY KEY,
    store_name VARCHAR(160),
    plan VARCHAR(20) NOT NULL DEFAULT 'STARTER' CHECK (plan IN ('STARTER','STANDARD','PREMIUM')),
    expires_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE plan_prices (
    plan VARCHAR(20) PRIMARY KEY CHECK (plan IN ('STANDARD','PREMIUM')),
    amount NUMERIC(14,2) NOT NULL CHECK (amount > 0),
    period_days INT NOT NULL DEFAULT 30,
    active BOOLEAN NOT NULL DEFAULT TRUE
);

INSERT INTO plan_prices (plan, amount, period_days, active) VALUES
    ('STANDARD', 12.00, 30, TRUE),
    ('PREMIUM', 29.00, 30, TRUE);

CREATE TABLE pos_khqr_transactions (
    id UUID PRIMARY KEY,
    store_id UUID NOT NULL,
    tran_id VARCHAR(40) NOT NULL UNIQUE,
    amount NUMERIC(14,2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'USD',
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    qr_string TEXT,
    paid_at TIMESTAMPTZ,
    raw_payload JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
