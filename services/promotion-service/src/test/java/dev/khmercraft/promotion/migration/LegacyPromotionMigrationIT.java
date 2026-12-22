package dev.khmercraft.promotion.migration;

import static org.assertj.core.api.Assertions.assertThat;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.promotion.client.MediaClient;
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

/** P10-T13: the promotion ETL from a real MongoDB with documents shaped like the legacy models. */
class LegacyPromotionMigrationIT extends AbstractIntegrationTest {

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
        registry.add("khmercraft.promotion.media-service-uri", () -> "http://127.0.0.1:" + media.getAddress().getPort());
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
        for (String table : List.of("promotion_slides", "promotion_campaigns", "discounts")) {
            jdbc.update("DELETE FROM " + table);
        }
        legacy = mongo.getDatabase("legacy");
        legacy.drop();
    }

    @Test
    void migratesCampaignsSlidesAndDiscountsOnce() {
        ObjectId campaign = new ObjectId();
        ObjectId store = new ObjectId();
        ObjectId seller = new ObjectId();
        ObjectId product = new ObjectId();
        Date start = Date.from(Instant.parse("2026-09-01T00:00:00Z"));
        Date end = Date.from(Instant.parse("2026-10-01T00:00:00Z"));

        legacy.getCollection("promotioncampaigns").insertMany(List.of(
                new Document("_id", campaign).append("title", "Pchum Ben 2026").append("theme", "pchum-ben")
                        .append("description", "Ancestors festival").append("bannerImage", PNG)
                        .append("startDate", start).append("endDate", end).append("isFree", true).append("freeDays", 7)
                        .append("dailyRate", 3).append("status", "ACTIVE"),
                new Document("_id", new ObjectId()).append("title", "Backwards").append("description", "x")
                        .append("startDate", end).append("endDate", start)));
        legacy.getCollection("promotionslides").insertMany(List.of(
                slide(store, seller).append("campaignId", campaign).append("placement", "HERO").append("status", "APPROVED")
                        .append("imageUrl", PNG).append("targetUrl", "/stores/angkor-silk").append("isPaid", true)
                        .append("startDate", start).append("endDate", end),
                slide(store, seller).append("campaignId", new ObjectId()).append("imageUrl", PNG + "REJECTME")
                        .append("targetUrl", "https://evil.example/phish").append("startDate", start).append("endDate", end),
                new Document("_id", new ObjectId()).append("isHouse", true).append("storeName", "KhmerCraft")
                        .append("title", "Artisans of Angkor").append("targetId", "artisans").append("targetUrl", "/brands/artisans")
                        .append("imageUrl", "https://cdn.example/angkor.jpg").append("days", 365).append("status", "APPROVED")
                        .append("startDate", start).append("endDate", end),
                slide(null, null).append("startDate", start).append("endDate", end)));
        legacy.getCollection("discounts").insertMany(List.of(
                discount(store, seller, "pchum10").append("appliesTo", "SPECIFIC_PRODUCTS")
                        .append("productIds", List.of(product)).append("startDate", start).append("endDate", end),
                discount(store, seller, "PCHUM10").append("startDate", start).append("endDate", end),
                discount(store, seller, null).append("value", -5).append("startDate", start).append("endDate", end)));

        LegacyPromotionMigration migration = new LegacyPromotionMigration(
                jdbc, transactionManager, mediaClient, MONGO.getConnectionString(), "legacy");
        LegacyPromotionMigration.MigrationReport report = migration.run();

        assertThat(report.campaigns()).isEqualTo(new LegacyPromotionMigration.Tally(2, 1, 0, 1));
        assertThat(report.slides()).isEqualTo(new LegacyPromotionMigration.Tally(4, 3, 0, 1));
        assertThat(report.discounts()).isEqualTo(new LegacyPromotionMigration.Tally(3, 1, 0, 2));
        assertThat(report.reconciled()).isTrue();
        assertThat(report.filesQuarantined()).isEqualTo(1);
        assertThat(report.targetsReset()).isEqualTo(1);

        UUID campaignId = LegacyIds.toUuid(campaign.toHexString(), LegacyPromotionMigration.CAMPAIGN_KIND);
        assertThat(jdbc.queryForObject("SELECT banner_image_url FROM promotion_campaigns WHERE id = ?", String.class, campaignId))
                .startsWith("https://cdn.psara.test/legacy/");

        List<Map<String, Object>> slides = jdbc.queryForList(
                "SELECT * FROM promotion_slides ORDER BY is_house, placement");
        Map<String, Object> house = slides.stream().filter(row -> (Boolean) row.get("is_house")).findFirst().orElseThrow();
        assertThat(house.get("store_id")).isNull();
        assertThat(house.get("image_url")).isEqualTo("https://cdn.example/angkor.jpg");
        Map<String, Object> hero = slides.stream().filter(row -> "HERO".equals(row.get("placement"))).findFirst().orElseThrow();
        assertThat(hero.get("campaign_id")).isEqualTo(campaignId);
        assertThat(hero.get("store_id")).isEqualTo(LegacyIds.toUuid(store.toHexString(), LegacyIds.STORE));
        assertThat((String) hero.get("image_url")).startsWith("https://cdn.psara.test/legacy/");
        assertThat(hero.get("is_paid")).isEqualTo(true);
        Map<String, Object> orphan = slides.stream()
                .filter(row -> !(Boolean) row.get("is_house") && "BRAND_ADS".equals(row.get("placement")))
                .findFirst().orElseThrow();
        assertThat(orphan.get("campaign_id")).isNull();
        assertThat(orphan.get("image_url")).isNull();
        assertThat(orphan.get("target_url")).isEqualTo("/");
        assertThat(orphan.get("status")).isEqualTo("PENDING_APPROVAL");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM promotion_slides WHERE image_url LIKE 'data:%'", Long.class)).isZero();

        Map<String, Object> discount = jdbc.queryForMap("SELECT code, applies_to, value, "
                + "array_to_string(product_ids, ',') AS products FROM discounts");
        assertThat(discount.get("code")).isEqualTo("PCHUM10");
        assertThat(discount.get("applies_to")).isEqualTo("SPECIFIC_PRODUCTS");
        assertThat((BigDecimal) discount.get("value")).isEqualByComparingTo("10.00");
        assertThat(discount.get("products")).isEqualTo(LegacyIds.toUuid(product.toHexString(), LegacyIds.PRODUCT).toString());

        LegacyPromotionMigration.MigrationReport rerun = migration.run();
        assertThat(rerun.campaigns()).isEqualTo(new LegacyPromotionMigration.Tally(2, 0, 1, 1));
        assertThat(rerun.slides()).isEqualTo(new LegacyPromotionMigration.Tally(4, 0, 3, 1));
        assertThat(rerun.discounts()).isEqualTo(new LegacyPromotionMigration.Tally(3, 0, 1, 2));
        assertThat(rerun.reconciled()).isTrue();
    }

    private static Document slide(ObjectId store, ObjectId seller) {
        Document slide = new Document("_id", new ObjectId()).append("storeName", "Angkor Silk Studio")
                .append("storeSlug", "angkor-silk").append("title", "Silk for Pchum Ben").append("targetType", "STORE")
                .append("targetId", "angkor-silk").append("days", 7).append("freeDays", 7).append("totalPrice", 0);
        if (store != null) {
            slide.append("storeId", store).append("sellerUserId", seller);
        }
        return slide;
    }

    private static Document discount(ObjectId store, ObjectId seller, String code) {
        Document discount = new Document("_id", new ObjectId()).append("storeId", store).append("sellerUserId", seller)
                .append("name", "Festival sale").append("type", "PERCENTAGE").append("value", 10).append("status", "ACTIVE");
        if (code != null) {
            discount.append("code", code);
        }
        return discount;
    }
}
