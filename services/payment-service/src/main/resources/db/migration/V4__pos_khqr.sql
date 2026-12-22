-- P11-T10: POS KHQR transactions (§5.12 pos_khqr_transactions, created in V2). pos-service builds a Bakong
-- KHQR itself or asks for a PayWay one; either way the transaction is kept here (P11 §2.3, Q-103).
ALTER TABLE pos_khqr_transactions
    ADD COLUMN mode VARCHAR(10) NOT NULL DEFAULT 'BAKONG' CHECK (mode IN ('BAKONG', 'PAYWAY')),
    ADD COLUMN deeplink TEXT,
    ADD COLUMN expires_at TIMESTAMPTZ,
    ADD COLUMN confirmed_by VARCHAR(20) CHECK (confirmed_by IN ('GATEWAY', 'MANUAL', 'SIMULATED')),
    ADD CONSTRAINT ck_pos_khqr_status CHECK (status IN ('PENDING', 'PAID', 'EXPIRED'));

CREATE INDEX ix_pos_khqr_store ON pos_khqr_transactions (store_id, created_at DESC);
