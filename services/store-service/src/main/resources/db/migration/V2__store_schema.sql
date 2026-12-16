-- Spec §6.2 store-service and §21.8. store_followers is not created: no follow feature exists (Q-07).
CREATE TABLE stores (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    user_id UUID NOT NULL UNIQUE,
    store_name VARCHAR(160) NOT NULL,
    slug VARCHAR(180) NOT NULL UNIQUE,
    store_description TEXT,
    store_tagline VARCHAR(160),
    announcement VARCHAR(120),
    theme VARCHAR(20) NOT NULL DEFAULT 'FOREST'
        CHECK (theme IN ('FOREST','CLAY','GOLD','MIDNIGHT')),
    appearance JSONB,
    show_contact BOOLEAN NOT NULL DEFAULT FALSE,
    -- Not in §6.2, but the store shape carries it and §20.7 lets a seller set it (Q-67).
    featured_product_ids JSONB NOT NULL DEFAULT '[]',
    avatar_url TEXT,
    cover_urls JSONB NOT NULL DEFAULT '[]',
    subscription_plan VARCHAR(20) NOT NULL DEFAULT 'STARTER'
        CHECK (subscription_plan IN ('STARTER','STANDARD','PREMIUM')),
    plan_expires_at TIMESTAMPTZ,
    payment_method VARCHAR(20) CHECK (payment_method IN ('ABA','STRIPE','FREE')),
    onboarding_status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (onboarding_status IN ('PENDING','COMPLETED')),
    location VARCHAR(160),
    phone_number VARCHAR(30),
    verification_status VARCHAR(20) NOT NULL DEFAULT 'UNVERIFIED'
        CHECK (verification_status IN ('UNVERIFIED','PENDING','VERIFIED')),
    verified_at TIMESTAMPTZ,
    category VARCHAR(80),
    pos_khqr JSONB,
    rating NUMERIC(2,1) NOT NULL DEFAULT 0 CHECK (rating >= 0 AND rating <= 5),
    review_count INT NOT NULL DEFAULT 0 CHECK (review_count >= 0),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- A-15: an image column holds a URL, never the image itself.
    CONSTRAINT ck_stores_avatar_not_inline CHECK (avatar_url !~* '^\s*data:'),
    CONSTRAINT ck_stores_covers_not_inline CHECK (cover_urls::text !~* '"\s*data:')
);
CREATE INDEX ix_stores_verification ON stores (verification_status);
CREATE INDEX ix_stores_rating ON stores (rating DESC);
CREATE INDEX ix_stores_directory ON stores (onboarding_status, created_at DESC, id);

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
CREATE INDEX ix_applications_user ON seller_applications (user_id, status);

CREATE TABLE store_categories (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    name VARCHAR(80) NOT NULL,
    slug VARCHAR(100) NOT NULL,
    description VARCHAR(500),
    image_url TEXT CONSTRAINT ck_store_categories_image_not_inline CHECK (image_url !~* '^\s*data:'),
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
    legacy_id VARCHAR(24) UNIQUE,
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    name VARCHAR(100) NOT NULL,
    slug VARCHAR(120) NOT NULL,
    description VARCHAR(1000),
    cover_image TEXT CONSTRAINT ck_store_collections_cover_not_inline CHECK (cover_image !~* '^\s*data:'),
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
    legacy_id VARCHAR(24) UNIQUE,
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

-- §5.2 without operating_hours: store_hours (§21.8) holds them (Q-67).
CREATE TABLE store_settings (
    store_id UUID PRIMARY KEY REFERENCES stores(id) ON DELETE CASCADE,
    pickup_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    delivery_options JSONB NOT NULL DEFAULT '[]',
    notification_preferences JSONB NOT NULL DEFAULT '{}'
);

CREATE TABLE store_hours (
    store_id UUID NOT NULL REFERENCES stores(id) ON DELETE CASCADE,
    weekday  SMALLINT NOT NULL CHECK (weekday BETWEEN 0 AND 6),
    opens    TIME,
    closes   TIME,
    closed   BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (store_id, weekday)
);
