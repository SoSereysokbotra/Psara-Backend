-- support-service schema (P12-T1): spec §6.2 (support_cases, support_messages) with the §21.1 columns and indexes.
-- Columns and constraints beyond the spec DDL are marked; each one is explained in DATA_MODEL.md and open-questions
-- Q-107..Q-111. disputes and dispute_notes are not created: no P12 endpoint reads or writes them (Q-10).

CREATE TABLE support_cases (
    id             UUID PRIMARY KEY,
    legacy_id      VARCHAR(24) UNIQUE,
    store_id       UUID         NOT NULL,
    seller_user_id UUID         NOT NULL,
    case_number    VARCHAR(40)  NOT NULL UNIQUE,
    subject        VARCHAR(200) NOT NULL,
    category       VARCHAR(30)  NOT NULL
        CHECK (category IN ('ORDER', 'MODERATION', 'BILLING', 'ADVERTISEMENT', 'TECHNICAL', 'OTHER')),   -- §19.3 enum
    description    TEXT         NOT NULL,
    priority       VARCHAR(20)  NOT NULL DEFAULT 'MEDIUM'
        CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'URGENT')),                                         -- §19.3 enum
    status         VARCHAR(30)  NOT NULL DEFAULT 'OPEN'
        CHECK (status IN ('DRAFT', 'OPEN', 'IN_PROGRESS', 'WAITING_FOR_SELLER', 'RESOLVED', 'CLOSED')),  -- §19.3 enum
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- §21.1: buyer and admin scope, and the resolution.
ALTER TABLE support_cases
    ADD COLUMN buyer_user_id UUID,
    ADD COLUMN order_id UUID,
    ADD COLUMN resolution TEXT,
    ADD COLUMN resolved_at TIMESTAMPTZ,
    ADD COLUMN resolved_by UUID;
CREATE INDEX ix_support_cases_store ON support_cases (store_id, status, created_at DESC);
CREATE INDEX ix_support_cases_buyer ON support_cases (buyer_user_id, created_at DESC);
-- The admin queue lists every case, newest activity first (Q-107).
CREATE INDEX ix_support_cases_updated ON support_cases (updated_at DESC, id DESC);

CREATE TABLE support_messages (
    id             UUID PRIMARY KEY,
    case_id        UUID         NOT NULL REFERENCES support_cases (id) ON DELETE CASCADE,
    sender_user_id UUID,
    sender_role    VARCHAR(20)  NOT NULL
        CHECK (sender_role IN ('SELLER', 'ADMIN', 'SUPPORT', 'BUYER')),   -- legacy roles plus BUYER (Q-108)
    sender_name    VARCHAR(160) NOT NULL,
    text           TEXT         NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_support_messages_case ON support_messages (case_id, created_at, id);

-- CASE-YYYY-NNNN: the legacy number was "count of all cases + 1", which two concurrent requests could share.
-- A sequence keeps the format and never repeats; the legacy migration moves it past the highest legacy number.
CREATE SEQUENCE support_case_number_seq START WITH 1 INCREMENT BY 1;
