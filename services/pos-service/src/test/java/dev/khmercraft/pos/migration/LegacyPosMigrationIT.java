package dev.khmercraft.pos.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.pos.migration.LegacyPosMigration.MigrationReport;
import dev.khmercraft.pos.migration.LegacyPosMigration.Tally;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

/** P11-T12: the POS ETL from a real MongoDB with documents shaped like the legacy models. */
class LegacyPosMigrationIT extends AbstractIntegrationTest {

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
        for (String table : List.of("pos_cash_movements", "pos_shifts", "pos_registers", "pos_khqr_settings")) {
            jdbc.update("DELETE FROM " + table);
        }
        legacy = mongo.getDatabase("legacy");
        legacy.drop();
    }

    @Test
    void migratesRegistersShiftsMovementsAndKhqrOnceWithAnOpeningBalancePerStore() {
        ObjectId store = new ObjectId();
        ObjectId otherStore = new ObjectId();
        ObjectId seller = new ObjectId();
        ObjectId register = new ObjectId();
        ObjectId oldShift = new ObjectId();
        ObjectId lastShift = new ObjectId();
        ObjectId openShift = new ObjectId();

        legacy.getCollection("posregisters").insertMany(List.of(
                new Document("_id", register).append("storeId", store).append("name", "Main Register")
                        .append("registerNumber", "REG-01").append("status", "ACTIVE").append("currentShiftId", lastShift)
                        .append("currentCashierId", seller)
                        .append("settings", new Document("receiptHeader", "Welcome!").append("defaultTaxRate", 10)
                                .append("allowKhqr", false).append("autoPrintReceipt", "yes")),
                new Document("_id", new ObjectId()).append("storeId", store).append("name", "Twin")
                        .append("registerNumber", "REG-01"),
                new Document("_id", new ObjectId()).append("storeId", store).append("registerNumber", "REG-03")));
        legacy.getCollection("posshifts").insertMany(List.of(
                shift(oldShift, store, seller, register, "CLOSED", "2026-11-01T01:00:00Z")
                        .append("startingCash", 50).append("cashSales", 30.5).append("expectedCash", 80.5)
                        .append("actualCash", 80).append("closedAt", date("2026-11-01T11:00:00Z")),
                shift(lastShift, store, seller, register, "CLOSED", "2026-12-20T01:00:00Z")
                        .append("startingCash", 80).append("cashSales", 40).append("khqrSales", 15).append("totalSales", 55)
                        .append("cashOut", 10).append("refundsTotal", 5).append("returnsCount", 1).append("expectedCash", 105)
                        .append("actualCash", 104.25).append("variance", -0.75).append("closedAt", date("2026-12-20T11:00:00Z"))
                        .append("cashMovements", List.of(
                                new Document("type", "IN").append("amount", 80).append("reason", "Opening float")
                                        .append("timestamp", date("2026-12-20T01:00:00Z")).append("cashierName", "Dara"),
                                new Document("type", "OUT").append("amount", 10).append("reason", "Ice")
                                        .append("timestamp", date("2026-12-20T05:00:00Z")),
                                new Document("type", "OUT").append("amount", 0).append("reason", "Nothing"),
                                new Document("type", "SIDEWAYS").append("amount", 3))),
                shift(openShift, otherStore, seller, null, "OPEN", "2026-12-21T01:00:00Z")
                        .append("startingCash", 20).append("expectedCash", 27.5),
                new Document("_id", new ObjectId()).append("storeId", store).append("cashierName", "No seller")));
        legacy.getCollection("sellers").insertMany(List.of(
                new Document("_id", store).append("name", "Angkor Silk").append("posKhqr",
                        new Document("bakongAccountId", "Angkor@ABA").append("merchantName", "Angkor Silk").append("city", "Siem Reap")),
                new Document("_id", otherStore).append("name", "Broken").append("posKhqr",
                        new Document("bakongAccountId", "not an account").append("merchantName", "Broken")),
                new Document("_id", new ObjectId()).append("name", "No KHQR").append("posKhqr", null),
                new Document("_id", new ObjectId()).append("name", "Never set")));

        MigrationReport first = migration().run();

        assertThat(first.registers()).isEqualTo(new Tally(3, 1, 0, 2));
        assertThat(first.shifts()).isEqualTo(new Tally(4, 3, 0, 1));
        assertThat(first.khqrSettings()).isEqualTo(new Tally(2, 1, 0, 1));
        assertThat(first.movementsMigrated()).isEqualTo(2);
        assertThat(first.movementsRejected()).isEqualTo(2);
        assertThat(first.reconciled()).isTrue();
        UUID storeId = LegacyIds.toUuid(store.toHexString(), LegacyIds.STORE);
        UUID otherStoreId = LegacyIds.toUuid(otherStore.toHexString(), LegacyIds.STORE);
        assertThat(first.openingBalances()).as("counted cash of the last closed shift; expected cash of an open one")
                .containsOnlyKeys(storeId, otherStoreId);
        assertThat(first.openingBalances().get(storeId)).isEqualByComparingTo("104.25");
        assertThat(first.openingBalances().get(otherStoreId)).isEqualByComparingTo("27.50");

        UUID registerId = LegacyIds.toUuid(register.toHexString(), LegacyPosMigration.REGISTER_KIND);
        Map<String, Object> reg = jdbc.queryForMap("SELECT * FROM pos_registers WHERE id = ?", registerId);
        assertThat(reg.get("store_id")).isEqualTo(storeId);
        assertThat(reg.get("location")).isEqualTo("Main Counter");
        assertThat(reg.get("current_shift_id")).isEqualTo(LegacyIds.toUuid(lastShift.toHexString(), LegacyPosMigration.SHIFT_KIND));
        String settings = jdbc.queryForObject("SELECT settings::text FROM pos_registers WHERE id = ?", String.class, registerId);
        assertThat(settings).contains("\"receiptHeader\": \"Welcome!\"").contains("\"defaultTaxRate\": 10")
                .contains("\"allowKhqr\": false").contains("\"autoPrintReceipt\": false").contains("Goods sold can be exchanged");

        UUID last = LegacyIds.toUuid(lastShift.toHexString(), LegacyPosMigration.SHIFT_KIND);
        Map<String, Object> shift = jdbc.queryForMap("SELECT * FROM pos_shifts WHERE id = ?", last);
        assertThat(shift.get("register_id")).isEqualTo(registerId);
        assertThat(shift.get("status")).isEqualTo("CLOSED");
        assertThat((BigDecimal) shift.get("expected_cash")).isEqualByComparingTo("105.00");
        assertThat((BigDecimal) shift.get("variance")).isEqualByComparingTo("-0.75");
        assertThat((BigDecimal) shift.get("refunds_total")).isEqualByComparingTo("5.00");
        assertThat(shift.get("returns_count")).isEqualTo(1);
        BigDecimal oldVariance = jdbc.queryForObject("SELECT variance FROM pos_shifts WHERE legacy_id = ?", BigDecimal.class,
                oldShift.toHexString());
        assertThat(oldVariance).as("computed when the legacy shift had none").isEqualByComparingTo("-0.50");
        List<Map<String, Object>> movements = jdbc.queryForList(
                "SELECT type, amount, reason, cashier_name FROM pos_cash_movements WHERE shift_id = ? ORDER BY created_at", last);
        assertThat(movements).hasSize(2);
        assertThat(movements.get(0).get("reason")).isEqualTo("Opening float");
        assertThat(movements.get(0).get("cashier_name")).isEqualTo("Dara");
        assertThat(movements.get(1).get("type")).isEqualTo("OUT");

        Map<String, Object> khqr = jdbc.queryForMap("SELECT * FROM pos_khqr_settings WHERE store_id = ?", storeId);
        assertThat(khqr.get("bakong_account_id")).isEqualTo("angkor@aba");
        assertThat(khqr.get("city")).isEqualTo("Siem Reap");

        // A re-run inserts nothing twice, and keeps a Bakong account changed after the cutover.
        jdbc.update("UPDATE pos_khqr_settings SET merchant_name = 'Changed in Psara'");
        MigrationReport second = migration().run();
        assertThat(second.registers()).isEqualTo(new Tally(3, 0, 1, 2));
        assertThat(second.shifts()).isEqualTo(new Tally(4, 0, 3, 1));
        assertThat(second.khqrSettings()).isEqualTo(new Tally(2, 0, 1, 1));
        assertThat(second.movementsMigrated()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pos_cash_movements", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT merchant_name FROM pos_khqr_settings", String.class)).isEqualTo("Changed in Psara");
        assertThat(second.openingBalances()).isEqualTo(first.openingBalances());
    }

    @Test
    void aSecondOpenShiftOnOneRegisterIsRejectedNotGuessed() {
        ObjectId store = new ObjectId();
        ObjectId seller = new ObjectId();
        ObjectId register = new ObjectId();
        legacy.getCollection("posshifts").insertMany(List.of(
                shift(new ObjectId(), store, seller, register, "OPEN", "2026-12-21T01:00:00Z"),
                shift(new ObjectId(), store, seller, register, "OPEN", "2026-12-21T02:00:00Z")));

        MigrationReport report = migration().run();

        assertThat(report.shifts()).isEqualTo(new Tally(2, 1, 0, 1));
        assertThat(report.reconciled()).isTrue();
    }

    private LegacyPosMigration migration() {
        return new LegacyPosMigration(jdbc, transactionManager, MONGO.getConnectionString(), "legacy");
    }

    private static Document shift(ObjectId id, ObjectId store, ObjectId seller, ObjectId register, String status, String openedAt) {
        Document shift = new Document("_id", id).append("storeId", store).append("sellerUserId", seller).append("cashierId", seller)
                .append("cashierName", "Dara").append("status", status).append("openedAt", date(openedAt))
                .append("orderIds", List.of(new ObjectId()));
        if (register != null) {
            shift.append("registerId", register).append("registerName", "Main Register");
        }
        return shift;
    }

    private static Date date(String instant) {
        return Date.from(Instant.parse(instant));
    }
}
