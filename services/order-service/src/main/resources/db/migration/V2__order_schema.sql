-- Order service schema (spec §6.2, §21, P5-T1).
-- Platform tables (outbox_events, idempotency_keys, processed_events) come from V1.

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
