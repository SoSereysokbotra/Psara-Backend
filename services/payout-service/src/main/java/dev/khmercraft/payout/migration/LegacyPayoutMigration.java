package dev.khmercraft.payout.migration;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.messaging.EventJson;
import dev.khmercraft.payout.client.MediaClient;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Legacy MongoDB payout ETL (P9-T12): platform settings, payout accounts and seller payouts with
 * their lines. Lines of PENDING and PAID payouts are also written to the ledger as IN_PAYOUT and
 * PAID, so those orders can never be paid again (BR-24). Uploaded data URLs (KHQR images,
 * receipts) are moved to media-service; any that cannot be moved are quarantined (stored as
 * {@code null}) and counted, never stored as base64 (A-15).
 *
 * <p>The report's paid totals are the input to the bank reconciliation the G4 gate requires; this
 * class does not and cannot prove that reconciliation (Q-83). Open ledger lines for orders
 * delivered before cutover and not yet in a payout are not rebuilt here (Q-83).
 */
@Component
@Profile("migration")
public class LegacyPayoutMigration {

    /** Matches order-service's LegacyOrderImporter, so migrated order ids line up across services. */
    static final int ORDER_KIND = 8;
    static final int PAYOUT_ACCOUNT_KIND = 9;
    static final int SELLER_PAYOUT_KIND = 10;
    private static final Set<String> METHODS = Set.of("ABA", "ACLEDA", "WING", "OTHER_BANK");
    private static final Set<String> ACCOUNT_STATUSES = Set.of("PENDING_VERIFICATION", "VERIFIED", "REJECTED");
    private static final Set<String> PAYOUT_STATUSES = Set.of("PENDING", "PAID", "CANCELLED");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final MediaClient media;
    private final String mongoUri;
    private final String databaseName;

    public LegacyPayoutMigration(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            MediaClient media,
            @Value("${khmercraft.payout.migration.mongo-uri:mongodb://localhost:27017}") String mongoUri,
            @Value("${khmercraft.payout.migration.database:khmercraft}") String databaseName) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.media = media;
        this.mongoUri = mongoUri;
        this.databaseName = databaseName;
    }

    /**
     * Counts for the migration log. Every source record is migrated, already present (a re-run),
     * or rejected; {@code paidAmount} is what the bank reconciliation must match.
     */
    public record MigrationReport(
            Tally accounts, Tally payouts, long linesMigrated, long paidPayouts, BigDecimal paidAmount, long filesQuarantined) {

        public boolean reconciled() {
            return accounts.reconciled() && payouts.reconciled();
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
        private final Counter accounts = new Counter();
        private final Counter payouts = new Counter();
        private long linesMigrated;
        private long paidPayouts;
        private BigDecimal paidAmount = BigDecimal.ZERO;
        private long filesQuarantined;

        MigrationReport report() {
            return new MigrationReport(
                    accounts.tally(), payouts.tally(), linesMigrated, paidPayouts, paidAmount, filesQuarantined);
        }
    }

    public MigrationReport run() {
        Counters counters = new Counters();
        try (MongoClient client = MongoClients.create(mongoUri)) {
            MongoDatabase db = client.getDatabase(databaseName);
            Document settings = db.getCollection("platformsettings").find(new Document("key", "platform")).first();
            if (settings != null) {
                transactions.executeWithoutResult(status -> migrateSettings(settings));
            }
            for (Document doc : db.getCollection("payoutaccounts").find()) {
                counters.accounts.source++;
                migrateAccount(doc, counters);
            }
            for (Document doc : db.getCollection("sellerpayouts").find()) {
                counters.payouts.source++;
                migratePayout(doc, counters);
            }
        }
        return counters.report();
    }

    private void migrateSettings(Document doc) {
        jdbc.update("""
                UPDATE platform_settings SET commission_rate = ?, payout_schedule = ?, payout_weekday = ?, hold_days = ?,
                    minimum_payout = ?, updated_at = now()
                WHERE key = 'platform'""",
                money(doc.get("commissionRate"), "3"),
                enumOr(doc.getString("payoutSchedule"), Set.of("WEEKLY", "BIWEEKLY", "MONTHLY"), "WEEKLY"),
                intOr(doc.get("payoutWeekday"), 5),
                intOr(doc.get("holdDays"), 7),
                money(doc.get("minimumPayout"), "10"));
    }

    private void migrateAccount(Document doc, Counters counters) {
        String legacyId = objectId(doc.get("_id"));
        String storeObjectId = objectId(doc.get("storeId"));
        String userObjectId = objectId(doc.get("userId"));
        String method = doc.getString("method");
        String accountNumber = doc.getString("accountNumber");
        if (legacyId == null || storeObjectId == null || userObjectId == null || !METHODS.contains(method)
                || accountNumber == null || accountNumber.isBlank()) {
            counters.accounts.rejected++;
            return;
        }
        UUID userId = LegacyIds.toUuid(userObjectId, LegacyIds.USER);
        String khqr = moveFile(userId, doc.getString("khqrImage"), "khqrImage", counters);
        String verifiedBy = objectId(doc.get("verifiedBy"));
        Integer inserted = transactions.execute(status -> jdbc.update("""
                INSERT INTO payout_accounts (id, legacy_id, store_id, user_id, method, bank_name, account_name,
                    account_number, phone, khqr_image_url, status, verified_at, verified_by, rejection_reason,
                    created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING""",
                LegacyIds.toUuid(legacyId, PAYOUT_ACCOUNT_KIND), legacyId,
                LegacyIds.toUuid(storeObjectId, LegacyIds.STORE), userId, method,
                "OTHER_BANK".equals(method) ? truncate(doc.getString("bankName"), 80) : null,
                truncate(nonBlank(doc.getString("accountName"), "-"), 120), truncate(accountNumber.trim(), 40),
                truncate(doc.getString("phone"), 30), khqr,
                enumOr(doc.getString("status"), ACCOUNT_STATUSES, "PENDING_VERIFICATION"),
                timestamp(doc.get("verifiedAt")),
                verifiedBy == null ? null : LegacyIds.toUuid(verifiedBy, LegacyIds.USER),
                truncate(doc.getString("rejectionReason"), 500),
                timestampOrNow(doc.get("createdAt")), timestampOrNow(doc.get("updatedAt"))));
        if (inserted != null && inserted > 0) {
            counters.accounts.migrated++;
        } else {
            counters.accounts.alreadyPresent++;
        }
    }

    private void migratePayout(Document doc, Counters counters) {
        String legacyId = objectId(doc.get("_id"));
        String storeObjectId = objectId(doc.get("storeId"));
        String userObjectId = objectId(doc.get("userId"));
        String createdByObjectId = objectId(doc.get("createdBy"));
        String status = doc.getString("status");
        if (legacyId == null || storeObjectId == null || userObjectId == null || createdByObjectId == null
                || !PAYOUT_STATUSES.contains(status)) {
            counters.payouts.rejected++;
            return;
        }
        UUID payoutId = LegacyIds.toUuid(legacyId, SELLER_PAYOUT_KIND);
        UUID storeId = LegacyIds.toUuid(storeObjectId, LegacyIds.STORE);
        UUID userId = LegacyIds.toUuid(userObjectId, LegacyIds.USER);
        UUID createdBy = LegacyIds.toUuid(createdByObjectId, LegacyIds.USER);
        String paidByObjectId = objectId(doc.get("paidBy"));
        String proofUrl = moveFile(createdBy, doc.getString("proofUrl"), "proofUrl", counters);
        BigDecimal amount = money(doc.get("amount"), "0");
        Document account = doc.get("account", Document.class);
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("method", account == null ? null : account.getString("method"));
        snapshot.put("bankName", account == null ? null : account.getString("bankName"));
        snapshot.put("accountName", account == null ? null : account.getString("accountName"));
        snapshot.put("accountNumber", account == null ? null : account.getString("accountNumber"));
        List<Document> lines = doc.getList("lines", Document.class, List.of());
        Integer migrated = transactions.execute(tx -> {
            int inserted = jdbc.update("""
                    INSERT INTO seller_payouts (id, legacy_id, payout_number, store_id, store_name, user_id, amount, currency,
                        commission_rate, gross_sales, commission_total, account_snapshot, status, created_by, reference,
                        proof_url, note, paid_at, paid_by, cancelled_at, cancel_reason, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'USD', ?, ?, ?, CAST(? AS JSONB), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT DO NOTHING""",
                    payoutId, legacyId, truncate(nonBlank(doc.getString("payoutNumber"), "PO-" + legacyId), 40),
                    storeId, truncate(nonBlank(doc.getString("storeName"), "Store"), 160), userId, amount.max(BigDecimal.ZERO),
                    money(doc.get("commissionRate"), "0"), money(doc.get("grossSales"), "0"),
                    money(doc.get("commissionTotal"), "0"), EventJson.write(snapshot), status, createdBy,
                    truncate(doc.getString("reference"), 120), proofUrl, truncate(doc.getString("note"), 500),
                    timestamp(doc.get("paidAt")),
                    paidByObjectId == null ? null : LegacyIds.toUuid(paidByObjectId, LegacyIds.USER),
                    timestamp(doc.get("cancelledAt")), truncate(doc.getString("cancelReason"), 500),
                    timestampOrNow(doc.get("createdAt")), timestampOrNow(doc.get("updatedAt")));
            if (inserted == 0) {
                return -1;
            }
            int index = 0;
            for (Document line : lines) {
                insertLine(payoutId, storeId, userId, status, legacyId, index++, line);
            }
            return lines.size();
        });
        if (migrated == null || migrated < 0) {
            counters.payouts.alreadyPresent++;
            return;
        }
        counters.payouts.migrated++;
        counters.linesMigrated += migrated;
        if ("PAID".equals(status)) {
            counters.paidPayouts++;
            counters.paidAmount = counters.paidAmount.add(amount);
        }
    }

    private void insertLine(UUID payoutId, UUID storeId, UUID userId, String status, String legacyId, int index,
            Document line) {
        String orderObjectId = objectId(line.get("orderId"));
        UUID orderId = orderObjectId != null
                ? LegacyIds.toUuid(orderObjectId, ORDER_KIND)
                : UUID.nameUUIDFromBytes((legacyId + ":order:" + index).getBytes(StandardCharsets.UTF_8));
        String collectedBy = enumOr(line.getString("collectedBy"), Set.of("KHMERCRAFT", "SELLER"), "KHMERCRAFT");
        Timestamp deliveredAt = timestampOrNow(line.get("deliveredAt"));
        BigDecimal gross = money(line.get("gross"), "0");
        BigDecimal refunded = money(line.get("refunded"), "0");
        BigDecimal commission = money(line.get("commission"), "0");
        BigDecimal net = money(line.get("net"), "0");
        String orderNumber = truncate(nonBlank(line.getString("orderNumber"), "-"), 20);
        String paymentMethod = truncate(nonBlank(line.getString("paymentMethod"), "UNKNOWN"), 20);
        boolean active = !"CANCELLED".equals(status);
        jdbc.update("""
                INSERT INTO payout_lines (id, payout_id, store_id, order_id, order_number, payment_method, collected_by,
                    delivered_at, gross, refunded, commission, net, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                UUID.nameUUIDFromBytes((legacyId + ":line:" + index).getBytes(StandardCharsets.UTF_8)), payoutId, storeId,
                orderId, orderNumber, paymentMethod, collectedBy, deliveredAt, gross, refunded, commission, net,
                active ? "ACTIVE" : "RELEASED");
        if (active) {
            jdbc.update("""
                    INSERT INTO payable_ledger (id, store_id, seller_user_id, order_id, order_number, payment_method,
                        collected_by, delivered_at, order_subtotal, order_total, gross, refunded, commission, net, status,
                        available_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (order_id, store_id) DO UPDATE SET status = EXCLUDED.status""",
                    UUID.nameUUIDFromBytes((legacyId + ":ledger:" + index).getBytes(StandardCharsets.UTF_8)), storeId, userId,
                    orderId, orderNumber, paymentMethod, collectedBy, deliveredAt, gross, gross, gross, refunded, commission,
                    net, "PAID".equals(status) ? "PAID" : "IN_PAYOUT", deliveredAt);
        }
    }

    /** Moves a legacy data URL to media-service; a failure is counted and the file left out (A-15). */
    private String moveFile(UUID ownerId, String dataUrl, String field, Counters counters) {
        if (dataUrl == null || dataUrl.isBlank()) {
            return null;
        }
        if (!dataUrl.startsWith("data:")) {
            return dataUrl.startsWith("https://") ? dataUrl : null;
        }
        try {
            // A receipt may be a PDF (BUG-042); the KHQR code is an image.
            return "proofUrl".equals(field)
                    ? media.storeDocument(ownerId, dataUrl, field)
                    : media.store(ownerId, dataUrl, field);
        } catch (PlatformException failed) {
            counters.filesQuarantined++;
            return null;
        }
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
