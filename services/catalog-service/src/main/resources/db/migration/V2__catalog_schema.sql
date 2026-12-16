CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public;

CREATE TABLE categories (
    id UUID PRIMARY KEY,
    parent_id UUID REFERENCES categories(id),
    slug VARCHAR(120) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    sort_order INT NOT NULL DEFAULT 0,
    visible BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE products (
    id UUID PRIMARY KEY,
    legacy_id VARCHAR(24) UNIQUE,
    store_id UUID NOT NULL,
    seller_user_id UUID NOT NULL,
    seller_name VARCHAR(160) NOT NULL,
    store_name VARCHAR(160),
    name VARCHAR(200) NOT NULL,
    slug VARCHAR(220) NOT NULL UNIQUE,
    description VARCHAR(4000) NOT NULL DEFAULT '',
    price NUMERIC(14,2) NOT NULL CHECK (price > 0),
    compare_at_price NUMERIC(14,2) CHECK (compare_at_price > 0),
    category VARCHAR(120) NOT NULL,
    subcategory VARCHAR(120),
    store_category_id UUID,
    store_subcategory_id UUID,
    location VARCHAR(160),
    image_url TEXT,
    thumbnail_url TEXT,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE','DRAFT','ARCHIVED')),
    rating NUMERIC(2,1) NOT NULL DEFAULT 0 CHECK (rating >= 0 AND rating <= 5),
    review_count INT NOT NULL DEFAULT 0 CHECK (review_count >= 0),
    stock INT NOT NULL DEFAULT 0 CHECK (stock >= 0),
    sold_count INT NOT NULL DEFAULT 0 CHECK (sold_count >= 0),
    warehouse_id UUID,
    search_vector TSVECTOR,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_products_list ON products (status, created_at DESC);
CREATE INDEX ix_products_category ON products (category, subcategory);
CREATE INDEX ix_products_store ON products (store_id, status);
CREATE INDEX ix_products_seller ON products (seller_user_id, status);
CREATE INDEX ix_products_search ON products USING GIN (search_vector);
CREATE INDEX ix_products_name_trgm ON products USING GIN (name gin_trgm_ops);

CREATE TABLE product_images (
    id UUID PRIMARY KEY,
    product_id UUID NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    url TEXT NOT NULL,
    thumbnail_url TEXT,
    sort_order INT NOT NULL DEFAULT 0
);

CREATE TABLE product_variants (
    id UUID PRIMARY KEY,
    product_id UUID NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    label VARCHAR(120) NOT NULL,
    image_url TEXT NOT NULL,
    sort_order INT NOT NULL DEFAULT 0
);

CREATE OR REPLACE FUNCTION catalog.update_product_search_vector()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    NEW.search_vector :=
        to_tsvector('simple',
            coalesce(NEW.name, '') || ' ' ||
            coalesce(NEW.description, '') || ' ' ||
            coalesce(NEW.category, '') || ' ' ||
            coalesce(NEW.subcategory, '') || ' ' ||
            coalesce(NEW.seller_name, '') || ' ' ||
            coalesce(NEW.store_name, ''));
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_products_search_vector
BEFORE INSERT OR UPDATE OF name, description, category, subcategory, seller_name, store_name
ON products
FOR EACH ROW EXECUTE FUNCTION catalog.update_product_search_vector();
