package dev.khmercraft.catalog.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.MongoDBContainer;

/** The migration from a real MongoDB, with documents shaped like {@code apps/api/models/Product.ts}. */
class LegacyCatalogMigrationIT extends AbstractIntegrationTest {

    private static final MongoDBContainer MONGO = new MongoDBContainer("mongo:8.0");
    private static final byte[] PHOTO = {1, 2, 3, 4};
    private static final String PHOTO_URI = "data:image/webp;base64," + Base64.getEncoder().encodeToString(PHOTO);

    private static MongoClient mongo;

    private final ObjectId store = new ObjectId();
    private final ObjectId seller = new ObjectId();

    @TempDir
    private Path directory;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper json;

    private MongoCollection<Document> legacyProducts;

    @BeforeAll
    static void startMongo() {
        MONGO.start();
        mongo = MongoClients.create(MONGO.getConnectionString());
    }

    @AfterAll
    static void stopMongo() {
        mongo.close();
        MONGO.stop();
    }

    @BeforeEach
    void emptyBothSides() {
        emptyCatalog();
        legacyProducts = mongo.getDatabase("legacy").getCollection("products");
        legacyProducts.drop();
    }

    @AfterEach
    void emptyCatalog() {
        jdbcTemplate.update("DELETE FROM products");
        jdbcTemplate.update("DELETE FROM categories WHERE parent_id IS NOT NULL");
        jdbcTemplate.update("DELETE FROM categories");
    }

    @Test
    void everyFieldIsCarriedOverAndPhotosBecomeFiles() throws Exception {
        ObjectId id = new ObjectId();
        ObjectId warehouse = new ObjectId();
        legacyProducts.insertOne(product(id, "krama").append("compareAtPrice", 19.95).append("subcategory", "Silk")
                .append("storeName", "Angkor Silk Studio").append("warehouseId", warehouse)
                .append("image", PHOTO_URI).append("thumbnail", PHOTO_URI)
                .append("images", List.of(PHOTO_URI, "https://cdn.test/2.webp"))
                .append("variants", List.of(new Document("label", "ខៀវ").append("image", PHOTO_URI))));
        legacyProducts.insertOne(product(new ObjectId(), "draft").append("status", "DRAFT"));

        MigrationReport report = migration().migrate();

        assertThat(report.clean()).as("%s", report).isTrue();
        assertThat(report.checks()).hasSize(9).allMatch(MigrationReport.Check::equal);
        Map<String, Object> row = jdbcTemplate.queryForMap("SELECT * FROM products WHERE slug = 'krama'");
        assertThat(row)
                .containsEntry("id", LegacyIds.toUuid(id.toHexString(), LegacyIds.PRODUCT))
                .containsEntry("legacy_id", id.toHexString())
                .containsEntry("store_id", LegacyIds.toUuid(store.toHexString(), LegacyIds.STORE))
                .containsEntry("seller_user_id", LegacyIds.toUuid(seller.toHexString(), LegacyIds.USER))
                .containsEntry("warehouse_id", LegacyIds.toUuid(warehouse.toHexString(), LegacyIds.WAREHOUSE))
                .containsEntry("store_name", "Angkor Silk Studio")
                .containsEntry("review_count", 12)
                .containsEntry("stock", 8)
                .containsEntry("sold_count", 31)
                .containsEntry("image_url", "https://media.test/" + id + "-image.webp");
        assertThat(row.get("price")).hasToString("12.10");
        assertThat(row.get("compare_at_price")).hasToString("19.95");
        assertThat(row.get("rating")).hasToString("4.6");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT created_at FROM products WHERE slug = 'krama'", java.time.OffsetDateTime.class).toInstant())
                .isEqualTo("2026-11-02T03:04:05.678Z");
        assertThat(jdbcTemplate.queryForList("SELECT url FROM product_images ORDER BY sort_order", String.class))
                .containsExactly("https://media.test/" + id + "-image-0.webp", "https://cdn.test/2.webp");
        assertThat(jdbcTemplate.queryForObject("SELECT label FROM product_variants", String.class)).isEqualTo("ខៀវ");
        assertThat(Files.readAllBytes(directory.resolve(id + "-image.webp"))).isEqualTo(PHOTO);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM products WHERE slug = 'draft'", String.class))
                .as("a draft must not become public").isEqualTo("DRAFT");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM categories WHERE parent_id IS NULL", Integer.class))
                .as("roots of the legacy taxonomy").isEqualTo(8);
    }

    @Test
    void aSecondRunChangesOnlyWhatChangedInTheSource() {
        legacyProducts.insertOne(product(new ObjectId(), "same").append("images", List.of(PHOTO_URI)));
        legacyProducts.insertOne(product(new ObjectId(), "edited").append("images", List.of(PHOTO_URI, PHOTO_URI)));
        assertThat(migration().migrate().changedProducts()).isEqualTo(2);

        MigrationReport repeated = migration().migrate();
        assertThat(repeated.changedProducts()).isZero();
        assertThat(repeated.changedCategories()).isZero();

        legacyProducts.updateOne(new Document("slug", "edited"),
                new Document("$set", new Document("images", List.of(PHOTO_URI)).append("stock", 1)));
        MigrationReport afterEdit = migration().migrate();
        assertThat(afterEdit.changedProducts()).isEqualTo(1);
        assertThat(afterEdit.clean()).isTrue();
    }

    @Test
    void aProductThatCannotBeStoredIsReportedAndFailsTheJob() throws Exception {
        ObjectId bad = new ObjectId();
        legacyProducts.insertOne(product(new ObjectId(), "good"));
        legacyProducts.insertOne(product(bad, "free").append("price", 0));
        legacyProducts.insertOne(product(new ObjectId(), "no-store").append("sellerId", null));
        legacyProducts.insertOne(product(new ObjectId(), "odd-photo").append("image", "data:image/gif;base64,AAAA"));

        assertThatThrownBy(() -> migration().run(null)).isInstanceOf(IllegalStateException.class);

        var report = json.readTree(directory.resolve("report.json").toFile());
        assertThat(report.path("clean").asBoolean()).isFalse();
        assertThat(report.path("importedProducts").asInt()).isEqualTo(2);
        assertThat(report.path("rejectedProducts").toString())
                .contains(bad + ": price must be above zero").contains("sellerId is missing");
        assertThat(report.path("skippedMedia").toString()).contains("unsupported image type image/gif");
        assertThat(report.path("checks").get(0).path("equal").asBoolean()).isFalse();
    }

    private LegacyCatalogMigration migration() {
        return new LegacyCatalogMigration(
                new CatalogMigrationProperties(MONGO.getConnectionString(), "legacy", "products",
                        directory.toString(), "https://media.test", directory.resolve("report.json").toString()),
                jdbcTemplate, transactionManager, new IdGenerator(), json);
    }

    private Document product(ObjectId id, String slug) {
        Date createdAt = Date.from(Instant.parse("2026-11-02T03:04:05.678Z"));
        return new Document("_id", id).append("name", "Product " + slug).append("slug", slug)
                .append("description", "ក្រមា").append("price", 12.1).append("category", "Weaving")
                .append("sellerId", store).append("sellerUserId", seller).append("sellerName", "Angkor Silk")
                .append("location", "Siem Reap").append("images", List.of()).append("variants", List.of())
                .append("rating", 4.55).append("reviewCount", 12).append("stock", 8).append("soldCount", 31)
                .append("status", "ACTIVE").append("createdAt", createdAt).append("updatedAt", createdAt);
    }
}
