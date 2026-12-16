package dev.khmercraft.store.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import dev.khmercraft.common.migration.LegacyMedia;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Loads the legacy stores and what belongs to them into the store schema (P3-T2, spec §6.5), then
 * compares both sides and writes the reconciliation report. Each document is one transaction. The job
 * fails when the report is not clean, and can be run again at any time before P7 moves writes here.
 * It publishes no events, because a store that already existed is not a new one.
 */
@Component
@Profile("migration")
@EnableConfigurationProperties(StoreMigrationProperties.class)
class LegacyStoreMigration implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LegacyStoreMigration.class);
    private static final Document OLDEST_FIRST = new Document("_id", 1);
    /** A store has one default warehouse, so a former default must give way before the new one comes. */
    private static final Document DEFAULT_LAST = new Document("isDefault", 1).append("_id", 1);

    private final StoreMigrationProperties properties;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;

    LegacyStoreMigration(
            StoreMigrationProperties properties,
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            ObjectMapper json) {
        this.properties = properties;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.json = json;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        MigrationReport report = migrate();
        Path file = Path.of(properties.reportFile()).toAbsolutePath();
        Files.createDirectories(file.getParent());
        json.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), report);
        log.info("Store migration: {}, clean={}, report={}", report.collections(), report.clean(), file);
        if (!report.clean()) {
            throw new IllegalStateException("The store migration is not clean, see " + file);
        }
    }

    MigrationReport migrate() {
        List<String> skippedMedia = new ArrayList<>();
        LegacyStoreImporter importer = new LegacyStoreImporter(new TableWriter(jdbc, json), new LegacyMedia(
                Path.of(properties.mediaOutputDir()), properties.mediaBaseUrl(), skippedMedia::add));
        SourceTotals totals = new SourceTotals();
        Run run = new Run();
        try (MongoClient mongo = MongoClients.create(properties.mongoUri())) {
            MongoDatabase source = mongo.getDatabase(properties.mongoDatabase());
            run.load(source, "sellers", OLDEST_FIRST, totals::store, importer::store);
            run.load(source, "sellerapplications", OLDEST_FIRST, totals::application, importer::application);
            run.load(source, "storecategories", OLDEST_FIRST, totals::category, importer::category);
            run.load(source, "storecollections", OLDEST_FIRST, totals::collection, importer::collection);
            run.load(source, "warehouses", DEFAULT_LAST, totals::warehouse, importer::warehouse);
        }
        List<MigrationReport.Check> checks = totals.compareWith(jdbc);
        boolean clean = run.rejected.isEmpty() && skippedMedia.isEmpty()
                && checks.stream().allMatch(MigrationReport.Check::equal);
        return new MigrationReport(
                Clock.systemUTC().instant(), run.collections, run.rejected, skippedMedia, checks, clean);
    }

    private final class Run {

        private final Map<String, MigrationReport.Counts> collections = new LinkedHashMap<>();
        private final List<String> rejected = new ArrayList<>();

        private void load(MongoDatabase source, String name, Document order, Consumer<Document> total,
                ToIntFunction<LegacyDocument> write) {
            int read = 0;
            int imported = 0;
            int changed = 0;
            for (Document document : source.getCollection(name).find().sort(order).allowDiskUse(true).batchSize(50)) {
                read++;
                total.accept(document);
                try {
                    int rows = Objects.requireNonNull(
                            transaction.execute(status -> write.applyAsInt(new LegacyDocument(document))));
                    imported++;
                    changed += rows > 0 ? 1 : 0;
                } catch (IllegalArgumentException invalid) {
                    rejected.add(name + " " + document.get("_id") + ": " + invalid.getMessage());
                } catch (DataAccessException refused) {
                    rejected.add(name + " " + document.get("_id") + ": " + reason(refused));
                }
            }
            collections.put(name, new MigrationReport.Counts(read, imported, changed));
        }
    }

    /** The first line only: PostgreSQL adds the refused row after it, which can hold a phone number (A-16). */
    private static String reason(DataAccessException refused) {
        return String.valueOf(refused.getMostSpecificCause().getMessage()).lines().findFirst().orElse("");
    }
}
