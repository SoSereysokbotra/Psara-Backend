package dev.khmercraft.store.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The store figures admin-service composes into the admin overview and sellers list (P12-T12, legacy
 * {@code admin.service.ts}). Read only; admin-service never reads this schema itself (A-5).
 */
@Service
public class AdminStoreQueries {

    /** Months are counted in the market's zone (A-12). */
    public static final String MARKET_ZONE = "Asia/Phnom_Penh";

    public static final int MAX_LIMIT = 100;

    /** The most ids one search may carry in each list. */
    public static final int MAX_IDS = 5_000;

    /** Legacy {@code EXPIRING_WINDOW_DAYS}: a paid plan this close to lapsing is flagged. */
    public static final int EXPIRING_DAYS = 7;

    /** Legacy {@code billingStatus}/{@code billingFilter}, as SQL over {@code :now} and {@code :soon}. */
    private static final String PAID_PLAN = "subscription_plan IN ('STANDARD', 'PREMIUM')";
    private static final String PAYING = PAID_PLAN + " AND plan_expires_at > :soon";
    private static final String EXPIRING = PAID_PLAN + " AND plan_expires_at > :now AND plan_expires_at <= :soon";
    private static final String LAPSED = "((" + PAID_PLAN + " AND (plan_expires_at IS NULL OR plan_expires_at <= :now))"
            + " OR (subscription_plan = 'STARTER' AND plan_expires_at IS NOT NULL))";
    private static final String FREE = "subscription_plan = 'STARTER' AND plan_expires_at IS NULL";
    private static final String BILLING = "CASE WHEN " + PAYING + " THEN 'paying' WHEN " + EXPIRING
            + " THEN 'expiring' WHEN " + FREE + " THEN 'free' ELSE 'lapsed' END";

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public AdminStoreQueries(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public record MonthCount(String month, long count) {
    }

    /** {@code since} starts the current month, {@code seriesFrom} the first month of the series. */
    public record StoreStats(long stores, long storesSince, long onboarded, long verified, long pendingApplications,
            Billing billing, List<MonthCount> storesPerMonth, List<Expiring> expiringSoon) {
    }

    /** Stores per legacy billing bucket; {@code standard}/{@code premium} count paid plans that have not lapsed. */
    public record Billing(long paying, long expiring, long lapsed, long free, long standard, long premium) {
    }

    public record Expiring(UUID storeId, String storeName, String slug, String plan, Instant expiresAt) {
    }

    /** {@code billingStatus} is the legacy bucket: paying, expiring, lapsed or free. */
    public record StoreRow(UUID id, String name, String slug, String category, String location, Instant createdAt,
            String onboardingStatus, String verificationStatus, UUID ownerId, String plan, Instant planExpiresAt,
            String billingStatus) {
    }

    public record StorePage(List<StoreRow> stores, long total) {
    }

    /**
     * A page of stores, newest first. {@code q} matches the name or slug, or an owner in {@code ownerIds};
     * {@code includeIds} (when present) limits the page to those stores, so an empty list matches nothing;
     * {@code excludeIds} leaves stores out; {@code billing} keeps one legacy bucket ({@code all} or none keeps all).
     */
    public record StoreSearch(String q, List<UUID> ownerIds, List<UUID> includeIds, List<UUID> excludeIds,
            String billing, Integer page, Integer limit) {
    }

    @Transactional(readOnly = true)
    public StoreStats stats(Instant since, Instant seriesFrom) {
        MapSqlParameterSource params = clockParams().addValue("since", Timestamp.from(since))
                .addValue("seriesFrom", Timestamp.from(seriesFrom)).addValue("zone", MARKET_ZONE);
        List<MonthCount> months = jdbc.query("""
                SELECT to_char(created_at AT TIME ZONE :zone, 'YYYY-MM') AS month, count(*) AS count
                  FROM stores WHERE created_at >= :seriesFrom
                 GROUP BY 1 ORDER BY 1
                """, params, (r, n) -> new MonthCount(r.getString("month"), r.getLong("count")));
        List<Expiring> expiring = jdbc.query("SELECT id, store_name, slug, subscription_plan, plan_expires_at FROM stores"
                + " WHERE " + EXPIRING + " ORDER BY plan_expires_at, id LIMIT 5", params,
                (r, n) -> new Expiring(r.getObject("id", UUID.class), r.getString("store_name"), r.getString("slug"),
                        r.getString("subscription_plan"), r.getTimestamp("plan_expires_at").toInstant()));
        return jdbc.queryForObject("SELECT count(*) AS stores,"
                + " count(*) FILTER (WHERE created_at >= :since) AS stores_since,"
                + " count(*) FILTER (WHERE onboarding_status = 'COMPLETED') AS onboarded,"
                + " count(*) FILTER (WHERE verification_status = 'VERIFIED') AS verified,"
                + " (SELECT count(*) FROM seller_applications WHERE status IN ('SUBMITTED', 'UNDER_REVIEW'))"
                + " AS pending_applications,"
                + " count(*) FILTER (WHERE " + PAYING + ") AS paying,"
                + " count(*) FILTER (WHERE " + EXPIRING + ") AS expiring,"
                + " count(*) FILTER (WHERE " + LAPSED + ") AS lapsed,"
                + " count(*) FILTER (WHERE " + FREE + ") AS free,"
                + " count(*) FILTER (WHERE subscription_plan = 'STANDARD' AND plan_expires_at > :now) AS standard,"
                + " count(*) FILTER (WHERE subscription_plan = 'PREMIUM' AND plan_expires_at > :now) AS premium"
                + " FROM stores", params, (rs, row) -> new StoreStats(rs.getLong("stores"), rs.getLong("stores_since"),
                        rs.getLong("onboarded"), rs.getLong("verified"), rs.getLong("pending_applications"),
                        new Billing(rs.getLong("paying"), rs.getLong("expiring"), rs.getLong("lapsed"),
                                rs.getLong("free"), rs.getLong("standard"), rs.getLong("premium")),
                        months, expiring));
    }

    private MapSqlParameterSource clockParams() {
        Instant now = clock.instant();
        return new MapSqlParameterSource().addValue("now", Timestamp.from(now))
                .addValue("soon", Timestamp.from(now.plus(Duration.ofDays(EXPIRING_DAYS))));
    }

    @Transactional(readOnly = true)
    public StorePage search(StoreSearch search) {
        int page = search.page() == null ? 1 : search.page();
        int limit = search.limit() == null ? 20 : search.limit();
        if (page < 1 || limit < 1 || limit > MAX_LIMIT) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "page must be at least 1 and limit 1 to " + MAX_LIMIT);
        }
        List<String> where = new ArrayList<>();
        MapSqlParameterSource params = clockParams();
        String bucket = billingFilter(search.billing());
        if (bucket != null) {
            where.add("(" + bucket + ")");
        }
        if (search.includeIds() != null) {
            if (search.includeIds().isEmpty()) {
                return new StorePage(List.of(), 0);
            }
            where.add("id IN (:includeIds)");
            params.addValue("includeIds", bounded(search.includeIds()));
        }
        if (search.excludeIds() != null && !search.excludeIds().isEmpty()) {
            where.add("id NOT IN (:excludeIds)");
            params.addValue("excludeIds", bounded(search.excludeIds()));
        }
        if (search.q() != null && !search.q().isBlank()) {
            String literal = search.q().trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            params.addValue("pattern", "%" + literal + "%");
            String text = "lower(store_name) LIKE :pattern OR lower(slug) LIKE :pattern";
            if (search.ownerIds() != null && !search.ownerIds().isEmpty()) {
                text += " OR user_id IN (:ownerIds)";
                params.addValue("ownerIds", bounded(search.ownerIds()));
            }
            where.add("(" + text + ")");
        }
        String filter = where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where);
        long total = jdbc.queryForObject("SELECT count(*) FROM stores" + filter, params, Long.class);
        params.addValue("limit", limit).addValue("offset", (long) (page - 1) * limit);
        List<StoreRow> stores = jdbc.query("SELECT id, store_name, slug, category, location, created_at,"
                + " onboarding_status, verification_status, user_id, subscription_plan, plan_expires_at, " + BILLING
                + " AS billing FROM stores" + filter + " ORDER BY created_at DESC, id LIMIT :limit OFFSET :offset",
                params, (rs, row) -> row(rs));
        return new StorePage(stores, total);
    }

    private static String billingFilter(String billing) {
        if (billing == null || billing.isBlank() || "all".equals(billing)) {
            return null;
        }
        return switch (billing) {
            case "paying" -> PAYING;
            case "expiring" -> EXPIRING;
            case "lapsed" -> LAPSED;
            case "free" -> FREE;
            default -> throw new PlatformException(ErrorCode.VALIDATION_ERROR,
                    "billing must be all, paying, expiring, lapsed or free");
        };
    }

    private static List<UUID> bounded(List<UUID> ids) {
        if (ids.size() > MAX_IDS) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "At most " + MAX_IDS + " ids");
        }
        return ids;
    }

    private static StoreRow row(ResultSet rs) throws SQLException {
        return new StoreRow(rs.getObject("id", UUID.class), rs.getString("store_name"), rs.getString("slug"),
                rs.getString("category"), rs.getString("location"), rs.getTimestamp("created_at").toInstant(),
                rs.getString("onboarding_status"), rs.getString("verification_status"),
                rs.getObject("user_id", UUID.class), rs.getString("subscription_plan"),
                rs.getTimestamp("plan_expires_at") == null ? null : rs.getTimestamp("plan_expires_at").toInstant(),
                rs.getString("billing"));
    }
}
