package dev.khmercraft.analytics.service;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** The platform overview for admins (P12-T9, §5.15): straight counts of the read model (ANA-5). */
@Service
public class AdminAnalyticsService {

    public record Users(long total, long buyers, long sellers, long admins, long suspended) {
    }

    public record Stores(long total, long verified) {
    }

    public record Products(long total, long active) {
    }

    public record Orders(long total, long last30Days) {
    }

    public record Revenue(BigDecimal gross, BigDecimal refunded, BigDecimal net, BigDecimal gross30Days) {
    }

    public record Overview(Users users, Stores stores, Products products, Orders orders, Revenue revenue) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public AdminAnalyticsService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    // TODO(decision): Q-120 — users are counted from user.registered.v1 onward; orders and revenue leave out cancelled
    // and voided orders, like the rollups.
    public Overview overview() {
        Timestamp since30d = Timestamp.from(clock.instant().minus(Duration.ofDays(30)));
        Users users = jdbc.queryForObject("""
                SELECT count(*) AS total, count(*) FILTER (WHERE role = 'BUYER') AS buyers,
                       count(*) FILTER (WHERE role = 'SELLER') AS sellers, count(*) FILTER (WHERE role = 'ADMIN') AS admins,
                       count(*) FILTER (WHERE status = 'SUSPENDED') AS suspended FROM fact_users""",
                (rs, n) -> new Users(rs.getLong("total"), rs.getLong("buyers"), rs.getLong("sellers"), rs.getLong("admins"),
                        rs.getLong("suspended")));
        Stores stores = jdbc.queryForObject(
                "SELECT count(*) AS total, count(verified_at) AS verified FROM dim_store",
                (rs, n) -> new Stores(rs.getLong("total"), rs.getLong("verified")));
        Products products = jdbc.queryForObject(
                "SELECT count(*) AS total, count(*) FILTER (WHERE status = 'ACTIVE') AS active FROM dim_product",
                (rs, n) -> new Products(rs.getLong("total"), rs.getLong("active")));
        String counted = " FROM fact_sales WHERE " + SellerAnalyticsService.NOT_COUNTED;
        Orders orders = jdbc.queryForObject("SELECT count(DISTINCT order_id) AS total, "
                + "count(DISTINCT order_id) FILTER (WHERE ordered_at >= ?) AS recent" + counted,
                (rs, n) -> new Orders(rs.getLong("total"), rs.getLong("recent")), since30d);
        Revenue revenue = jdbc.queryForObject("SELECT coalesce(sum(gross), 0) AS gross, coalesce(sum(refunded), 0) AS refunded, "
                + "coalesce(sum(net), 0) AS net, coalesce(sum(gross) FILTER (WHERE ordered_at >= ?), 0) AS recent" + counted,
                (rs, n) -> new Revenue(rs.getBigDecimal("gross"), rs.getBigDecimal("refunded"), rs.getBigDecimal("net"),
                        rs.getBigDecimal("recent")), since30d);
        return new Overview(users, stores, products, orders, revenue);
    }
}
