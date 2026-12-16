package dev.khmercraft.catalog.migration;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.migration.LegacyMedia;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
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
 * Loads the legacy products and category tree into the catalog schema (P2-T4, spec §6.5), then compares
 * both sides and writes the reconciliation report. Each product is one transaction. The job fails
 * when the report is not clean, and can be run again at any time before P7 moves writes here.
 */
@Component
@Profile("migration")
@EnableConfigurationProperties(CatalogMigrationProperties.class)
class LegacyCatalogMigration implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LegacyCatalogMigration.class);

    private final CatalogMigrationProperties properties;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final IdGenerator ids;
    private final ObjectMapper json;

    LegacyCatalogMigration(
            CatalogMigrationProperties properties,
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            IdGenerator ids,
            ObjectMapper json) {
        this.properties = properties;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.ids = ids;
        this.json = json;
    }

    /** The category tree, which the legacy app keeps in code ({@code taxonomy.data.ts}). */
    record TaxonomyNode(String slug, String name, List<TaxonomyNode> subcategories) {
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        MigrationReport report = migrate();
        Path file = Path.of(properties.reportFile()).toAbsolutePath();
        Files.createDirectories(file.getParent());
        json.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), report);
        log.info("Catalog migration: {} of {} products imported, {} changed, clean={}, report={}",
                report.importedProducts(), report.sourceProducts(), report.changedProducts(), report.clean(), file);
        if (!report.clean()) {
            throw new IllegalStateException("The catalog migration is not clean, see " + file);
        }
    }

    MigrationReport migrate() {
        List<String> rejected = new ArrayList<>();
        List<String> skippedMedia = new ArrayList<>();
        LegacyProductMapper mapper = new LegacyProductMapper(new LegacyMedia(
                Path.of(properties.mediaOutputDir()), properties.mediaBaseUrl(), skippedMedia::add));
        LegacyProductWriter writer = new LegacyProductWriter(jdbc);
        SourceTotals totals = new SourceTotals();
        int imported = 0;
        int changed = 0;
        int changedCategories = Objects.requireNonNull(transaction.execute(status -> importTaxonomy()));

        try (MongoClient mongo = MongoClients.create(properties.mongoUri())) {
            for (Document source : mongo.getDatabase(properties.mongoDatabase())
                    .getCollection(properties.mongoCollection()).find().batchSize(50)) {
                totals.add(source);
                try {
                    LegacyProduct product = mapper.map(source);
                    changed += Boolean.TRUE.equals(transaction.execute(status -> writer.write(product))) ? 1 : 0;
                    imported++;
                } catch (IllegalArgumentException invalid) {
                    rejected.add(source.get("_id") + ": " + invalid.getMessage());
                } catch (DataAccessException refused) {
                    rejected.add(source.get("_id") + ": " + refused.getMostSpecificCause().getMessage());
                }
            }
        }

        List<MigrationReport.Check> checks = totals.compareWith(jdbc);
        boolean clean = rejected.isEmpty() && skippedMedia.isEmpty()
                && checks.stream().allMatch(MigrationReport.Check::equal);
        return new MigrationReport(Clock.systemUTC().instant(), totals.products, imported, changed, changedCategories,
                rejected, skippedMedia, checks, clean);
    }

    private int importTaxonomy() {
        List<TaxonomyNode> roots = readTaxonomy();
        int changes = 0;
        for (int i = 0; i < roots.size(); i++) {
            TaxonomyNode root = roots.get(i);
            changes += upsertCategory(root, null, (i + 1) * 100);
            UUID parentId = jdbc.queryForObject("SELECT id FROM categories WHERE slug = ?", UUID.class, root.slug());
            for (int j = 0; j < root.subcategories().size(); j++) {
                changes += upsertCategory(root.subcategories().get(j), parentId, (i + 1) * 100 + j + 1);
            }
        }
        return changes;
    }

    private int upsertCategory(TaxonomyNode node, UUID parentId, int sortOrder) {
        return jdbc.update("""
                INSERT INTO categories AS c (id, parent_id, slug, name, sort_order, visible)
                VALUES (?, ?, ?, ?, ?, TRUE)
                ON CONFLICT (slug) DO UPDATE
                SET parent_id = EXCLUDED.parent_id, name = EXCLUDED.name, sort_order = EXCLUDED.sort_order
                WHERE (c.parent_id, c.name, c.sort_order)
                    IS DISTINCT FROM (EXCLUDED.parent_id, EXCLUDED.name, EXCLUDED.sort_order)
                """, ids.nextId(), parentId, node.slug(), node.name(), sortOrder);
    }

    private List<TaxonomyNode> readTaxonomy() {
        try (InputStream file = getClass().getResourceAsStream("/migration/legacy-taxonomy.json")) {
            return json.readValue(file, new TypeReference<>() { });
        } catch (IOException unreadable) {
            throw new IllegalStateException("The legacy taxonomy is not readable", unreadable);
        }
    }

    /** Totals over the raw source documents, kept apart from the mapper so that they can disagree with it. */
    private static final class SourceTotals {

        private int products;
        private final Map<String, Long> byStatus = new TreeMap<>();
        private BigDecimal price = BigDecimal.ZERO;
        private long stock;
        private long sold;
        private long reviews;
        private long withImage;
        private long images;
        private long variants;

        void add(Document source) {
            products++;
            byStatus.merge(String.valueOf(source.get("status")), 1L, Long::sum);
            price = price.add(new BigDecimal(String.valueOf(source.getOrDefault("price", 0))));
            stock += number(source, "stock");
            sold += number(source, "soldCount");
            reviews += number(source, "reviewCount");
            List<?> gallery = source.get("images") instanceof List<?> list ? list : List.of();
            images += gallery.size();
            variants += source.get("variants") instanceof List<?> list ? list.size() : 0;
            boolean hasMain = source.get("image") instanceof String main && !main.isEmpty();
            withImage += hasMain || !gallery.isEmpty() ? 1 : 0;
        }

        List<MigrationReport.Check> compareWith(JdbcTemplate jdbc) {
            List<MigrationReport.Check> checks = new ArrayList<>();
            checks.add(check("products", products, jdbc, "SELECT count(*) FROM products WHERE legacy_id IS NOT NULL"));
            Map<String, Long> target = new LinkedHashMap<>();
            jdbc.query("SELECT status, count(*) AS total FROM products WHERE legacy_id IS NOT NULL "
                            + "GROUP BY status ORDER BY status",
                    row -> {
                        target.put(row.getString("status"), row.getLong("total"));
                    });
            checks.add(new MigrationReport.Check("products by status", byStatus.toString(), target.toString(),
                    byStatus.equals(target)));
            checks.add(check("sum of price", price, jdbc,
                    "SELECT coalesce(sum(price), 0) FROM products WHERE legacy_id IS NOT NULL"));
            checks.add(check("sum of stock", stock, jdbc,
                    "SELECT coalesce(sum(stock), 0) FROM products WHERE legacy_id IS NOT NULL"));
            checks.add(check("sum of sold count", sold, jdbc,
                    "SELECT coalesce(sum(sold_count), 0) FROM products WHERE legacy_id IS NOT NULL"));
            checks.add(check("sum of review count", reviews, jdbc,
                    "SELECT coalesce(sum(review_count), 0) FROM products WHERE legacy_id IS NOT NULL"));
            checks.add(check("products with a photo", withImage, jdbc,
                    "SELECT count(*) FROM products WHERE legacy_id IS NOT NULL AND image_url IS NOT NULL"));
            checks.add(check("gallery photos", images, jdbc, "SELECT count(*) FROM product_images i "
                    + "JOIN products p ON p.id = i.product_id WHERE p.legacy_id IS NOT NULL"));
            checks.add(check("variants", variants, jdbc, "SELECT count(*) FROM product_variants v "
                    + "JOIN products p ON p.id = v.product_id WHERE p.legacy_id IS NOT NULL"));
            return checks;
        }

        private static MigrationReport.Check check(String name, Number source, JdbcTemplate jdbc, String sql) {
            BigDecimal expected = new BigDecimal(source.toString());
            BigDecimal actual = jdbc.queryForObject(sql, BigDecimal.class);
            return new MigrationReport.Check(name, expected.toPlainString(), actual.toPlainString(),
                    expected.compareTo(actual) == 0);
        }

        private static long number(Document source, String key) {
            return source.get(key) instanceof Number number ? number.longValue() : 0;
        }
    }
}
