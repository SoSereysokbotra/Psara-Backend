package dev.khmercraft.payout.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.payout.client.MediaClient;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.MongoDBContainer;

/** P9-T12: the payout ETL from a real MongoDB with documents shaped like the legacy models. */
class LegacyPayoutMigrationIT extends AbstractIntegrationTest {

    private static final MongoDBContainer MONGO = new MongoDBContainer("mongo:8.0");
    private static final String PNG = "data:image/png;base64,iVBORw0KGgo=";
    private static final AtomicInteger UPLOADS = new AtomicInteger();
    private static HttpServer media;
    private static MongoClient mongo;

    @DynamicPropertySource
    static void mediaStub(DynamicPropertyRegistry registry) throws IOException {
        if (media == null) {
            media = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            media.createContext("/internal/media/from-data-uri", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                int status = body.contains("REJECTME") ? 415 : 200;
                byte[] bytes = (status == 200
                        ? "{\"id\":\"%s\",\"url\":\"https://cdn.psara.test/legacy/%d\"}".formatted(UUID.randomUUID(),
                                UPLOADS.incrementAndGet())
                        : "{}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            media.start();
        }
        registry.add("khmercraft.payout.media-service-uri", () -> "http://127.0.0.1:" + media.getAddress().getPort());
    }

    @BeforeAll
    static void startMongo() {
        MONGO.start();
        mongo = MongoClients.create(MONGO.getConnectionString());
    }

    @AfterAll
    static void stop() {
        mongo.close();
        MONGO.stop();
        if (media != null) {
            media.stop(0);
            media = null;
        }
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MediaClient mediaClient;

    private MongoDatabase legacy;

    @BeforeEach
    void clean() {
        for (String table : List.of("payout_lines", "seller_payouts", "payable_ledger", "payout_accounts")) {
            jdbc.update("DELETE FROM " + table);
        }
        legacy = mongo.getDatabase("legacy");
        legacy.drop();
    }

    @Test
    void migratesSettingsAccountsPayoutsAndLocksPaidOrders() {
        ObjectId store = new ObjectId();
        ObjectId owner = new ObjectId();
        ObjectId admin = new ObjectId();
        ObjectId paidOrder = new ObjectId();
        ObjectId pendingOrder = new ObjectId();
        ObjectId cancelledOrder = new ObjectId();
        Date delivered = Date.from(Instant.parse("2026-11-20T03:00:00Z"));

        legacy.getCollection("platformsettings").insertOne(new Document("key", "platform")
                .append("commissionRate", 4.5).append("payoutSchedule", "BIWEEKLY").append("payoutWeekday", 2)
                .append("holdDays", 10).append("minimumPayout", 20));
        legacy.getCollection("payoutaccounts").insertMany(List.of(
                new Document("_id", new ObjectId()).append("storeId", store).append("userId", owner)
                        .append("method", "ABA").append("accountName", "Sok Dara").append("accountNumber", "000123456789")
                        .append("khqrImage", PNG).append("status", "VERIFIED").append("verifiedBy", admin)
                        .append("verifiedAt", delivered),
                new Document("_id", new ObjectId()).append("storeId", new ObjectId()).append("userId", new ObjectId())
                        .append("method", "PAYPAL").append("accountName", "Bad").append("accountNumber", "1234")));
        legacy.getCollection("sellerpayouts").insertMany(List.of(
                payout(store, owner, admin, "PAID", paidOrder, delivered, PNG).append("paidAt", delivered)
                        .append("paidBy", admin).append("reference", "ABA-1"),
                payout(store, owner, admin, "PENDING", pendingOrder, delivered, null),
                payout(store, owner, admin, "CANCELLED", cancelledOrder, delivered, PNG + "REJECTME")
                        .append("cancelReason", "Wrong account").append("cancelledAt", delivered)));

        LegacyPayoutMigration migration = new LegacyPayoutMigration(
                jdbc, transactionManager, mediaClient, MONGO.getConnectionString(), "legacy");
        LegacyPayoutMigration.MigrationReport report = migration.run();

        assertThat(report.accounts()).isEqualTo(new LegacyPayoutMigration.Tally(2, 1, 0, 1));
        assertThat(report.payouts()).isEqualTo(new LegacyPayoutMigration.Tally(3, 3, 0, 0));
        assertThat(report.reconciled()).isTrue();
        assertThat(report.linesMigrated()).isEqualTo(3);
        assertThat(report.paidPayouts()).isEqualTo(1);
        assertThat(report.paidAmount()).isEqualByComparingTo("97.00");
        assertThat(report.filesQuarantined()).isEqualTo(1);

        Map<String, Object> settings = jdbc.queryForMap("SELECT * FROM platform_settings WHERE key = 'platform'");
        assertThat((BigDecimal) settings.get("commission_rate")).isEqualByComparingTo("4.50");
        assertThat(settings.get("payout_schedule")).isEqualTo("BIWEEKLY");
        assertThat(settings.get("hold_days")).isEqualTo(10);

        UUID storeId = LegacyIds.toUuid(store.toHexString(), LegacyIds.STORE);
        Map<String, Object> account = jdbc.queryForMap("SELECT * FROM payout_accounts WHERE store_id = ?", storeId);
        assertThat(account.get("status")).isEqualTo("VERIFIED");
        assertThat((String) account.get("khqr_image_url")).startsWith("https://cdn.psara.test/legacy/");

        assertThat(jdbc.queryForList("SELECT status FROM payable_ledger ORDER BY status", String.class))
                .containsExactly("IN_PAYOUT", "PAID");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payout_lines WHERE status = 'RELEASED'", Long.class)).isEqualTo(1);
        UUID paidOrderId = LegacyIds.toUuid(paidOrder.toHexString(), LegacyPayoutMigration.ORDER_KIND);
        assertThat(jdbc.queryForObject("SELECT status FROM payable_ledger WHERE order_id = ?", String.class, paidOrderId))
                .isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM seller_payouts WHERE proof_url LIKE 'data:%'", Long.class))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT proof_url FROM seller_payouts WHERE status = 'CANCELLED'", String.class))
                .isNull();

        LegacyPayoutMigration.MigrationReport rerun = migration.run();
        assertThat(rerun.payouts()).isEqualTo(new LegacyPayoutMigration.Tally(3, 0, 3, 0));
        assertThat(rerun.accounts()).isEqualTo(new LegacyPayoutMigration.Tally(2, 0, 1, 1));
        assertThat(rerun.reconciled()).isTrue();
    }

    private static Document payout(
            ObjectId store, ObjectId owner, ObjectId admin, String status, ObjectId order, Date delivered, String proof) {
        Document line = new Document("orderId", order).append("orderNumber", "KC-" + order.toHexString().substring(18))
                .append("paymentMethod", "ABA_PAYWAY").append("collectedBy", "KHMERCRAFT").append("deliveredAt", delivered)
                .append("gross", 100).append("refunded", 0).append("commission", 3).append("net", 97);
        Document payout = new Document("_id", new ObjectId()).append("payoutNumber", "PO-20261201-" + status)
                .append("storeId", store).append("storeName", "Angkor Silk Studio").append("userId", owner)
                .append("amount", 97).append("currency", "USD").append("commissionRate", 3).append("grossSales", 100)
                .append("commissionTotal", 3).append("lines", List.of(line)).append("orderIds", List.of(order))
                .append("account", new Document("method", "ABA").append("accountName", "Sok Dara")
                        .append("accountNumber", "000123456789"))
                .append("status", status).append("createdBy", admin).append("createdAt", delivered);
        if (proof != null) {
            payout.append("proofUrl", proof);
        }
        return payout;
    }
}
