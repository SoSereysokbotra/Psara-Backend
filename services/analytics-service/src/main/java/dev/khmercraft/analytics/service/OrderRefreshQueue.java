package dev.khmercraft.analytics.service;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * {@code analytics_order_refresh}: orders whose facts must be read again from order-service (Q-117). Marking bumps the
 * version, so a mark that arrives while the order is being read survives the worker's {@link #done}.
 */
@Component
public class OrderRefreshQueue {

    /** One claimed order and the version the worker read it at. */
    public record Claim(UUID orderId, long version, int attempts) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public OrderRefreshQueue(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** In the consumer transaction: the order is due now. */
    public void mark(UUID orderId) {
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("""
                INSERT INTO analytics_order_refresh (order_id, version, due_at, attempts, updated_at) VALUES (?, 1, ?, 0, ?)
                ON CONFLICT (order_id) DO UPDATE SET version = analytics_order_refresh.version + 1, due_at = EXCLUDED.due_at,
                    attempts = 0, updated_at = EXCLUDED.updated_at""", orderId, now, now);
    }

    /** Leases due orders ({@code SKIP LOCKED}, so instances share the queue) and counts the attempt. */
    public List<Claim> claim(int batchSize, Duration lease) {
        Instant now = clock.instant();
        return jdbc.query("""
                UPDATE analytics_order_refresh SET due_at = ?, attempts = attempts + 1, updated_at = ?
                WHERE order_id IN (SELECT order_id FROM analytics_order_refresh WHERE due_at <= ?
                                   ORDER BY due_at, order_id LIMIT ? FOR UPDATE SKIP LOCKED)
                RETURNING order_id, version, attempts""",
                (rs, n) -> new Claim(rs.getObject("order_id", UUID.class), rs.getLong("version"), rs.getInt("attempts")),
                Timestamp.from(now.plus(lease)), Timestamp.from(now), Timestamp.from(now), batchSize);
    }

    /** Done, unless the order was marked again meanwhile. */
    public void done(Claim claim) {
        jdbc.update("DELETE FROM analytics_order_refresh WHERE order_id = ? AND version = ?", claim.orderId(), claim.version());
    }

    public void retry(Claim claim, Duration delay, String error) {
        Instant now = clock.instant();
        jdbc.update("""
                UPDATE analytics_order_refresh SET due_at = ?, last_error = ?, updated_at = ?
                WHERE order_id = ? AND version = ?""",
                Timestamp.from(now.plus(delay)), error.length() <= 1024 ? error : error.substring(0, 1024), Timestamp.from(now),
                claim.orderId(), claim.version());
    }
}
