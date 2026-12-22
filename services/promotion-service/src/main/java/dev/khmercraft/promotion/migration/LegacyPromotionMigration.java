package dev.khmercraft.promotion.migration;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.promotion.client.MediaClient;
import dev.khmercraft.promotion.domain.SlideRules;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Legacy MongoDB promotion ETL (P10-T13): campaigns, homepage slides and store discounts.
 *
 * <p>Ids are derived from the legacy ObjectId, so a re-run inserts nothing twice. Store, user and
 * product references map through {@link LegacyIds}, the same way the store and catalog importers
 * map them. Uploaded data URLs (campaign banners, slide images) are moved to media-service; any
 * that cannot be moved are quarantined (stored as {@code null}) and counted, never stored as
 * base64 (A-15). A slide whose legacy {@code targetUrl} is not a same-site path is re-pointed to
 * {@code /} and counted, so a migrated slide can never send shoppers off-site (Q-93).
 */
@Component
@Profile("migration")
public class LegacyPromotionMigration {

    static final int CAMPAIGN_KIND = 11;
    static final int SLIDE_KIND = 12;
    static final int DISCOUNT_KIND = 13;
    private static final Set<String> THEMES = Set.of("pchum-ben", "water-festival", "khmer-new-year", "local-pride", "general");
    private static final Set<String> CAMPAIGN_STATUSES = Set.of("ACTIVE", "ARCHIVED", "UPCOMING");
    private static final Set<String> PLACEMENTS = Set.of("HERO", "BRAND_ADS");
    private static final Set<String> SLIDE_STATUSES = Set.of("DRAFT", "PENDING_APPROVAL", "APPROVED", "PAUSED", "REJECTED", "EXPIRED");
    private static final Set<String> DISCOUNT_STATUSES = Set.of("DRAFT", "ACTIVE", "SCHEDULED", "EXPIRED");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final MediaClient media;
    private final String mongoUri;
    private final String databaseName;

    public LegacyPromotionMigration(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            MediaClient media,
            @Value("${khmercraft.promotion.migration.mongo-uri:mongodb://localhost:27017}") String mongoUri,
            @Value("${khmercraft.promotion.migration.database:khmercraft}") String databaseName) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.media = media;
        this.mongoUri = mongoUri;
        this.databaseName = databaseName;
    }

    /** Counts for the migration log. Every source record is migrated, already present (a re-run), or rejected. */
    public record MigrationReport(
            Tally campaigns, Tally slides, Tally discounts, long filesQuarantined, long targetsReset) {

        public boolean reconciled() {
            return campaigns.reconciled() && slides.reconciled() && discounts.reconciled();
        }
    }

    public record Tally(long source, long migrated, long alreadyPresent, long rejected) {

        public boolean reconciled() {
            return source == migrated + alreadyPresent + rejected;
        }
    }

    private static final class Counter {
        private long source;
        private long migrated;
        private long alreadyPresent;
        private long rejected;

        Tally tally() {
            return new Tally(source, migrated, alreadyPresent, rejected);
        }
    }

    private static final class Counters {
        private final Counter campaigns = new Counter();
        private final Counter slides = new Counter();
        private final Counter discounts = new Counter();
        private long filesQuarantined;
        private long targetsReset;

        MigrationReport report() {
            return new MigrationReport(
                    campaigns.tally(), slides.tally(), discounts.tally(), filesQuarantined, targetsReset);
        }
    }

    public MigrationReport run() {
        Counters counters = new Counters();
        try (MongoClient client = MongoClients.create(mongoUri)) {
            MongoDatabase db = client.getDatabase(databaseName);
            for (Document doc : db.getCollection("promotioncampaigns").find()) {
                counters.campaigns.source++;
                migrateCampaign(doc, counters);
            }
            for (Document doc : db.getCollection("promotionslides").find()) {
                counters.slides.source++;
                migrateSlide(doc, counters);
            }
            for (Document doc : db.getCollection("discounts").find()) {
                counters.discounts.source++;
                migrateDiscount(doc, counters);
            }
        }
        return counters.report();
    }

    private void migrateCampaign(Document doc, Counters counters) {
        String legacyId = objectId(doc.get("_id"));
        Timestamp start = timestamp(doc.get("startDate"));
        Timestamp end = timestamp(doc.get("endDate"));
        String title = truncate(doc.getString("title"), 200);
        if (legacyId == null || title == null || title.isEmpty() || !validWindow(start, end)) {
            counters.campaigns.rejected++;
            return;
        }
        UUID id = LegacyIds.toUuid(legacyId, CAMPAIGN_KIND);
        String banner = moveFile(id, doc.getString("bannerImage"), "bannerImage", counters);
        insert(counters.campaigns, () -> jdbc.update("""
                INSERT INTO promotion_campaigns (id, legacy_id, title, theme, kicker, description, banner_image_url,
                    start_date, end_date, is_free, free_days, daily_rate, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (id) DO NOTHING""",
                id, legacyId, title, enumOr(doc.getString("theme"), THEMES, "pchum-ben"),
                truncate(nonBlank(doc.getString("kicker"), "SEASONAL SPECIAL"), 80),
                nonBlank(doc.getString("description"), "-"), banner, start, end,
                boolOr(doc.get("isFree"), true), Math.max(0, intOr(doc.get("freeDays"), 7)),
                money(doc.get("dailyRate"), "3").max(BigDecimal.ZERO),
                enumOr(doc.getString("status"), CAMPAIGN_STATUSES, "ACTIVE"),
                timestampOrNow(doc.get("createdAt")), timestampOrNow(doc.get("updatedAt"))));
    }

    private void migrateSlide(Document doc, Counters counters) {
        String legacyId = objectId(doc.get("_id"));
        boolean house = boolOr(doc.get("isHouse"), false);
        String storeObjectId = objectId(doc.get("storeId"));
        String sellerObjectId = objectId(doc.get("sellerUserId"));
        Timestamp start = timestamp(doc.get("startDate"));
        Timestamp end = timestamp(doc.get("endDate"));
        String title = truncate(doc.getString("title"), 200);
        String targetId = truncate(doc.getString("targetId"), 120);
        if (legacyId == null || title == null || title.isEmpty() || targetId == null || targetId.isEmpty()
                || !validWindow(start, end) || (!house && (storeObjectId == null || sellerObjectId == null))) {
            counters.slides.rejected++;
            return;
        }
        UUID id = LegacyIds.toUuid(legacyId, SLIDE_KIND);
        UUID sellerId = sellerObjectId == null ? null : LegacyIds.toUuid(sellerObjectId, LegacyIds.USER);
        String image = moveFile(sellerId != null ? sellerId : id, doc.getString("imageUrl"), "imageUrl", counters);
        String targetUrl = doc.getString("targetUrl");
        if (!SlideRules.isSameSitePath(targetUrl)) {
            targetUrl = "/";
            counters.targetsReset++;
        }
        String campaignObjectId = objectId(doc.get("campaignId"));
        UUID campaignId = campaignObjectId == null ? null : LegacyIds.toUuid(campaignObjectId, CAMPAIGN_KIND);
        String finalTargetUrl = targetUrl;
        insert(counters.slides, () -> jdbc.update("""
                INSERT INTO promotion_slides (id, legacy_id, is_house, placement, sort_order, store_id, store_name, store_slug,
                    seller_user_id, campaign_id, campaign_title, theme, badge, title, subtitle, image_url, target_type,
                    target_id, target_url, button_text, start_date, end_date, days, free_days, billable_days, daily_rate,
                    total_price, is_paid, paid_at, status, rejection_reason, reviewed_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, (SELECT c.id FROM promotion_campaigns c WHERE c.id = ?), ?, ?, ?, ?, ?, ?,
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (id) DO NOTHING""",
                id, legacyId, house, enumOr(doc.getString("placement"), PLACEMENTS, "BRAND_ADS"),
                intOr(doc.get("sortOrder"), 0),
                storeObjectId == null ? null : LegacyIds.toUuid(storeObjectId, LegacyIds.STORE),
                truncate(nonBlank(doc.getString("storeName"), house ? "Psara" : "Store"), 160),
                truncate(doc.getString("storeSlug"), 180), sellerId, campaignId,
                truncate(doc.getString("campaignTitle"), 200), truncate(doc.getString("theme"), 40),
                truncate(doc.getString("badge"), 40), title, truncate(doc.getString("subtitle"), 300), image,
                enumOr(doc.getString("targetType"), Set.of("STORE", "PRODUCT"), "STORE"), targetId, finalTargetUrl,
                truncate(doc.getString("buttonText"), 80), start, end, Math.max(1, intOr(doc.get("days"), 1)),
                Math.max(0, intOr(doc.get("freeDays"), 7)), Math.max(0, intOr(doc.get("billableDays"), 0)),
                money(doc.get("dailyRate"), "0").max(BigDecimal.ZERO), money(doc.get("totalPrice"), "0").max(BigDecimal.ZERO),
                boolOr(doc.get("isPaid"), false), timestamp(doc.get("paidAt")),
                enumOr(doc.getString("status"), SLIDE_STATUSES, "PENDING_APPROVAL"),
                truncate(doc.getString("rejectionReason"), 500), timestamp(doc.get("reviewedAt")),
                timestampOrNow(doc.get("createdAt")), timestampOrNow(doc.get("updatedAt"))));
    }

    private void migrateDiscount(Document doc, Counters counters) {
        String legacyId = objectId(doc.get("_id"));
        String storeObjectId = objectId(doc.get("storeId"));
        String sellerObjectId = objectId(doc.get("sellerUserId"));
        Timestamp start = timestamp(doc.get("startDate"));
        Timestamp end = timestamp(doc.get("endDate"));
        Object rawValue = doc.get("value");
        if (legacyId == null || storeObjectId == null || sellerObjectId == null || !validWindow(start, end)
                || !(rawValue instanceof Number || rawValue instanceof Decimal128)
                || money(rawValue, "0").signum() < 0) {
            counters.discounts.rejected++;
            return;
        }
        String code = truncate(doc.getString("code"), 40);
        List<String> products = new ArrayList<>();
        for (Object product : doc.getList("productIds", Object.class, List.of())) {
            String productObjectId = objectId(product);
            if (productObjectId != null) {
                products.add(LegacyIds.toUuid(productObjectId, LegacyIds.PRODUCT).toString());
            }
        }
        insert(counters.discounts, () -> jdbc.update("""
                INSERT INTO discounts (id, legacy_id, store_id, seller_user_id, name, code, type, value, applies_to, product_ids,
                    start_date, end_date, status, usage_count, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS UUID[]), ?, ?, ?, ?, ?, ?)
                ON CONFLICT (id) DO NOTHING""",
                LegacyIds.toUuid(legacyId, DISCOUNT_KIND), legacyId, LegacyIds.toUuid(storeObjectId, LegacyIds.STORE),
                LegacyIds.toUuid(sellerObjectId, LegacyIds.USER), truncate(nonBlank(doc.getString("name"), "Discount"), 120),
                code == null || code.isEmpty() ? null : code.toUpperCase(Locale.ROOT),
                enumOr(doc.getString("type"), Set.of("PERCENTAGE", "FIXED"), "PERCENTAGE"), money(rawValue, "0"),
                enumOr(doc.getString("appliesTo"), Set.of("ALL_PRODUCTS", "SPECIFIC_PRODUCTS"), "ALL_PRODUCTS"),
                "{" + String.join(",", products) + "}", start, end,
                enumOr(doc.getString("status"), DISCOUNT_STATUSES, "ACTIVE"), Math.max(0, intOr(doc.get("usageCount"), 0)),
                timestampOrNow(doc.get("createdAt")), timestampOrNow(doc.get("updatedAt"))));
    }

    /**
     * Runs one insert in its own transaction. A row that breaks a constraint (a discount code
     * already used in the same store, for example) is rejected, not fatal to the run.
     */
    private void insert(Counter counter, Supplier<Integer> statement) {
        Integer inserted;
        try {
            inserted = transactions.execute(status -> statement.get());
        } catch (DataIntegrityViolationException invalid) {
            counter.rejected++;
            return;
        }
        if (inserted != null && inserted > 0) {
            counter.migrated++;
        } else {
            counter.alreadyPresent++;
        }
    }

    /** Moves a legacy data URL to media-service; a failure is counted and the file left out (A-15). */
    private String moveFile(UUID ownerId, String value, String field, Counters counters) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (!trimmed.startsWith("data:")) {
            boolean kept = trimmed.startsWith("https://") || trimmed.startsWith("http://") || SlideRules.isSameSitePath(trimmed);
            return kept ? trimmed : null;
        }
        try {
            return media.store(ownerId, trimmed, field);
        } catch (PlatformException failed) {
            counters.filesQuarantined++;
            return null;
        }
    }

    private static boolean validWindow(Timestamp start, Timestamp end) {
        return start != null && end != null && end.after(start);
    }

    private static String objectId(Object raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.toString();
        return value.matches("^[0-9a-fA-F]{24}$") ? value.toLowerCase(Locale.ROOT) : null;
    }

    private static BigDecimal money(Object raw, String fallback) {
        BigDecimal value;
        if (raw instanceof Decimal128 decimal) {
            value = decimal.bigDecimalValue();
        } else if (raw instanceof Number number) {
            value = new BigDecimal(number.toString());
        } else {
            value = new BigDecimal(fallback);
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private static int intOr(Object raw, int fallback) {
        return raw instanceof Number number ? number.intValue() : fallback;
    }

    private static boolean boolOr(Object raw, boolean fallback) {
        return raw instanceof Boolean value ? value : fallback;
    }

    private static String enumOr(String raw, Set<String> allowed, String fallback) {
        return raw != null && allowed.contains(raw) ? raw : fallback;
    }

    private static Timestamp timestamp(Object raw) {
        return raw instanceof Date date ? Timestamp.from(date.toInstant()) : null;
    }

    private static Timestamp timestampOrNow(Object raw) {
        Timestamp value = timestamp(raw);
        return value != null ? value : Timestamp.from(Instant.now());
    }

    private static String truncate(String raw, int max) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    private static String nonBlank(String raw, String fallback) {
        return raw == null || raw.isBlank() ? fallback : raw.trim();
    }
}
