package dev.khmercraft.analytics.service;

import dev.khmercraft.analytics.domain.DateRange;
import dev.khmercraft.analytics.domain.ReportType;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The rows of each admin report over a range of market days (P12-T10, Q-121). Cancelled and voided orders are left
 * out, as in the rollups; days are Asia/Phnom_Penh days (A-12).
 */
@Component
public class ReportQueries {

    /** A report: column names and one list of values per row. */
    public record Report(ReportType type, DateRange range, List<String> columns, List<List<Object>> rows) {
    }

    private static final String MARKET_DAY = "(ordered_at AT TIME ZONE 'Asia/Phnom_Penh')::date";
    private static final String IN_RANGE = " ordered_at >= ? AND ordered_at < ? AND " + SellerAnalyticsService.NOT_COUNTED;

    private final JdbcTemplate jdbc;

    public ReportQueries(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Report build(ReportType type, DateRange range) {
        Timestamp start = Timestamp.from(range.start());
        Timestamp end = Timestamp.from(range.end());
        return switch (type) {
            case SALES -> new Report(type, range, List.of("day", "orders", "units", "gross", "refunded", "net"),
                    jdbc.query("SELECT " + MARKET_DAY + " AS day, count(DISTINCT order_id) AS orders, sum(quantity) AS units, "
                            + "sum(gross) AS gross, sum(refunded) AS refunded, sum(net) AS net FROM fact_sales WHERE"
                            + IN_RANGE + " GROUP BY 1 ORDER BY 1",
                            (rs, n) -> row(rs.getDate("day").toLocalDate().toString(), rs.getLong("orders"),
                                    rs.getLong("units"), rs.getBigDecimal("gross"), rs.getBigDecimal("refunded"),
                                    rs.getBigDecimal("net")),
                            start, end));
            case SELLERS -> new Report(type, range,
                    List.of("storeId", "storeName", "orders", "units", "gross", "refunded", "net"),
                    jdbc.query("SELECT f.store_id, max(s.store_name) AS store_name, count(DISTINCT f.order_id) AS orders, "
                            + "sum(f.quantity) AS units, sum(f.gross) AS gross, sum(f.refunded) AS refunded, sum(f.net) AS net "
                            + "FROM fact_sales f LEFT JOIN dim_store s ON s.store_id = f.store_id WHERE"
                            + IN_RANGE.replace("ordered_at", "f.ordered_at").replace("status", "f.status")
                            + " GROUP BY f.store_id ORDER BY gross DESC, f.store_id",
                            (rs, n) -> row(rs.getObject("store_id").toString(), rs.getString("store_name"),
                                    rs.getLong("orders"), rs.getLong("units"), rs.getBigDecimal("gross"),
                                    rs.getBigDecimal("refunded"), rs.getBigDecimal("net")),
                            start, end));
            case PRODUCTS -> new Report(type, range,
                    List.of("productId", "productName", "storeId", "units", "gross", "refunded", "net"),
                    jdbc.query("SELECT product_id, max(product_name) AS product_name, max(store_id::text) AS store_id, "
                            + "sum(quantity) AS units, sum(gross) AS gross, sum(refunded) AS refunded, sum(net) AS net "
                            + "FROM fact_sales WHERE" + IN_RANGE + " GROUP BY product_id ORDER BY gross DESC, product_id",
                            (rs, n) -> row(rs.getObject("product_id").toString(), rs.getString("product_name"),
                                    rs.getString("store_id"), rs.getLong("units"), rs.getBigDecimal("gross"),
                                    rs.getBigDecimal("refunded"), rs.getBigDecimal("net")),
                            start, end));
            case GROWTH -> new Report(type, range, List.of("day", "newUsers", "newStores", "orders", "gross"),
                    jdbc.query("""
                            SELECT d.day::date AS day,
                                   (SELECT count(*) FROM fact_users u
                                     WHERE (u.registered_at AT TIME ZONE 'Asia/Phnom_Penh')::date = d.day::date) AS new_users,
                                   (SELECT count(*) FROM dim_store s
                                     WHERE (s.created_at AT TIME ZONE 'Asia/Phnom_Penh')::date = d.day::date) AS new_stores,
                                   coalesce(sum(r.orders), 0) AS orders, coalesce(sum(r.gross), 0) AS gross
                            FROM generate_series(?::date, ?::date, interval '1 day') AS d(day)
                            LEFT JOIN daily_rollups r ON r.day = d.day::date
                            GROUP BY d.day ORDER BY d.day""",
                            ReportQueries::growthRow, Date.valueOf(range.from()), Date.valueOf(range.to())));
        };
    }

    private static List<Object> growthRow(ResultSet rs, int n) throws SQLException {
        return row(rs.getDate("day").toLocalDate().toString(), rs.getLong("new_users"), rs.getLong("new_stores"),
                rs.getLong("orders"), rs.getBigDecimal("gross"));
    }

    private static List<Object> row(Object... values) {
        List<Object> row = new ArrayList<>(values.length);
        for (Object value : values) {
            row.add(value);
        }
        return row;
    }
}
