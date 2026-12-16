package dev.khmercraft.catalog.migration;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Upserts migrated rows. A row that is already as it should be is not touched, so a second run changes nothing. */
final class LegacyProductWriter {

    private static final String COLUMNS = """
            store_id, seller_user_id, seller_name, store_name, name, slug, description, price,
            compare_at_price, category, subcategory, store_category_id, store_subcategory_id, location,
            image_url, thumbnail_url, status, rating, review_count, stock, sold_count, warehouse_id,
            created_at, updated_at""";
    private static final String EXCLUDED = COLUMNS.replaceAll("(\\w+)", "EXCLUDED.$1");
    private static final String CURRENT = COLUMNS.replaceAll("(\\w+)", "p.$1");

    private static final String UPSERT_PRODUCT = """
            INSERT INTO products AS p (id, legacy_id, %s)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (legacy_id) DO UPDATE SET (%s) = (%s)
            WHERE (%s) IS DISTINCT FROM (%s)
            """.formatted(COLUMNS, COLUMNS, EXCLUDED, CURRENT, EXCLUDED);

    private final JdbcTemplate jdbc;

    LegacyProductWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return whether any row was inserted, updated or deleted */
    boolean write(LegacyProduct product) {
        int changes = jdbc.update(UPSERT_PRODUCT,
                product.id(), product.legacyId(), product.storeId(), product.sellerUserId(), product.sellerName(),
                product.storeName(), product.name(), product.slug(), product.description(), product.price(),
                product.compareAtPrice(), product.category(), product.subcategory(), product.storeCategoryId(),
                product.storeSubcategoryId(), product.location(), product.imageUrl(), product.thumbnailUrl(),
                product.status().name(), product.rating(), product.reviewCount(), product.stock(),
                product.soldCount(), product.warehouseId(), utc(product.createdAt()), utc(product.updatedAt()));
        UUID productId = jdbc.queryForObject(
                "SELECT id FROM products WHERE legacy_id = ?", UUID.class, product.legacyId());

        changes += deleteOthers("product_images", productId,
                product.images().stream().map(LegacyProduct.Image::id).toList());
        for (int i = 0; i < product.images().size(); i++) {
            LegacyProduct.Image image = product.images().get(i);
            changes += jdbc.update("""
                    INSERT INTO product_images AS i (id, product_id, url, sort_order) VALUES (?, ?, ?, ?)
                    ON CONFLICT (id) DO UPDATE SET url = EXCLUDED.url, sort_order = EXCLUDED.sort_order
                    WHERE (i.url, i.sort_order) IS DISTINCT FROM (EXCLUDED.url, EXCLUDED.sort_order)
                    """, image.id(), productId, image.url(), i);
        }
        changes += deleteOthers("product_variants", productId,
                product.variants().stream().map(LegacyProduct.Variant::id).toList());
        for (int i = 0; i < product.variants().size(); i++) {
            LegacyProduct.Variant variant = product.variants().get(i);
            changes += jdbc.update("""
                    INSERT INTO product_variants AS v (id, product_id, label, image_url, sort_order)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (id) DO UPDATE
                    SET label = EXCLUDED.label, image_url = EXCLUDED.image_url, sort_order = EXCLUDED.sort_order
                    WHERE (v.label, v.image_url, v.sort_order)
                        IS DISTINCT FROM (EXCLUDED.label, EXCLUDED.image_url, EXCLUDED.sort_order)
                    """, variant.id(), productId, variant.label(), variant.imageUrl(), i);
        }
        return changes > 0;
    }

    private int deleteOthers(String childTable, UUID productId, List<UUID> kept) {
        return jdbc.update("DELETE FROM " + childTable + " WHERE product_id = ? AND NOT (id = ANY (?))",
                productId, kept.toArray(UUID[]::new));
    }

    private static OffsetDateTime utc(Instant time) {
        return time.atOffset(ZoneOffset.UTC);
    }
}
