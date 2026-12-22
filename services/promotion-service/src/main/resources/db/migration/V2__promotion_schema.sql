-- promotion-service schema (P10-T1): spec §5.8, §6.2 (campaigns, slides), §21.8 (discounts).
-- Deviations, each recorded in docs/decisions/open-questions.md:
--   * enum CHECKs follow §19.2; campaign theme keeps the legacy lower-case values.
--   * stored image URLs are never data: URIs (A-15); uploads go through media-service.
--   * promotion_audit is a local support table for admin decisions (§21.5 audit rule, Q-91).

CREATE TABLE promotion_campaigns (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    title VARCHAR(200) NOT NULL,
    theme VARCHAR(40) NOT NULL DEFAULT 'pchum-ben'
        CHECK (theme IN ('pchum-ben','water-festival','khmer-new-year','local-pride','general')),
    kicker VARCHAR(80),
    description TEXT NOT NULL,
    banner_image_url TEXT CHECK (banner_image_url IS NULL OR banner_image_url NOT LIKE 'data:%'),
    start_date TIMESTAMPTZ NOT NULL,
    end_date TIMESTAMPTZ NOT NULL,
    is_free BOOLEAN NOT NULL DEFAULT TRUE,
    free_days INT NOT NULL DEFAULT 7 CHECK (free_days >= 0),
    daily_rate NUMERIC(14,2) NOT NULL DEFAULT 3 CHECK (daily_rate >= 0),
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','ARCHIVED','UPCOMING')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_promotion_campaigns_created ON promotion_campaigns (created_at DESC);

CREATE TABLE promotion_slides (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    is_house BOOLEAN NOT NULL DEFAULT FALSE,
    placement VARCHAR(20) NOT NULL DEFAULT 'BRAND_ADS' CHECK (placement IN ('HERO','BRAND_ADS')),
    sort_order INT NOT NULL DEFAULT 0,
    store_id UUID,
    store_name VARCHAR(160) NOT NULL,
    store_slug VARCHAR(180),
    seller_user_id UUID,
    campaign_id UUID REFERENCES promotion_campaigns (id) ON DELETE SET NULL,
    campaign_title VARCHAR(200),
    theme VARCHAR(40),
    badge VARCHAR(40),
    title VARCHAR(200) NOT NULL,
    subtitle VARCHAR(300),
    image_url TEXT CHECK (image_url IS NULL OR image_url NOT LIKE 'data:%'),
    target_type VARCHAR(20) NOT NULL DEFAULT 'STORE' CHECK (target_type IN ('STORE','PRODUCT')),
    target_id VARCHAR(120) NOT NULL,
    target_url TEXT NOT NULL,
    button_text VARCHAR(80),
    start_date TIMESTAMPTZ NOT NULL,
    end_date TIMESTAMPTZ NOT NULL,
    days INT NOT NULL CHECK (days >= 1),
    free_days INT NOT NULL DEFAULT 7 CHECK (free_days >= 0),
    billable_days INT NOT NULL DEFAULT 0 CHECK (billable_days >= 0),
    daily_rate NUMERIC(14,2) NOT NULL DEFAULT 0 CHECK (daily_rate >= 0),
    total_price NUMERIC(14,2) NOT NULL DEFAULT 0 CHECK (total_price >= 0),
    payment_id UUID,
    is_paid BOOLEAN NOT NULL DEFAULT FALSE,
    paid_at TIMESTAMPTZ,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING_APPROVAL'
        CHECK (status IN ('DRAFT','PENDING_APPROVAL','APPROVED','PAUSED','REJECTED','EXPIRED')),
    rejection_reason VARCHAR(500),
    reviewed_at TIMESTAMPTZ,
    reviewed_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (end_date > start_date),
    CHECK (is_house OR (store_id IS NOT NULL AND seller_user_id IS NOT NULL))
);
-- The homepage query: live slides of one carousel in display order.
CREATE INDEX ix_promotion_slides_live ON promotion_slides (placement, status, sort_order);
CREATE INDEX ix_promotion_slides_seller ON promotion_slides (seller_user_id, created_at DESC);
CREATE INDEX ix_promotion_slides_expiry ON promotion_slides (end_date) WHERE status IN ('APPROVED','PAUSED');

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

CREATE TABLE promotion_audit (
    id UUID PRIMARY KEY,
    actor_id UUID NOT NULL,
    action VARCHAR(40) NOT NULL,
    target_id UUID,
    detail JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_promotion_audit_target ON promotion_audit (target_id, created_at DESC);
