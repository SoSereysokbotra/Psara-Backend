package dev.khmercraft.analytics.service;

import dev.khmercraft.analytics.domain.DateRange;
import dev.khmercraft.analytics.domain.LegacyPeriod;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** A seller's analytics for one store (P12-T9, §20.7, feature 55). Reads only this store's rows (ANA-4). */
@Service
public class SellerAnalyticsService {

    /** Status values a rollup leaves out (Q-118). */
    static final String NOT_COUNTED = "status NOT IN ('CANCELLED','VOIDED')";

    /** The legacy response figures, before rendering (Q-119). */
    public record LegacyFigures(String period, BigDecimal totalSales, long ordersCount, BigDecimal aov,
            long completedOrders, long cancelledOrders, BigDecimal marketplaceSales, BigDecimal posSales,
            List<TopProduct> topProducts, long uniqueCustomers) {
    }

    public record TopProduct(UUID productId, String name, long units, BigDecimal revenue) {
    }

    public record DayFigures(LocalDate day, long orders, long units, BigDecimal gross, BigDecimal refunded, BigDecimal net) {
    }

    public record RangeFigures(UUID storeId, DateRange range, DayFigures totals, List<DayFigures> series,
            List<TopProduct> topProducts) {
    }

    private final JdbcTemplate jdbc;
    private final StoreAccess access;
    private final Clock clock;

    public SellerAnalyticsService(JdbcTemplate jdbc, StoreAccess access, Clock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    // TODO(decision): Q-119 — legacy parity: every order counts toward totalSales, cancelled ones included, and an
    // unknown period means all time; customers are distinct buyer ids, so POS sales without a buyer add none.
    public LegacyFigures legacy(UUID callerId, UUID storeId, String requestedPeriod) {
        access.requireOwned(callerId, storeId);
        String period = LegacyPeriod.normalise(requestedPeriod);
        Timestamp since = Timestamp.from(LegacyPeriod.since(period, clock.instant()));
        LegacyFigures figures = jdbc.queryForObject("""
                SELECT coalesce(sum(gross), 0) AS total, count(DISTINCT order_id) AS orders,
                       count(DISTINCT order_id) FILTER (WHERE status IN ('DELIVERED','COMPLETED')) AS completed,
                       count(DISTINCT order_id) FILTER (WHERE status IN ('CANCELLED','VOIDED')) AS cancelled,
                       coalesce(sum(gross) FILTER (WHERE channel <> 'POS'), 0) AS marketplace,
                       coalesce(sum(gross) FILTER (WHERE channel = 'POS'), 0) AS pos,
                       count(DISTINCT buyer_id) AS customers
                FROM fact_sales WHERE store_id = ? AND ordered_at >= ?""",
                (rs, n) -> {
                    BigDecimal total = rs.getBigDecimal("total");
                    long orders = rs.getLong("orders");
                    BigDecimal aov = orders == 0 ? BigDecimal.ZERO.setScale(2)
                            : total.divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP);
                    return new LegacyFigures(period, total, orders, aov, rs.getLong("completed"), rs.getLong("cancelled"),
                            rs.getBigDecimal("marketplace"), rs.getBigDecimal("pos"), List.of(), rs.getLong("customers"));
                },
                storeId, since);
        List<TopProduct> top = topProducts(storeId, since, null, false);
        return new LegacyFigures(figures.period(), figures.totalSales(), figures.ordersCount(), figures.aov(),
                figures.completedOrders(), figures.cancelledOrders(), figures.marketplaceSales(), figures.posSales(), top,
                figures.uniqueCustomers());
    }

    /** The v1 view: totals and a daily series from the rollups, which leave out cancelled and voided orders. */
    public RangeFigures range(UUID callerId, UUID storeId, String from, String to) {
        DateRange range = DateRange.parse(from, to, LocalDate.ofInstant(clock.instant(), DateRange.MARKET_ZONE));
        access.requireOwned(callerId, storeId);
        List<DayFigures> series = jdbc.query("""
                SELECT day, orders, units, gross, refunded, net FROM daily_rollups
                WHERE store_id = ? AND day >= ? AND day <= ? ORDER BY day""",
                (rs, n) -> new DayFigures(rs.getDate("day").toLocalDate(), rs.getLong("orders"), rs.getLong("units"),
                        rs.getBigDecimal("gross"), rs.getBigDecimal("refunded"), rs.getBigDecimal("net")),
                storeId, Date.valueOf(range.from()), Date.valueOf(range.to()));
        DayFigures totals = new DayFigures(null,
                series.stream().mapToLong(DayFigures::orders).sum(),
                series.stream().mapToLong(DayFigures::units).sum(),
                sum(series.stream().map(DayFigures::gross).toList()),
                sum(series.stream().map(DayFigures::refunded).toList()),
                sum(series.stream().map(DayFigures::net).toList()));
        List<TopProduct> top = topProducts(storeId, Timestamp.from(range.start()), Timestamp.from(range.end()), true);
        return new RangeFigures(storeId, range, totals, series, top);
    }

    private List<TopProduct> topProducts(UUID storeId, Timestamp since, Timestamp until, boolean countedOnly) {
        String sql = "SELECT product_id, max(product_name) AS name, sum(quantity) AS units, sum(gross) AS revenue "
                + "FROM fact_sales WHERE store_id = ? AND ordered_at >= ?"
                + (until == null ? "" : " AND ordered_at < ?")
                + (countedOnly ? " AND " + NOT_COUNTED : "")
                + " GROUP BY product_id ORDER BY revenue DESC, product_id LIMIT 5";
        Object[] args = until == null ? new Object[] {storeId, since} : new Object[] {storeId, since, until};
        return jdbc.query(sql, (rs, n) -> new TopProduct(rs.getObject("product_id", UUID.class), rs.getString("name"),
                rs.getLong("units"), rs.getBigDecimal("revenue")), args);
    }

    static BigDecimal sum(List<BigDecimal> values) {
        return values.stream().reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }

    static Instant startOfToday(Clock clock) {
        return LocalDate.ofInstant(clock.instant(), DateRange.MARKET_ZONE).atStartOfDay(DateRange.MARKET_ZONE).toInstant();
    }
}
