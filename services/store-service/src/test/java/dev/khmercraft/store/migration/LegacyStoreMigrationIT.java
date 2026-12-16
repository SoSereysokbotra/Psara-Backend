package dev.khmercraft.store.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.store.StoreIntegrationTest;
import dev.khmercraft.store.StoreServiceApplication;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.MongoDBContainer;

/** The migration from a real MongoDB, with documents shaped like {@code apps/api/models}. */
class LegacyStoreMigrationIT extends StoreIntegrationTest {

    private static final MongoDBContainer MONGO = new MongoDBContainer("mongo:8.0");
    private static final byte[] PHOTO = {1, 2, 3, 4};
    private static final String PHOTO_URI = "data:image/webp;base64," + Base64.getEncoder().encodeToString(PHOTO);
    private static final Date CREATED = Date.from(Instant.parse("2026-11-02T03:04:05.678Z"));

    private static MongoClient mongo;

    private final ObjectId store = new ObjectId();
    private final ObjectId owner = new ObjectId();

    @TempDir
    private Path directory;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private Environment environment;

    private MongoDatabase legacy;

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
    void emptySource() {
        legacy = mongo.getDatabase("legacy");
        legacy.drop();
    }

    @Test
    void aStoreArrivesWithEveryFieldAndIsServedAtOnce() throws Exception {
        ObjectId product = new ObjectId();
        insert("sellers", store("angkor-silk").append("_id", store).append("userId", owner)
                .append("storeDescription", "Handwoven").append("storeTagline", "Since 1990")
                .append("announcement", "Open").append("theme", "CLAY").append("showContact", true)
                .append("appearance", new Document("style", "warm").append("font", "serif")
                        .append("brandColor", "#275643").append("shade", -10))
                .append("featuredProductIds", List.of(product, product))
                .append("storeAvatarUrl", PHOTO_URI).append("storeCoverImages", List.of(PHOTO_URI, "/banner.webp"))
                .append("subscriptionPlan", "PREMIUM").append("planExpiresAt", Date.from(Instant.parse("2099-01-01T00:00:00Z")))
                .append("paymentMethod", "ABA").append("location", "Siem Reap").append("phoneNumber", "+85512345678")
                .append("verificationStatus", "VERIFIED").append("verifiedAt", CREATED).append("category", "Weaving")
                .append("posKhqr", new Document("bakongAccountId", "silk@bank").append("merchantName", "Silk"))
                .append("rating", 4.55).append("reviewCount", 12));

        MigrationReport report = migration().migrate();

        assertThat(report.clean()).as("%s", report).isTrue();
        JsonNode served = get("/api/sellers/stores/angkor-silk").getBody();
        String id = LegacyIds.toUuid(store.toHexString(), LegacyIds.STORE).toString();
        assertThat(served.path("id").asText()).isEqualTo(id);
        assertThat(served.path("rating").asText()).isEqualTo("4.6");
        assertThat(served.path("isPaidPlan").asBoolean()).isTrue();
        assertThat(served.path("verifiedAt").asText()).isEqualTo("2026-11-02T03:04:05.678Z");
        assertThat(served.path("appearance").toString())
                .isEqualTo("{\"style\":\"warm\",\"font\":\"serif\",\"brandColor\":\"#275643\",\"shade\":-10}");
        assertThat(served.path("featuredProductIds")).extracting(JsonNode::asText)
                .containsExactly(LegacyIds.toUuid(product.toHexString(), LegacyIds.PRODUCT).toString());
        assertThat(served.path("logoUrl").asText()).isEqualTo("https://media.test/" + store + "-avatar.webp");
        assertThat(served.path("bannerUrl").asText()).isEqualTo("https://media.test/" + store + "-cover-0.webp");
        assertThat(Files.readAllBytes(directory.resolve(store + "-avatar.webp"))).isEqualTo(PHOTO);
        assertThat(jdbc.queryForMap("SELECT user_id, payment_method, pos_khqr->>'bakongAccountId' AS khqr FROM stores"))
                .containsEntry("user_id", LegacyIds.toUuid(owner.toHexString(), LegacyIds.USER))
                .containsEntry("payment_method", "ABA").containsEntry("khqr", "silk@bank");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class))
                .as("a store that already existed is not announced").isZero();
    }

    /** The way an operator starts it: no web server, and no broker (docs/ops/store-migration.md). */
    @Test
    void theJobStartsOnItsOwnAndWritesItsReport() throws Exception {
        insertStorefront();
        Map<String, Object> settings = new HashMap<>(Map.of(
                "khmercraft.store.migration.mongo-uri", MONGO.getConnectionString(),
                "khmercraft.store.migration.mongo-database", "legacy",
                "khmercraft.store.migration.media-output-dir", directory.toString(),
                "khmercraft.store.migration.media-base-url", "https://media.test",
                "khmercraft.store.migration.report-file", directory.resolve("report.json").toString(),
                "spring.rabbitmq.username", "none",
                "spring.rabbitmq.password", "none"));
        for (String setting : List.of("spring.datasource.url", "spring.datasource.username",
                "spring.datasource.password", "khmercraft.security.jwt.issuer", "khmercraft.security.jwt.audience",
                "khmercraft.security.jwt.jwk-set-uri", "khmercraft.security.service-token.secret")) {
            settings.put(setting, environment.getRequiredProperty(setting));
        }
        String[] arguments = settings.entrySet().stream()
                .map(setting -> "--" + setting.getKey() + "=" + setting.getValue()).toArray(String[]::new);

        new SpringApplicationBuilder(StoreServiceApplication.class).profiles("migration").run(arguments).close();

        assertThat(json.readTree(directory.resolve("report.json").toFile()).path("clean").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stores", Integer.class)).isEqualTo(1);
    }

    /** The legacy app fills these in when it reads an older document, so the migration has to as well. */
    @Test
    void aFieldThatAnOldDocumentLacksGetsTheLegacyDefault() {
        insert("sellers", store("old"));
        assertThat(migration().migrate().clean()).isTrue();
        assertThat(jdbc.queryForMap("SELECT theme, subscription_plan, verification_status, review_count FROM stores"))
                .isEqualTo(Map.of("theme", "FOREST", "subscription_plan", "STARTER",
                        "verification_status", "UNVERIFIED", "review_count", 0));
    }

    @Test
    void whatBelongsToAStoreFollowsIt() {
        insertStorefront();

        MigrationReport report = migration().migrate();

        assertThat(report.clean()).as("%s", report).isTrue();
        assertThat(report.collections()).hasSize(5)
                .allSatisfy((name, counts) -> assertThat(counts).isEqualTo(new MigrationReport.Counts(
                        counts.source(), counts.source(), counts.source())));
        assertThat(jdbc.queryForList("SELECT slug FROM store_subcategories ORDER BY sort_order", String.class))
                .containsExactly("silk", "cotton");
        assertThat(jdbc.queryForList("SELECT product_id::text FROM store_collection_products ORDER BY sort_order",
                String.class)).hasSize(2);
        assertThat(jdbc.queryForMap("SELECT status, reviewed_by FROM seller_applications"))
                .containsEntry("status", "APPROVED")
                .containsEntry("reviewed_by", LegacyIds.toUuid(owner.toHexString(), LegacyIds.USER));
        assertThat(jdbc.queryForList("SELECT name FROM warehouses WHERE is_default", String.class))
                .containsExactly("Shop");
    }

    @Test
    void aSecondRunChangesOnlyWhatChangedInTheSource() {
        insertStorefront();
        migration().migrate();
        assertThat(migration().migrate().collections().values())
                .allSatisfy(counts -> assertThat(counts.changed()).isZero());

        legacy.getCollection("storecollections").updateOne(new Document(),
                new Document("$set", new Document("productIds", List.of(new ObjectId()))));
        legacy.getCollection("storecategories").updateOne(new Document(),
                new Document("$pop", new Document("subcategories", 1)));
        // The other warehouse becomes the default, which the old one may not block.
        legacy.getCollection("warehouses").updateOne(new Document("name", "Shop"),
                new Document("$set", new Document("isDefault", false)));
        legacy.getCollection("warehouses").updateOne(new Document("name", "Barn"),
                new Document("$set", new Document("isDefault", true)));

        MigrationReport edited = migration().migrate();

        assertThat(edited.clean()).as("%s", edited).isTrue();
        assertThat(edited.collections().values()).extracting(MigrationReport.Counts::changed)
                .containsExactly(0, 0, 1, 1, 2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM store_collection_products", Integer.class)).isEqualTo(1);
    }

    @Test
    void whatCannotBeStoredIsReportedWithoutPersonalDataAndFailsTheJob() throws Exception {
        insert("sellers", store("good").append("userId", owner));
        insert("sellers", store("second-store-of-the-same-owner").append("userId", owner));
        insert("sellers", store("no-name").append("storeName", ""));
        insert("sellers", store("odd-theme").append("theme", "NEON").append("phoneNumber", "+85512345678"));
        insert("sellers", store("odd-photo").append("storeAvatarUrl", "data:image/gif;base64,AAAA"));
        insert("warehouses", warehouse("Lost", true).append("storeId", new ObjectId()));

        assertThatThrownBy(() -> migration().run(null)).isInstanceOf(IllegalStateException.class);

        JsonNode report = json.readTree(directory.resolve("report.json").toFile());
        assertThat(report.path("clean").asBoolean()).isFalse();
        assertThat(report.at("/collections/sellers/imported").asInt()).isEqualTo(2);
        assertThat(report.path("rejected")).hasSize(4);
        assertThat(report.path("rejected").toString()).contains("storeName is missing").contains("stores_user_id_key")
                .contains("stores_theme_check").contains("warehouses_store_id_fkey").doesNotContain("+85512345678");
        assertThat(report.path("skippedMedia").toString()).contains("unsupported image type image/gif");
        assertThat(report.path("checks")).anyMatch(check -> !check.path("equal").asBoolean());
    }

    private void insertStorefront() {
        insert("sellers", store("angkor-silk").append("_id", store).append("userId", owner));
        insert("sellerapplications", new Document("userId", owner).append("firstName", "Dara").append("lastName", "Kim")
                .append("phoneNumber", "+85512345678").append("province", "Kampot").append("primaryCategory", "Weaving")
                .append("status", "APPROVED").append("submittedAt", CREATED).append("reviewedBy", owner)
                .append("reviewedAt", CREATED));
        insert("storecategories", new Document("storeId", store).append("name", "Scarves").append("slug", "scarves")
                .append("visible", false).append("sortOrder", 1).append("subcategories", List.of(
                        new Document("_id", new ObjectId()).append("name", "Silk").append("slug", "silk")
                                .append("sortOrder", 0),
                        new Document("_id", new ObjectId()).append("name", "Cotton").append("slug", "cotton")
                                .append("sortOrder", 1))));
        ObjectId twice = new ObjectId();
        insert("storecollections", new Document("storeId", store).append("name", "Gifts").append("slug", "gifts")
                .append("productIds", List.of(twice, new ObjectId(), twice)).append("sortOrder", 0));
        insert("warehouses", warehouse("Barn", false));
        insert("warehouses", warehouse("Shop", true));
    }

    private void insert(String collection, Document document) {
        legacy.getCollection(collection).insertOne(
                document.append("createdAt", CREATED).append("updatedAt", CREATED).append("__v", 0));
    }

    private static Document store(String slug) {
        return new Document("userId", new ObjectId()).append("storeName", "Store " + slug).append("slug", slug)
                .append("onboardingStatus", "COMPLETED");
    }

    private Document warehouse(String name, boolean isDefault) {
        return new Document("storeId", store).append("name", name).append("province", "Kampot")
                .append("isDefault", isDefault);
    }

    private LegacyStoreMigration migration() {
        return new LegacyStoreMigration(
                new StoreMigrationProperties(MONGO.getConnectionString(), "legacy", directory.toString(),
                        "https://media.test", directory.resolve("report.json").toString()),
                jdbc, transactionManager, json);
    }
}
