package dev.khmercraft.notification.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Facts copied from events so a notification can be addressed without calling another service (A-5): store
 * owners, the buyer and number of each order, and the store and buyer of each support case.
 */
@Component
public class ReadModels {

    public record OrderFacts(UUID buyerId, String orderNumber) {
    }

    public record CaseFacts(UUID storeId, UUID buyerId) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ReadModels(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** The latest owner wins; store.updated.v1 and a lookup both refresh it. */
    public void rememberStoreOwner(UUID storeId, UUID ownerId) {
        jdbc.update("""
                INSERT INTO notification_store_owners (store_id, owner_id, updated_at) VALUES (?, ?, ?)
                ON CONFLICT (store_id) DO UPDATE SET owner_id = EXCLUDED.owner_id, updated_at = EXCLUDED.updated_at""",
                storeId, ownerId, now());
    }

    public Optional<UUID> storeOwner(UUID storeId) {
        List<UUID> found = jdbc.queryForList(
                "SELECT owner_id FROM notification_store_owners WHERE store_id = ?", UUID.class, storeId);
        return found.stream().findFirst();
    }

    public void rememberOrder(UUID orderId, UUID buyerId, String orderNumber) {
        jdbc.update("""
                INSERT INTO notification_orders (order_id, buyer_id, order_number, created_at) VALUES (?, ?, ?, ?)
                ON CONFLICT (order_id) DO NOTHING""", orderId, buyerId, orderNumber, now());
    }

    public Optional<OrderFacts> order(UUID orderId) {
        return jdbc.query("SELECT buyer_id, order_number FROM notification_orders WHERE order_id = ?",
                (rs, row) -> new OrderFacts(rs.getObject("buyer_id", UUID.class), rs.getString("order_number")), orderId)
                .stream().findFirst();
    }

    public void rememberCase(UUID caseId, UUID storeId, UUID buyerId, String subject) {
        jdbc.update("""
                INSERT INTO notification_support_cases (case_id, store_id, buyer_id, subject, created_at) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (case_id) DO NOTHING""", caseId, storeId, buyerId, subject, now());
    }

    public Optional<CaseFacts> supportCase(UUID caseId) {
        return jdbc.query("SELECT store_id, buyer_id FROM notification_support_cases WHERE case_id = ?",
                (rs, row) -> new CaseFacts(rs.getObject("store_id", UUID.class), rs.getObject("buyer_id", UUID.class)), caseId)
                .stream().findFirst();
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }
}
