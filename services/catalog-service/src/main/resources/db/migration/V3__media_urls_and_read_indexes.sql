-- A-15: an image column holds a URL, never the image itself.
ALTER TABLE products
    ADD CONSTRAINT ck_products_image_not_inline CHECK (image_url !~* '^\s*data:'),
    ADD CONSTRAINT ck_products_thumbnail_not_inline CHECK (thumbnail_url !~* '^\s*data:');
ALTER TABLE product_images
    ADD CONSTRAINT ck_product_images_url_not_inline CHECK (url !~* '^\s*data:'),
    ADD CONSTRAINT ck_product_images_thumbnail_not_inline CHECK (thumbnail_url !~* '^\s*data:');
ALTER TABLE product_variants
    ADD CONSTRAINT ck_product_variants_image_not_inline CHECK (image_url !~* '^\s*data:');

-- Product detail reads both child tables by product.
CREATE INDEX ix_product_images_product ON product_images (product_id, sort_order);
CREATE INDEX ix_product_variants_product ON product_variants (product_id, sort_order);

-- BR-40 searches lower(column) LIKE '%term%' on four columns; the V2 index on plain name cannot serve it.
DROP INDEX ix_products_name_trgm;
CREATE INDEX ix_products_search_trgm ON products USING GIN (
    lower(name) public.gin_trgm_ops,
    lower(description) public.gin_trgm_ops,
    lower(category) public.gin_trgm_ops,
    lower(seller_name) public.gin_trgm_ops);

-- The BR-39 and BR-42 orders.
CREATE INDEX ix_products_price ON products (status, price, id);
CREATE INDEX ix_products_popular ON products (status, sold_count DESC, rating DESC, id);
CREATE INDEX ix_products_rating ON products (status, rating DESC, review_count DESC, id);
