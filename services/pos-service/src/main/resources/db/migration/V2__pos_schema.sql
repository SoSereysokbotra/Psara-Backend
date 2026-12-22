-- pos-service schema (P11-T1): spec §6.2 (registers, shifts) and §21.4 (cash movements, sales, refunds).
-- Columns beyond the spec DDL are marked; each one is explained in DATA_MODEL.md and open-questions Q-101..Q-106.

CREATE TABLE pos_registers (
    id                 UUID PRIMARY KEY,
    legacy_id          VARCHAR(24),                                    -- migration traceability
    store_id           UUID         NOT NULL,
    name               VARCHAR(80)  NOT NULL,
    register_number    VARCHAR(40)  NOT NULL,
    location           VARCHAR(120),
    status             VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'INACTIVE', 'MAINTENANCE')),
    current_shift_id   UUID,
    current_cashier_id UUID,
    settings           JSONB        NOT NULL DEFAULT '{}',
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (store_id, register_number)
);
CREATE UNIQUE INDEX ux_pos_registers_legacy ON pos_registers (legacy_id) WHERE legacy_id IS NOT NULL;

CREATE TABLE pos_shifts (
    id             UUID PRIMARY KEY,
    legacy_id      VARCHAR(24),                                        -- migration traceability
    store_id       UUID          NOT NULL,
    seller_user_id UUID          NOT NULL,
    register_id    UUID,
    register_name  VARCHAR(80),
    cashier_id     UUID          NOT NULL,
    cashier_name   VARCHAR(160)  NOT NULL,
    status         VARCHAR(20)   NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'CLOSED')),
    opened_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    closed_at      TIMESTAMPTZ,
    starting_cash  NUMERIC(14,2) NOT NULL DEFAULT 0,
    cash_sales     NUMERIC(14,2) NOT NULL DEFAULT 0,
    khqr_sales     NUMERIC(14,2) NOT NULL DEFAULT 0,
    total_sales    NUMERIC(14,2) NOT NULL DEFAULT 0,
    cash_in        NUMERIC(14,2) NOT NULL DEFAULT 0,
    cash_out       NUMERIC(14,2) NOT NULL DEFAULT 0,
    refunds_total  NUMERIC(14,2) NOT NULL DEFAULT 0,
    returns_count  INT           NOT NULL DEFAULT 0,
    voids_count    INT           NOT NULL DEFAULT 0,
    expected_cash  NUMERIC(14,2) NOT NULL DEFAULT 0,
    actual_cash    NUMERIC(14,2),
    variance       NUMERIC(14,2),
    notes          VARCHAR(500),
    version        BIGINT        NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_open_shift_register ON pos_shifts (register_id) WHERE status = 'OPEN';
CREATE UNIQUE INDEX ux_pos_shifts_legacy ON pos_shifts (legacy_id) WHERE legacy_id IS NOT NULL;
CREATE INDEX ix_pos_shifts_store ON pos_shifts (store_id, opened_at DESC);

CREATE TABLE pos_cash_movements (
    id           UUID PRIMARY KEY,
    shift_id     UUID          NOT NULL REFERENCES pos_shifts(id) ON DELETE CASCADE,
    type         VARCHAR(12)   NOT NULL CHECK (type IN ('IN', 'OUT', 'ADJUSTMENT')),
    amount       NUMERIC(14,2) NOT NULL CHECK (amount > 0),
    reason       VARCHAR(300)  NOT NULL,
    created_by   UUID          NOT NULL,
    cashier_name VARCHAR(160),                                         -- §5.12; legacy shows it
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_pos_cash_movements_shift ON pos_cash_movements (shift_id, created_at);

CREATE TABLE pos_orders (
    id              UUID PRIMARY KEY,
    order_number    VARCHAR(40)   NOT NULL UNIQUE,
    store_id        UUID          NOT NULL,
    seller_user_id  UUID          NOT NULL,
    register_id     UUID          NOT NULL,
    register_name   VARCHAR(80),                                       -- receipt snapshot
    shift_id        UUID          NOT NULL,
    cashier_id      UUID          NOT NULL,
    cashier_name    VARCHAR(160)  NOT NULL,
    payment_method  VARCHAR(20)   NOT NULL CHECK (payment_method IN ('POS_CASH', 'POS_KHQR')),
    payment_status  VARCHAR(10)   NOT NULL DEFAULT 'PAID'              -- POS-4: a KHQR sale waits for payment
        CHECK (payment_status IN ('PENDING', 'PAID')),
    paid_at         TIMESTAMPTZ,
    subtotal        NUMERIC(14,2) NOT NULL,
    discount_amount NUMERIC(14,2) NOT NULL DEFAULT 0,
    discount_code   VARCHAR(40),                                       -- §20.10 request field, kept for the record
    tax_amount      NUMERIC(14,2) NOT NULL DEFAULT 0,                  -- §20.10 request field; part of the total
    total_amount    NUMERIC(14,2) NOT NULL,
    cash_received   NUMERIC(14,2),
    change_due      NUMERIC(14,2),
    khqr_tran_id    VARCHAR(64),
    customer_name   VARCHAR(160),                                      -- §20.10 request fields
    customer_phone  VARCHAR(30),
    customer_id     UUID,
    note            VARCHAR(500),
    is_voided       BOOLEAN       NOT NULL DEFAULT FALSE,
    void_reason     VARCHAR(500),
    voided_at       TIMESTAMPTZ,
    voided_by       UUID,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_pos_orders_shift ON pos_orders (shift_id, created_at DESC);
CREATE INDEX ix_pos_orders_store ON pos_orders (store_id, created_at DESC);
CREATE UNIQUE INDEX ux_pos_orders_khqr_tran ON pos_orders (khqr_tran_id) WHERE khqr_tran_id IS NOT NULL;

CREATE TABLE pos_order_lines (
    id           UUID PRIMARY KEY,
    order_id     UUID          NOT NULL REFERENCES pos_orders(id) ON DELETE CASCADE,
    product_id   UUID          NOT NULL,
    product_name VARCHAR(200)  NOT NULL,
    quantity     INT           NOT NULL CHECK (quantity > 0),
    unit_price   NUMERIC(14,2) NOT NULL,
    line_total   NUMERIC(14,2) NOT NULL
);
CREATE INDEX ix_pos_order_lines_order ON pos_order_lines (order_id);

CREATE TABLE pos_refunds (
    id            UUID PRIMARY KEY,
    refund_number VARCHAR(40)   NOT NULL UNIQUE,                       -- §5.12; legacy refundNumber
    order_id      UUID          NOT NULL REFERENCES pos_orders(id),
    store_id      UUID          NOT NULL,
    shift_id      UUID          NOT NULL,
    amount        NUMERIC(14,2) NOT NULL CHECK (amount > 0),
    reason        VARCHAR(500)  NOT NULL,
    refund_method VARCHAR(20)   NOT NULL CHECK (refund_method IN ('CASH', 'KHQR', 'STORE_CREDIT')),
    status        VARCHAR(20)   NOT NULL DEFAULT 'COMPLETED'
        CHECK (status IN ('COMPLETED', 'REJECTED')),
    created_by    UUID          NOT NULL,
    cashier_name  VARCHAR(160)  NOT NULL,                              -- §5.12; legacy cashierName
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_pos_refund_completed ON pos_refunds (order_id)
    WHERE status = 'COMPLETED';
CREATE INDEX ix_pos_refunds_store ON pos_refunds (store_id, created_at DESC);

CREATE TABLE pos_refund_lines (
    id                  UUID PRIMARY KEY,
    refund_id           UUID          NOT NULL REFERENCES pos_refunds(id) ON DELETE CASCADE,
    product_id          UUID          NOT NULL,
    product_name        VARCHAR(200)  NOT NULL,                        -- legacy refund item
    quantity            INT           NOT NULL CHECK (quantity > 0),
    line_total          NUMERIC(14,2) NOT NULL,
    return_to_inventory BOOLEAN       NOT NULL DEFAULT TRUE            -- legacy refund item
);

-- The store's own Bakong account for KHQR (§20.10 khqr/settings). Legacy kept it on the store as posKhqr;
-- only the POS reads it, so pos-service owns it (Q-103).
CREATE TABLE pos_khqr_settings (
    store_id          UUID PRIMARY KEY,
    bakong_account_id VARCHAR(48) NOT NULL,
    merchant_name     VARCHAR(25) NOT NULL,
    city              VARCHAR(15),
    updated_by        UUID,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);
