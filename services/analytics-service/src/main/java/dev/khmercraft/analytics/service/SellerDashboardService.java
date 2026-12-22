package dev.khmercraft.analytics.service;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * The seller dashboard (P12-T9, §20.16), cached per store for 30 s. Every figure comes from the local read model, so
 * no remote call can slow it; the payout balance has no internal endpoint yet and is reported degraded (Q-120).
 */
@Service
public class SellerDashboardService {

    static final int RECENT_ORDERS = 5;
    static final int LOW_STOCK_ROWS = 10;

    public record LowStock(UUID productId, String name, int stock) {
    }

    public record RecentOrder(UUID orderId, String orderNumber, String status, String channel, BigDecimal total,
            Instant orderedAt) {
    }

    public record Dashboard(UUID storeId, BigDecimal salesToday, BigDecimal sales30d, Map<String, Long> ordersByStatus,
            List<LowStock> lowStock, List<RecentOrder> recentOrders, BigDecimal balance, List<String> degraded) {
    }

    private record Cached(Dashboard dashboard, Instant expiresAt) {
    }

    private final JdbcTemplate jdbc;
    private final StoreAccess access;
    private final Clock clock;
    private final Duration cacheTtl;
    private final int lowStockThreshold;
    private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();

    public SellerDashboardService(JdbcTemplate jdbc, StoreAccess access, Clock clock,
            @Value("${khmercraft.analytics.dashboard.cache-ttl:30s}") Duration cacheTtl,
            @Value("${khmercraft.analytics.dashboard.low-stock-threshold:5}") int lowStockThreshold) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
        this.cacheTtl = cacheTtl;
        this.lowStockThreshold = lowStockThreshold;
    }

    public Dashboard dashboard(UUID callerId) {
        UUID storeId = access.storeOf(callerId);
        Instant now = clock.instant();
        Cached cached = cache.get(storeId);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return cached.dashboard();
        }
        Dashboard fresh = build(storeId, now);
        cache.put(storeId, new Cached(fresh, now.plus(cacheTtl)));
        return fresh;
    }

    // TODO(decision): Q-120 — sales are gross of this store's lines that are not cancelled or voided; order counts by
    // status cover the last 30 days; low stock is an active product at or under the threshold.
    private Dashboard build(UUID storeId, Instant now) {
        Timestamp today = Timestamp.from(SellerAnalyticsService.startOfToday(clock));
        Timestamp since30d = Timestamp.from(now.minus(Duration.ofDays(30)));
        Map<String, BigDecimal> sales = jdbc.queryForObject("SELECT "
                + "coalesce(sum(gross) FILTER (WHERE ordered_at >= ?), 0) AS today, coalesce(sum(gross), 0) AS d30 "
                + "FROM fact_sales WHERE store_id = ? AND ordered_at >= ? AND " + SellerAnalyticsService.NOT_COUNTED,
                (rs, n) -> Map.of("today", rs.getBigDecimal("today"), "d30", rs.getBigDecimal("d30")),
                today, storeId, since30d);
        Map<String, Long> byStatus = new LinkedHashMap<>();
        jdbc.query("""
                SELECT status, count(DISTINCT order_id) AS orders FROM fact_sales
                WHERE store_id = ? AND ordered_at >= ? GROUP BY status ORDER BY status""",
                rs -> {
                    byStatus.put(rs.getString("status"), rs.getLong("orders"));
                }, storeId, since30d);
        List<LowStock> lowStock = jdbc.query("""
                SELECT product_id, name, stock FROM dim_product
                WHERE store_id = ? AND status = 'ACTIVE' AND stock IS NOT NULL AND stock <= ?
                ORDER BY stock, name, product_id LIMIT ?""",
                (rs, n) -> new LowStock(rs.getObject("product_id", UUID.class), rs.getString("name"), rs.getInt("stock")),
                storeId, lowStockThreshold, LOW_STOCK_ROWS);
        List<RecentOrder> recent = jdbc.query("""
                SELECT order_id, max(order_number) AS order_number, max(status) AS status, max(channel) AS channel,
                       sum(gross) AS total, max(ordered_at) AS ordered_at
                FROM fact_sales WHERE store_id = ? GROUP BY order_id ORDER BY max(ordered_at) DESC, order_id LIMIT ?""",
                (rs, n) -> new RecentOrder(rs.getObject("order_id", UUID.class), rs.getString("order_number"),
                        rs.getString("status"), rs.getString("channel"), rs.getBigDecimal("total"),
                        rs.getTimestamp("ordered_at").toInstant()),
                storeId, RECENT_ORDERS);
        return new Dashboard(storeId, sales.get("today"), sales.get("d30"), byStatus, lowStock, recent, null,
                List.of("balance"));
    }
}
