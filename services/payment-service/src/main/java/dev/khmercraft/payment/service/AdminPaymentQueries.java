package dev.khmercraft.payment.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Subscription figures admin-service composes into the admin overview and sellers list (P12-T12, legacy
 * {@code admin.service.ts}). Read only.
 */
@Service
public class AdminPaymentQueries {

    /** Months are counted in the market's zone (A-12). */
    public static final String MARKET_ZONE = "Asia/Phnom_Penh";

    public static final int MAX_STORES = 100;

    private final NamedParameterJdbcTemplate jdbc;

    public AdminPaymentQueries(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record MonthRevenue(String month, BigDecimal total, long count) {
    }

    /**
     * Paid subscription revenue (all time and since {@code since}), payments still pending, failures since
     * {@code since}, revenue per month from {@code seriesFrom}, and the current plan prices.
     */
    public record SubscriptionStats(BigDecimal allTime, BigDecimal thisMonth, long pendingPayments, long failedThisMonth,
            List<MonthRevenue> perMonth, Map<String, BigDecimal> prices) {
    }

    /** One store's payments: totals of the paid ones, and the newest attempt of any status. */
    public record StorePayments(UUID storeId, BigDecimal totalPaid, long paidCount, Instant lastPaidAt,
            String lastAttemptStatus, Instant lastAttemptAt) {
    }

    @Transactional(readOnly = true)
    public SubscriptionStats stats(Instant since, Instant seriesFrom) {
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("since", Timestamp.from(since))
                .addValue("seriesFrom", Timestamp.from(seriesFrom)).addValue("zone", MARKET_ZONE);
        List<MonthRevenue> months = jdbc.query("""
                SELECT to_char(paid_at AT TIME ZONE :zone, 'YYYY-MM') AS month, sum(amount) AS total, count(*) AS count
                  FROM subscription_payments
                 WHERE status = 'PAID' AND paid_at >= :seriesFrom
                 GROUP BY 1 ORDER BY 1
                """, params, (rs, row) -> new MonthRevenue(rs.getString("month"), rs.getBigDecimal("total"),
                rs.getLong("count")));
        Map<String, BigDecimal> prices = prices();
        return jdbc.queryForObject("""
                SELECT coalesce(sum(amount) FILTER (WHERE status = 'PAID'), 0) AS all_time,
                       coalesce(sum(amount) FILTER (WHERE status = 'PAID' AND paid_at >= :since), 0) AS this_month,
                       count(*) FILTER (WHERE status = 'PENDING') AS pending,
                       count(*) FILTER (WHERE status = 'FAILED' AND created_at >= :since) AS failed
                  FROM subscription_payments
                """, params, (rs, row) -> new SubscriptionStats(rs.getBigDecimal("all_time"),
                rs.getBigDecimal("this_month"), rs.getLong("pending"), rs.getLong("failed"), months, prices));
    }

    /** The current price of each paid plan, cheapest first. */
    @Transactional(readOnly = true)
    public Map<String, BigDecimal> prices() {
        Map<String, BigDecimal> prices = new LinkedHashMap<>();
        jdbc.query("SELECT plan, amount FROM plan_prices ORDER BY amount", Map.of(),
                rs -> {
                    prices.put(rs.getString("plan"), rs.getBigDecimal("amount"));
                });
        return prices;
    }

    /** At most {@link #MAX_STORES} stores; a store without payments is left out. */
    @Transactional(readOnly = true)
    public List<StorePayments> byStore(List<UUID> storeIds) {
        if (storeIds == null || storeIds.isEmpty()) {
            return List.of();
        }
        if (storeIds.size() > MAX_STORES) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "At most " + MAX_STORES + " stores");
        }
        return jdbc.query("""
                SELECT store_id,
                       coalesce(sum(amount) FILTER (WHERE status = 'PAID'), 0) AS total_paid,
                       count(*) FILTER (WHERE status = 'PAID') AS paid_count,
                       max(paid_at) AS last_paid_at,
                       (array_agg(status ORDER BY created_at DESC, id DESC))[1] AS last_status,
                       max(created_at) AS last_attempt_at
                  FROM subscription_payments
                 WHERE store_id IN (:ids)
                 GROUP BY store_id
                """, new MapSqlParameterSource("ids", storeIds), (rs, row) -> new StorePayments(
                rs.getObject("store_id", UUID.class), rs.getBigDecimal("total_paid"), rs.getLong("paid_count"),
                instant(rs.getTimestamp("last_paid_at")), rs.getString("last_status"),
                instant(rs.getTimestamp("last_attempt_at"))));
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }
}
