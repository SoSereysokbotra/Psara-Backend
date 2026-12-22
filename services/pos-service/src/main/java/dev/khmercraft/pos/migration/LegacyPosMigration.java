package dev.khmercraft.pos.migration;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.pos.domain.KhqrPayload;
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
 * Legacy MongoDB POS ETL (P11-T12): registers, shifts with their embedded cash movements, and each store's
 * Bakong account for KHQR (legacy {@code sellers.posKhqr}, Q-103).
 *
 * <p>Ids are derived from the legacy ObjectId, so a re-run inserts nothing twice; a shift's movements are
 * written only together with the shift. Legacy POS sales and refunds stay in the marketplace order history
 * that order-service migrated (Q-05), so a migrated shift lists no sales of its own. Every store with a
 * migrated shift gets an explicit <em>opening balance</em>: what its drawer held at the end of its last
 * legacy shift (the counted cash of a closed shift, else the expected cash). The cashier starts the first
 * new shift from it (P11 risk "opening balance missing after ETL").
 */
@Component
@Profile("migration")
public class LegacyPosMigration {

    static final int REGISTER_KIND = 14;
    static final int SHIFT_KIND = 15;
    private static final Set<String> REGISTER_STATUSES = Set.of("ACTIVE", "INACTIVE", "MAINTENANCE");
    private static final Set<String> MOVEMENT_TYPES = Set.of("IN", "OUT", "ADJUSTMENT");
    private static final Set<String> TEXT_SETTINGS = Set.of("receiptHeader", "receiptFooter");
    private static final Set<String> FLAG_SETTINGS = Set.of("allowCash", "allowKhqr", "autoPrintReceipt", "requireCustomer");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final String mongoUri;
    private final String databaseName;

    public LegacyPosMigration(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            @Value("${khmercraft.pos.migration.mongo-uri:mongodb://localhost:27017}") String mongoUri,
            @Value("${khmercraft.pos.migration.database:khmercraft}") String databaseName) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.mongoUri = mongoUri;
        this.databaseName = databaseName;
    }

    /**
     * Counts for the migration log. Every source record is migrated, already present (a re-run), or rejected;
     * a movement that cannot be kept (no amount above zero, unknown type) is counted, not fatal.
     */
    public record MigrationReport(
            Tally registers, Tally shifts, Tally khqrSettings, long movementsMigrated, long movementsRejected,
            Map<UUID, BigDecimal> openingBalances) {

        public boolean reconciled() {
            return registers.reconciled() && shifts.reconciled() && khqrSettings.reconciled();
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
        private final Counter registers = new Counter();
        private final Counter shifts = new Counter();
        private final Counter khqr = new Counter();
        private long movementsMigrated;
        private long movementsRejected;
    }

    public MigrationReport run() {
        Counters counters = new Counters();
        try (MongoClient client = MongoClients.create(mongoUri)) {
            MongoDatabase db = client.getDatabase(databaseName);
            for (Document doc : db.getCollection("posregisters").find()) {
                counters.registers.source++;
                migrateRegister(doc, counters);
            }
            for (Document doc : db.getCollection("posshifts").find()) {
                counters.shifts.source++;
                migrateShift(doc, counters);
            }
            for (Document doc : db.getCollection("sellers").find(Filters.and(Filters.exists("posKhqr"), Filters.ne("posKhqr", null)))) {
                counters.khqr.source++;
                migrateKhqrSettings(doc, counters);
            }
        }
        return new MigrationReport(counters.registers.tally(), counters.shifts.tally(), counters.khqr.tally(),
                counters.movementsMigrated, counters.movementsRejected, openingBalances());
    }

    private void migrateRegister(Document doc, Counters counters) {
        String legacyId = objectId(doc.get("_id"));
        String storeId = objectId(doc.get("storeId"));
        String name = truncate(doc.getString("name"), 80);
        String number = truncate(doc.getString("registerNumber"), 40);
        if (legacyId == null || storeId == null || name == null || name.isEmpty() || number == null || number.isEmpty()) {
            counters.registers.rejected++;
            return;
        }
        String currentShift = objectId(doc.get("currentShiftId"));
        String currentCashier = objectId(doc.get("currentCashierId"));
        insert(counters.registers, () -> jdbc.update("""
                INSERT INTO pos_registers (id, legacy_id, store_id, name, register_number, location, status, current_shift_id,
                    current_cashier_id, settings, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS JSONB), ?, ?)
                ON CONFLICT (id) DO NOTHING""",
                LegacyIds.toUuid(legacyId, REGISTER_KIND), legacyId, LegacyIds.toUuid(storeId, LegacyIds.STORE), name, number,
                truncate(nonBlank(doc.getString("location"), "Main Counter"), 120),
                enumOr(doc.getString("status"), REGISTER_STATUSES, "ACTIVE"),
                currentShift == null ? null : LegacyIds.toUuid(currentShift, SHIFT_KIND),
                currentCashier == null ? null : LegacyIds.toUuid(currentCashier, LegacyIds.USER),
                settings(doc.get("settings")), timestampOrNow(doc.get("createdAt")), timestampOrNow(doc.get("updatedAt"))));
    }

    private void migrateShift(Document doc, Counters counters) {
        String legacyId = objectId(doc.get("_id"));
        String storeId = objectId(doc.get("storeId"));
        String sellerId = objectId(doc.get("sellerUserId"));
        String cashierId = objectId(doc.get("cashierId"));
        if (legacyId == null || storeId == null || sellerId == null || cashierId == null) {
            counters.shifts.rejected++;
            return;
        }
        UUID id = LegacyIds.toUuid(legacyId, SHIFT_KIND);
        String registerId = objectId(doc.get("registerId"));
        String status = "CLOSED".equals(doc.getString("status")) ? "CLOSED" : "OPEN";
        BigDecimal expected = money(doc.get("expectedCash"));
        BigDecimal actual = doc.get("actualCash") == null ? null : money(doc.get("actualCash"));
        BigDecimal variance = doc.get("variance") != null ? money(doc.get("variance"))
                : actual == null ? null : actual.subtract(expected);
        UUID cashier = LegacyIds.toUuid(cashierId, LegacyIds.USER);
        String cashierName = truncate(nonBlank(doc.getString("cashierName"), "Cashier"), 160);
        Integer inserted;
        try {
            inserted = transactions.execute(tx -> {
                int rows = jdbc.update("""
                        INSERT INTO pos_shifts (id, legacy_id, store_id, seller_user_id, register_id, register_name, cashier_id,
                            cashier_name, status, opened_at, closed_at, starting_cash, cash_sales, khqr_sales, total_sales, cash_in,
                            cash_out, refunds_total, returns_count, voids_count, expected_cash, actual_cash, variance, notes,
                            created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (id) DO NOTHING""",
                        id, legacyId, LegacyIds.toUuid(storeId, LegacyIds.STORE), LegacyIds.toUuid(sellerId, LegacyIds.USER),
                        registerId == null ? null : LegacyIds.toUuid(registerId, REGISTER_KIND),
                        truncate(nonBlank(doc.getString("registerName"), "Main Register"), 80), cashier, cashierName, status,
                        timestampOrNow(doc.get("openedAt")), timestamp(doc.get("closedAt")), money(doc.get("startingCash")),
                        money(doc.get("cashSales")), money(doc.get("khqrSales")), money(doc.get("totalSales")),
                        money(doc.get("cashIn")), money(doc.get("cashOut")), money(doc.get("refundsTotal")),
                        Math.max(0, intOr(doc.get("returnsCount"))), Math.max(0, intOr(doc.get("voidsCount"))), expected, actual,
                        variance, truncate(doc.getString("notes"), 500), timestampOrNow(doc.get("createdAt")),
                        timestampOrNow(doc.get("updatedAt")));
                if (rows > 0) {
                    migrateMovements(id, legacyId, cashier, doc.getList("cashMovements", Document.class), counters);
                }
                return rows;
            });
        } catch (DataIntegrityViolationException invalid) {
            // A second open shift on one register breaks ux_open_shift_register; it is reported, not guessed at.
            counters.shifts.rejected++;
            return;
        }
        if (inserted != null && inserted > 0) {
            counters.shifts.migrated++;
        } else {
            counters.shifts.alreadyPresent++;
        }
    }

    private void migrateMovements(UUID shiftId, String legacyId, UUID cashier, List<Document> movements, Counters counters) {
        if (movements == null) {
            return;
        }
        for (int i = 0; i < movements.size(); i++) {
            Document movement = movements.get(i);
            String type = movement == null ? null : movement.getString("type");
            BigDecimal amount = movement == null ? BigDecimal.ZERO : money(movement.get("amount"));
            if (type == null || !MOVEMENT_TYPES.contains(type) || amount.signum() <= 0) {
                counters.movementsRejected++;
                continue;
            }
            UUID id = UUID.nameUUIDFromBytes(("pos-cash-movement:" + legacyId + ":" + i).getBytes(StandardCharsets.UTF_8));
            jdbc.update("""
                    INSERT INTO pos_cash_movements (id, shift_id, type, amount, reason, created_by, cashier_name, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                    id, shiftId, type, amount, truncate(nonBlank(movement.getString("reason"), "Cash " + type), 300), cashier,
                    truncate(movement.getString("cashierName"), 160), timestampOrNow(movement.get("timestamp")));
            counters.movementsMigrated++;
        }
    }

    /** Settings changed in Psara after the cutover are kept: a re-run never overwrites them. */
    private void migrateKhqrSettings(Document store, Counters counters) {
        String storeId = objectId(store.get("_id"));
        Document khqr = store.get("posKhqr", Document.class);
        String account = khqr == null ? null : truncate(khqr.getString("bakongAccountId"), 48);
        String merchant = khqr == null ? null : truncate(khqr.getString("merchantName"), 25);
        if (storeId == null || account == null || !KhqrPayload.BAKONG_ACCOUNT.matcher(account).matches()
                || merchant == null || merchant.isEmpty()) {
            counters.khqr.rejected++;
            return;
        }
        String city = truncate(khqr.getString("city"), 15);
        insert(counters.khqr, () -> jdbc.update("""
                INSERT INTO pos_khqr_settings (store_id, bakong_account_id, merchant_name, city, updated_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (store_id) DO NOTHING""",
                LegacyIds.toUuid(storeId, LegacyIds.STORE), account.toLowerCase(Locale.ROOT), merchant,
                city == null || city.isEmpty() ? null : city, timestampOrNow(store.get("updatedAt"))));
    }

    /** Per store, the cash its drawer held after its latest migrated shift. */
    private Map<UUID, BigDecimal> openingBalances() {
        Map<UUID, BigDecimal> balances = new LinkedHashMap<>();
        jdbc.query("""
                SELECT DISTINCT ON (store_id) store_id, status, actual_cash, expected_cash
                FROM pos_shifts WHERE legacy_id IS NOT NULL
                ORDER BY store_id, opened_at DESC, id DESC""",
                row -> {
                    BigDecimal actual = row.getBigDecimal("actual_cash");
                    boolean counted = "CLOSED".equals(row.getString("status")) && actual != null;
                    balances.put(row.getObject("store_id", UUID.class), counted ? actual : row.getBigDecimal("expected_cash"));
                });
        return balances;
    }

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

    /** The legacy settings fields with the legacy defaults; values of the wrong type fall back to the default. */
    private static String settings(Object raw) {
        Document legacy = raw instanceof Document doc ? doc : new Document();
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("receiptHeader", "Thank you for supporting Cambodian artisans!");
        settings.put("receiptFooter", "Goods sold can be exchanged within 7 days with valid receipt.");
        settings.put("defaultTaxRate", 0);
        settings.put("allowCash", true);
        settings.put("allowKhqr", true);
        settings.put("autoPrintReceipt", false);
        settings.put("requireCustomer", false);
        for (String key : TEXT_SETTINGS) {
            if (legacy.get(key) instanceof String text) {
                settings.put(key, truncate(text, 200));
            }
        }
        if (legacy.get("defaultTaxRate") instanceof Number rate && rate.doubleValue() >= 0 && rate.doubleValue() <= 100) {
            settings.put("defaultTaxRate", rate);
        }
        for (String key : FLAG_SETTINGS) {
            if (legacy.get(key) instanceof Boolean flag) {
                settings.put(key, flag);
            }
        }
        try {
            return JSON.writeValueAsString(settings);
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String objectId(Object raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.toString();
        return value.matches("^[0-9a-fA-F]{24}$") ? value.toLowerCase(Locale.ROOT) : null;
    }

    private static BigDecimal money(Object raw) {
        BigDecimal value;
        if (raw instanceof Decimal128 decimal) {
            value = decimal.bigDecimalValue();
        } else if (raw instanceof Number number) {
            value = new BigDecimal(number.toString());
        } else {
            value = BigDecimal.ZERO;
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private static int intOr(Object raw) {
        return raw instanceof Number number ? number.intValue() : 0;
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
