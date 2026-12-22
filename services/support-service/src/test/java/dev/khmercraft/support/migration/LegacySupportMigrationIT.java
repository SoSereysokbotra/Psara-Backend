package dev.khmercraft.support.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.support.migration.LegacySupportMigration.MigrationReport;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.MongoDBContainer;

/** P12-T6: the support ETL from a real MongoDB with documents shaped like the legacy {@code SupportCase} model. */
class LegacySupportMigrationIT extends AbstractIntegrationTest {

    private static final MongoDBContainer MONGO = new MongoDBContainer("mongo:8.0");
    private static MongoClient mongo;

    @BeforeAll
    static void startMongo() {
        MONGO.start();
        mongo = MongoClients.create(MONGO.getConnectionString());
    }

    @AfterAll
    static void stop() {
        mongo.close();
        MONGO.stop();
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private MongoDatabase legacy;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM support_messages");
        jdbc.update("DELETE FROM support_cases");
        jdbc.execute("ALTER SEQUENCE support_case_number_seq RESTART WITH 1");
        legacy = mongo.getDatabase("legacy");
        legacy.drop();
    }

    @Test
    void migratesCasesWithTheirThreadsOnceAndMovesTheNumberingPastThem() {
        ObjectId store = new ObjectId();
        ObjectId seller = new ObjectId();
        ObjectId first = new ObjectId();
        ObjectId duplicateNumber = new ObjectId();
        ObjectId odd = new ObjectId();
        ObjectId firstReply = new ObjectId();

        legacy.getCollection("supportcases").insertMany(List.of(
                new Document("_id", first).append("storeId", store).append("sellerUserId", seller)
                        .append("caseNumber", "CASE-2025-0041").append("subject", "Payout late").append("category", "BILLING")
                        .append("description", "Where is it?").append("priority", "HIGH").append("status", "IN_PROGRESS")
                        .append("createdAt", date("2025-11-02T03:00:00Z")).append("updatedAt", date("2025-11-03T03:00:00Z"))
                        .append("messages", List.of(
                                new Document("senderRole", "SELLER").append("senderName", "Sokha").append("text", "Where is it?")
                                        .append("createdAt", date("2025-11-02T03:00:00Z")),
                                new Document("_id", firstReply).append("senderRole", "ADMIN").append("senderName", "Dara")
                                        .append("text", "Checking").append("createdAt", date("2025-11-03T03:00:00Z")),
                                new Document("senderRole", "ROBOT").append("senderName", "Bot").append("text", "beep"),
                                new Document("senderRole", "SELLER").append("senderName", "Sokha").append("text", " "))),
                // The legacy "count + 1" numbering gave two cases one number.
                new Document("_id", duplicateNumber).append("storeId", store).append("sellerUserId", seller)
                        .append("caseNumber", "CASE-2025-0041").append("subject", "Banner").append("description", "Rejected")
                        .append("createdAt", date("2025-11-02T04:00:00Z")),
                new Document("_id", odd).append("storeId", store).append("sellerUserId", seller)
                        .append("caseNumber", "CASE-2026-0007").append("subject", "Odd values").append("category", "COMPLAINT")
                        .append("priority", "ASAP").append("status", "SNOOZED").append("description", "")
                        .append("messages", List.of(new Document("senderRole", "SUPPORT").append("text", "Hello"))),
                new Document("_id", new ObjectId()).append("storeId", store).append("caseNumber", "CASE-2026-0008")
                        .append("subject", "No seller")));

        MigrationReport report = migration().run();
        assertThat(report.source()).isEqualTo(4);
        assertThat(report.migrated()).isEqualTo(3);
        assertThat(report.rejected()).isEqualTo(1);
        assertThat(report.renumbered()).isEqualTo(1);
        assertThat(report.messagesMigrated()).isEqualTo(3);
        assertThat(report.messagesRejected()).isEqualTo(2);
        assertThat(report.reconciled()).isTrue();
        assertThat(report.nextCaseNumber()).as("past CASE-2025-0041").isEqualTo(42);

        Map<String, Object> migrated = jdbc.queryForMap("SELECT * FROM support_cases WHERE legacy_id = ?", first.toHexString());
        assertThat(migrated.get("id")).isEqualTo(LegacyIds.toUuid(first.toHexString(), LegacySupportMigration.CASE_KIND));
        assertThat(migrated.get("store_id")).isEqualTo(LegacyIds.toUuid(store.toHexString(), LegacyIds.STORE));
        assertThat(migrated.get("seller_user_id")).isEqualTo(LegacyIds.toUuid(seller.toHexString(), LegacyIds.USER));
        assertThat(migrated.get("case_number")).isEqualTo("CASE-2025-0041");
        assertThat(migrated.get("category")).isEqualTo("BILLING");
        assertThat(migrated.get("priority")).isEqualTo("HIGH");
        assertThat(migrated.get("status")).isEqualTo("IN_PROGRESS");
        assertThat(((Timestamp) migrated.get("updated_at")).toInstant()).isEqualTo(Instant.parse("2025-11-03T03:00:00Z"));

        List<Map<String, Object>> thread = jdbc.queryForList(
                "SELECT * FROM support_messages WHERE case_id = ? ORDER BY created_at, id", migrated.get("id"));
        assertThat(thread).hasSize(2);
        assertThat(thread.get(0).get("sender_name")).isEqualTo("Sokha");
        assertThat(thread.get(0).get("sender_user_id")).isNull();
        assertThat(thread.get(1).get("id")).isEqualTo(LegacyIds.toUuid(firstReply.toHexString(), LegacySupportMigration.MESSAGE_KIND));
        assertThat(thread.get(1).get("sender_role")).isEqualTo("ADMIN");

        assertThat(jdbc.queryForObject("SELECT case_number FROM support_cases WHERE legacy_id = ?", String.class,
                duplicateNumber.toHexString())).isEqualTo("CASE-2025-0041-" + duplicateNumber.toHexString().substring(18));
        Map<String, Object> defaults = jdbc.queryForMap("SELECT * FROM support_cases WHERE legacy_id = ?", odd.toHexString());
        assertThat(defaults.get("category")).isEqualTo("OTHER");
        assertThat(defaults.get("priority")).isEqualTo("MEDIUM");
        assertThat(defaults.get("status")).isEqualTo("OPEN");
        assertThat(defaults.get("description")).as("the subject stands in").isEqualTo("Odd values");
        assertThat(jdbc.queryForObject("SELECT sender_name FROM support_messages WHERE case_id = ?", String.class,
                defaults.get("id"))).isEqualTo("Psara Support");

        MigrationReport again = migration().run();
        assertThat(again.alreadyPresent()).isEqualTo(3);
        assertThat(again.migrated()).isZero();
        assertThat(again.messagesMigrated()).isZero();
        assertThat(again.reconciled()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_messages", Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT nextval('support_case_number_seq')", Long.class))
                .as("a new case never reuses a legacy number").isEqualTo(42);
    }

    @Test
    void anEmptyLegacyCollectionMigratesNothing() {
        MigrationReport report = migration().run();
        assertThat(report.source()).isZero();
        assertThat(report.reconciled()).isTrue();
        assertThat(report.nextCaseNumber()).isPositive();
    }

    private LegacySupportMigration migration() {
        return new LegacySupportMigration(jdbc, transactionManager, MONGO.getConnectionString(), "legacy");
    }

    private static Date date(String instant) {
        return Date.from(Instant.parse(instant));
    }
}
