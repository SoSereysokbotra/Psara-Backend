package dev.khmercraft.review.migration;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.domain.MediaUrl;
import dev.khmercraft.review.domain.ReviewModerationStatus;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Legacy MongoDB review ETL (P8-T10): preserves natural key {@code (buyer_id, order_id, product_id)}
 * when available, marks unlinkable reviews as {@code verified_purchase = false} rather than dropping
 * them, and reports source vs. target counts.
 */
@Component
@Profile("migration")
public class LegacyReviewMigration {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final IdGenerator ids;
    private final String mongoUri;
    private final String databaseName;

    public LegacyReviewMigration(
            JdbcTemplate jdbc,
            TransactionTemplate transactions,
            IdGenerator ids,
            @Value("${khmercraft.review.migration.mongo-uri:mongodb://localhost:27017}") String mongoUri,
            @Value("${khmercraft.review.migration.database:khmercraft}") String databaseName) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.ids = ids;
        this.mongoUri = mongoUri;
        this.databaseName = databaseName;
    }

    public record MigrationReport(long sourceCount, long migratedCount, long unverifiedCount) {

        public boolean reconciled() {
            return sourceCount == migratedCount;
        }
    }

    public MigrationReport run() {
        return transactions.execute(status -> runInTransaction());
    }

    private MigrationReport runInTransaction() {
        long sourceCount = 0;
        long migratedCount = 0;
        long unverifiedCount = 0;
        try (MongoClient client = MongoClients.create(mongoUri)) {
            MongoDatabase db = client.getDatabase(databaseName);
            for (Document doc : db.getCollection("reviews").find()) {
                sourceCount++;
                String legacyId = stringId(doc.get("_id"));
                UUID reviewId = ids.nextId();
                UUID buyerId = uuidOrDeterministic(doc.get("buyerId"), "buyer:" + legacyId);
                UUID storeId = uuidOrDeterministic(doc.get("storeId"), "store:" + legacyId);
                UUID productId = uuidOrDeterministic(doc.get("productId"), "product:" + legacyId);
                UUID orderId = tryUuid(doc.get("orderId"));
                boolean linkable = orderId != null && tryUuid(doc.get("buyerId")) != null
                        && tryUuid(doc.get("productId")) != null;
                UUID effectiveOrderId = orderId != null ? orderId : deterministicUuid("order:" + legacyId);
                UUID orderItemProductId = uuidOrDeterministic(doc.get("orderItemProductId"), productId.toString());
                if (!linkable) {
                    unverifiedCount++;
                }

                String buyerName = nonBlank(doc.getString("buyerName"), "Customer");
                String productName = nonBlank(doc.getString("productName"), "Product");
                int rating = Math.max(1, Math.min(5, doc.getInteger("rating", 5)));
                String comment = nonBlank(doc.getString("comment"), "-");
                String status = parseStatus(doc.getString("moderationStatus"));
                String sellerResponse = doc.getString("sellerResponse");
                boolean flagged = Boolean.TRUE.equals(doc.getBoolean("isFlagged"));
                Instant now = Instant.now();

                int inserted = jdbc.update("""
                        INSERT INTO reviews (id, legacy_id, buyer_id, buyer_name, store_id, product_id,
                            product_name, order_id, order_item_product_id, rating, comment, verified_purchase,
                            moderation_status, seller_response, is_flagged, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT DO NOTHING
                        """,
                        reviewId, legacyId, buyerId, buyerName, storeId, productId, productName,
                        effectiveOrderId, orderItemProductId, rating, comment, linkable,
                        status, sellerResponse, flagged, now, now);
                if (inserted > 0) {
                    migratedCount++;
                    for (String imageUrl : safeImages(doc.get("images"))) {
                        jdbc.update("INSERT INTO review_images (id, review_id, url) VALUES (?, ?, ?)",
                                ids.nextId(), reviewId, imageUrl);
                    }
                }
            }
        }
        return new MigrationReport(sourceCount, migratedCount, unverifiedCount);
    }

    private static List<String> safeImages(Object raw) {
        if (!(raw instanceof List<?> items)) {
            return List.of();
        }
        List<String> urls = new ArrayList<>();
        for (Object entry : items) {
            if (entry instanceof String str) {
                String clean = MediaUrl.publicOrNull(str.trim());
                if (clean != null && urls.size() < 6) {
                    urls.add(clean);
                }
            }
        }
        return urls;
    }

    private static String parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return ReviewModerationStatus.APPROVED.name();
        }
        try {
            return ReviewModerationStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException ignored) {
            return ReviewModerationStatus.APPROVED.name();
        }
    }

    private static UUID uuidOrDeterministic(Object raw, String seed) {
        UUID parsed = tryUuid(raw);
        return parsed != null ? parsed : deterministicUuid(seed);
    }

    private static UUID tryUuid(Object raw) {
        if (raw == null) {
            return null;
        }
        try {
            return UUID.fromString(raw.toString().trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static UUID deterministicUuid(String seed) {
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
    }

    private static String stringId(Object id) {
        return id == null ? UUID.randomUUID().toString().substring(0, 24) : id.toString();
    }

    private static String nonBlank(String raw, String fallback) {
        return (raw == null || raw.isBlank()) ? fallback : raw.trim();
    }
}
