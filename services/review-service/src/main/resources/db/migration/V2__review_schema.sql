-- Spec §6.2 review-service schema (Q-06: single seller_response & is_flagged in v1).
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
    url TEXT NOT NULL,
    CONSTRAINT ck_review_images_not_inline CHECK (url !~* '^\s*data:')
);
