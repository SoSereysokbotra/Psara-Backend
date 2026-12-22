package dev.khmercraft.analytics.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * {@code dim_store}, {@code dim_product} and {@code fact_users}, kept from events only (A-5). The latest event wins;
 * a field an event does not carry keeps its value. Runs in the caller's transaction.
 */
@Component
public class Dimensions {

    static final String DEFAULT_PLAN = "FREE";
    static final String NO_CATEGORY = "UNCATEGORIZED";

    private final JdbcTemplate jdbc;

    public Dimensions(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** {@code store.created.v1}: a new store starts on the free plan (store-service's default). */
    public void storeCreated(UUID storeId, UUID ownerId, String name, Instant at) {
        jdbc.update("""
                INSERT INTO dim_store (store_id, store_name, owner_id, plan, created_at) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (store_id) DO UPDATE SET store_name = EXCLUDED.store_name, owner_id = EXCLUDED.owner_id""",
                storeId, clip(name, 160), ownerId, DEFAULT_PLAN, Timestamp.from(at));
    }

    /** {@code store.updated.v1}: name, owner and plan; the first {@code VERIFIED} status sets {@code verified_at}. */
    public void storeUpdated(UUID storeId, UUID ownerId, String name, String plan, String verification, Instant at) {
        Timestamp verifiedAt = "VERIFIED".equals(verification) ? Timestamp.from(at) : null;
        jdbc.update("""
                INSERT INTO dim_store (store_id, store_name, owner_id, plan, created_at, verified_at) VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (store_id) DO UPDATE SET store_name = EXCLUDED.store_name, owner_id = EXCLUDED.owner_id,
                    plan = EXCLUDED.plan,
                    verified_at = CASE WHEN EXCLUDED.verified_at IS NULL THEN NULL
                                       ELSE COALESCE(dim_store.verified_at, EXCLUDED.verified_at) END""",
                storeId, clip(name, 160), ownerId, plan == null || plan.isBlank() ? DEFAULT_PLAN : clip(plan, 20),
                Timestamp.from(at), verifiedAt);
    }

    /** {@code product.created.v1} and {@code product.archived.v1} carry the whole product. */
    public void product(UUID productId, UUID storeId, String name, String category, String status, Integer stock,
            Instant at) {
        jdbc.update("""
                INSERT INTO dim_product (product_id, store_id, name, category, status, created_at, stock)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (product_id) DO UPDATE SET store_id = EXCLUDED.store_id, name = EXCLUDED.name,
                    category = EXCLUDED.category, status = EXCLUDED.status, stock = EXCLUDED.stock""",
                productId, storeId, clip(name, 200), category == null || category.isBlank() ? NO_CATEGORY : clip(category, 80),
                clip(status, 20), Timestamp.from(at), stock);
    }

    /** {@code stock.decremented.v1} / {@code stock.restored.v1}: the new stock of a product already known. */
    public void stock(UUID productId, int newStock) {
        jdbc.update("UPDATE dim_product SET stock = ? WHERE product_id = ?", newStock, productId);
    }

    public void userRegistered(UUID userId, String role, Instant at) {
        jdbc.update("""
                INSERT INTO fact_users (user_id, role, registered_at, status) VALUES (?, ?, ?, 'ACTIVE')
                ON CONFLICT (user_id) DO UPDATE SET role = EXCLUDED.role""", userId, clip(role, 20), Timestamp.from(at));
    }

    /** {@code user.suspended.v1}; a user registered before analytics ran is not counted (Q-120). */
    public void userSuspended(UUID userId) {
        jdbc.update("UPDATE fact_users SET status = 'SUSPENDED' WHERE user_id = ?", userId);
    }

    private static String clip(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }
}
