package dev.khmercraft.support.migration;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.support.domain.CaseNumbers;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Legacy MongoDB support ETL (P12-T6): the {@code supportcases} collection and the messages embedded in each
 * case.
 *
 * <p>Ids are derived from the legacy ObjectIds (store and seller ids as every service derives them), so a
 * re-run inserts nothing twice; a case's messages are written only together with the case. A legacy case
 * number keeps its value; the legacy "count + 1" could give two cases one number, and the later one then gets
 * the end of its ObjectId appended, so both survive. Afterwards the case-number sequence is moved past the
 * highest legacy number, so a new case never takes a migrated one's number.
 */
@Component
@Profile("migration")
public class LegacySupportMigration {

    static final int CASE_KIND = 16;
    static final int MESSAGE_KIND = 17;
    private static final Set<String> CATEGORIES = Set.of("ORDER", "MODERATION", "BILLING", "ADVERTISEMENT", "TECHNICAL", "OTHER");
    private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH", "URGENT");
    private static final Set<String> STATUSES = Set.of("DRAFT", "OPEN", "IN_PROGRESS", "WAITING_FOR_SELLER", "RESOLVED", "CLOSED");
    private static final Set<String> SENDER_ROLES = Set.of("SELLER", "ADMIN", "SUPPORT");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final String mongoUri;
    private final String databaseName;

    public LegacySupportMigration(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            @Value("${khmercraft.support.migration.mongo-uri:mongodb://localhost:27017}") String mongoUri,
            @Value("${khmercraft.support.migration.database:khmercraft}") String databaseName) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.mongoUri = mongoUri;
        this.databaseName = databaseName;
    }

    /**
     * Counts for the migration log. Every case is migrated, already present (a re-run) or rejected; a message
     * that cannot be kept (no text, unknown role) is counted, not fatal. {@code renumbered} counts the cases that
     * shared a legacy number.
     */
    public record MigrationReport(
            long source, long migrated, long alreadyPresent, long rejected, long renumbered, long messagesMigrated,
            long messagesRejected, long nextCaseNumber) {

        public boolean reconciled() {
            return source == migrated + alreadyPresent + rejected;
        }
    }

    private static final class Counters {
        private long source;
        private long migrated;
        private long alreadyPresent;
        private long rejected;
        private long renumbered;
        private long messagesMigrated;
        private long messagesRejected;
    }

    public MigrationReport run() {
        Counters counters = new Counters();
        try (MongoClient client = MongoClients.create(mongoUri)) {
            MongoDatabase db = client.getDatabase(databaseName);
            for (Document doc : db.getCollection("supportcases").find().sort(new Document("createdAt", 1).append("_id", 1))) {
                counters.source++;
                migrateCase(doc, counters);
            }
        }
        long next = advanceSequence();
        return new MigrationReport(counters.source, counters.migrated, counters.alreadyPresent, counters.rejected,
                counters.renumbered, counters.messagesMigrated, counters.messagesRejected, next);
    }

    private void migrateCase(Document doc, Counters counters) {
        String legacyId = objectId(doc.get("_id"));
        String storeId = objectId(doc.get("storeId"));
        String sellerId = objectId(doc.get("sellerUserId"));
        String caseNumber = truncate(doc.getString("caseNumber"), 40);
        String subject = truncate(doc.getString("subject"), 200);
        String description = nonBlank(doc.getString("description"), subject);
        if (legacyId == null || storeId == null || sellerId == null || caseNumber == null || subject == null) {
            counters.rejected++;
            return;
        }
        Integer present = jdbc.queryForObject("SELECT count(*) FROM support_cases WHERE legacy_id = ?", Integer.class, legacyId);
        if (present != null && present > 0) {
            counters.alreadyPresent++;
            return;
        }
        UUID id = LegacyIds.toUuid(legacyId, CASE_KIND);
        String number = caseNumber;
        Integer taken = jdbc.queryForObject("SELECT count(*) FROM support_cases WHERE case_number = ?", Integer.class, number);
        if (taken != null && taken > 0) {
            number = truncate(caseNumber, 40 - 7) + "-" + legacyId.substring(18);
            counters.renumbered++;
        }
        Timestamp createdAt = timestampOr(doc.get("createdAt"), Timestamp.from(Instant.now()));
        Timestamp updatedAt = timestampOr(doc.get("updatedAt"), createdAt);
        String finalNumber = number;
        List<?> rawMessages = doc.get("messages") instanceof List<?> list ? list : List.of();
        long[] messageCounts = new long[2];
        try {
            transactions.executeWithoutResult(tx -> {
                jdbc.update("""
                        INSERT INTO support_cases (id, legacy_id, store_id, seller_user_id, case_number, subject, category,
                            description, priority, status, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                        id, legacyId, LegacyIds.toUuid(storeId, LegacyIds.STORE), LegacyIds.toUuid(sellerId, LegacyIds.USER),
                        finalNumber, subject, enumOr(doc.getString("category"), CATEGORIES, "OTHER"), description,
                        enumOr(doc.getString("priority"), PRIORITIES, "MEDIUM"),
                        enumOr(doc.getString("status"), STATUSES, "OPEN"), createdAt, updatedAt);
                for (int index = 0; index < rawMessages.size(); index++) {
                    if (insertMessage(id, legacyId, index, rawMessages.get(index), createdAt)) {
                        messageCounts[0]++;
                    } else {
                        messageCounts[1]++;
                    }
                }
            });
        } catch (DataIntegrityViolationException conflict) {
            counters.rejected++;
            return;
        }
        counters.migrated++;
        counters.messagesMigrated += messageCounts[0];
        counters.messagesRejected += messageCounts[1];
    }

    private boolean insertMessage(UUID caseId, String caseLegacyId, int index, Object raw, Timestamp caseCreatedAt) {
        if (!(raw instanceof Document message)) {
            return false;
        }
        String role = message.getString("senderRole");
        String text = message.getString("text");
        if (role == null || !SENDER_ROLES.contains(role) || text == null || text.isBlank()) {
            return false;
        }
        String messageObjectId = objectId(message.get("_id"));
        UUID id = messageObjectId != null
                ? LegacyIds.toUuid(messageObjectId, MESSAGE_KIND)
                : UUID.nameUUIDFromBytes(("support-message:" + caseLegacyId + ":" + index).getBytes(StandardCharsets.UTF_8));
        String fallbackName = "SELLER".equals(role) ? "Store Owner" : "Psara Support";
        jdbc.update("""
                INSERT INTO support_messages (id, case_id, sender_user_id, sender_role, sender_name, text, created_at)
                VALUES (?, ?, NULL, ?, ?, ?, ?)""",
                id, caseId, role, truncate(nonBlank(message.getString("senderName"), fallbackName), 160), text,
                timestampOr(message.get("createdAt"), caseCreatedAt));
        return true;
    }

    /** Moves the case-number sequence past every number already used; returns the next number a new case gets. */
    private long advanceSequence() {
        long highest = jdbc.queryForList("SELECT case_number FROM support_cases", String.class).stream()
                .mapToLong(CaseNumbers::sequenceOf)
                .max()
                .orElse(0);
        Long current = jdbc.queryForObject(
                "SELECT CASE WHEN is_called THEN last_value ELSE last_value - 1 END FROM support_case_number_seq", Long.class);
        long used = Math.max(highest, current == null ? 0 : current);
        if (used > 0) {
            jdbc.queryForObject("SELECT setval('support_case_number_seq', ?, true)", Long.class, used);
        }
        return used + 1;
    }

    private static String objectId(Object raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.toString();
        return value.matches("^[0-9a-fA-F]{24}$") ? value.toLowerCase(Locale.ROOT) : null;
    }

    private static String enumOr(String raw, Set<String> allowed, String fallback) {
        return raw != null && allowed.contains(raw) ? raw : fallback;
    }

    private static Timestamp timestampOr(Object raw, Timestamp fallback) {
        return raw instanceof Date date ? Timestamp.from(date.toInstant()) : fallback;
    }

    private static String truncate(String raw, int max) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
    }

    private static String nonBlank(String raw, String fallback) {
        return raw == null || raw.isBlank() ? fallback : raw;
    }
}
