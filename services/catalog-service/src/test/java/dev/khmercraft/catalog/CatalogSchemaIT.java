package dev.khmercraft.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.khmercraft.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

class CatalogSchemaIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void migrationsCreateTheCatalogTablesAndPlatformOutbox() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'catalog'",
                String.class);
        assertThat(tables).contains(
                "categories",
                "products",
                "product_images",
                "product_variants",
                "outbox_events",
                "idempotency_keys",
                "processed_events");
    }

    @Test
    void productMoneyAndStockConstraintsAreDatabaseEnforced() {
        UUID storeId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();

        assertThatThrownBy(() -> insertProduct(
                        "cat-zero-price", "Zero Price", "zero-price",
                        storeId, sellerId, "Angkor Silk", "Weaving",
                        BigDecimal.ZERO, 1))
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> insertProduct(
                        "cat-negative-stock", "Negative Stock", "negative-stock",
                        storeId, sellerId, "Angkor Silk", "Weaving",
                        BigDecimal.ONE, -1))
                .isInstanceOf(DataAccessException.class);
    }

    private void insertProduct(
            String legacyId,
            String name,
            String slug,
            UUID storeId,
            UUID sellerId,
            String sellerName,
            String category,
            BigDecimal price,
            int stock) {
        jdbcTemplate.update("""
                INSERT INTO products
                    (id, legacy_id, store_id, seller_user_id, seller_name, store_name,
                     name, slug, description, price, category, subcategory, location,
                     image_url, thumbnail_url, status, rating, review_count, stock,
                     sold_count)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, '', ?, ?, 'Silk', 'Siem Reap',
                        'https://cdn.khmercraft.dev/test.webp',
                        'https://cdn.khmercraft.dev/test-thumb.webp',
                        'ACTIVE', 4.5, 0, ?, 0)
                """,
                UUID.randomUUID(), legacyId, storeId, sellerId, sellerName,
                "Angkor Silk Studio", name, slug, price, category, stock);
    }
}
