package dev.khmercraft.promotion;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.EventJson;
import dev.khmercraft.promotion.event.PaymentSucceededConsumer;
import dev.khmercraft.promotion.service.SlideExpiryJob;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/** P10 end to end: slides, campaigns, review, live selection, payment, expiry and discounts. */
class PromotionFlowIT extends AbstractIntegrationTest {

    private static final UUID ADMIN = UUID.fromString("018f0000-0000-7000-8000-000000000a01");
    private static final UUID SELLER_A = UUID.fromString("018f0000-0000-7000-8000-000000000a11");
    private static final UUID SELLER_B = UUID.fromString("018f0000-0000-7000-8000-000000000a12");
    private static final UUID STORE_A = UUID.fromString("018f0000-0000-7000-8000-000000000aa1");
    private static final UUID STORE_B = UUID.fromString("018f0000-0000-7000-8000-000000000ab1");
    /** Friday 25 December 2026, 12:00 in Phnom Penh. */
    private static final Instant NOW = Instant.parse("2026-12-25T05:00:00Z");
    private static final String PNG = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGNgYGD4DwABBAEAwS2OUAAAAABJRU5ErkJggg==";

    private static final MutableClock CLOCK = new MutableClock();
    private static final List<String> PAYMENT_REQUESTS = new CopyOnWriteArrayList<>();
    private static final AtomicBoolean PAYMENT_ALREADY_PAID = new AtomicBoolean(false);
    private static final AtomicInteger MEDIA_UPLOADS = new AtomicInteger();
    private static HttpServer stubServer;

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        if (stubServer == null) {
            stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stubServer.createContext("/internal/stores/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                UUID id = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
                if (STORE_A.equals(id)) {
                    send(exchange, 200, storeJson(STORE_A, "Angkor Silk Studio", "angkor-silk", SELLER_A));
                } else if (STORE_B.equals(id)) {
                    send(exchange, 200, storeJson(STORE_B, "Mekong Pottery", "mekong-pottery", SELLER_B));
                } else {
                    send(exchange, 404, "{}");
                }
            });
            stubServer.createContext("/internal/payments/slides", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (PAYMENT_ALREADY_PAID.get()) {
                    send(exchange, 400, "{\"error\":{\"code\":\"ALREADY_PAID\"}}");
                    return;
                }
                PAYMENT_REQUESTS.add(body);
                JsonNode request = EventJson.readTree(body);
                send(exchange, 200, """
                        {"paymentId":"%s","tranId":"KC123","amount":%s,"currency":"USD","qrString":"000201",
                         "deeplink":"abamobilebank://pay","qrImage":"data:image/png;base64,AAAA",
                         "expiresAt":"2026-12-25T05:15:00Z"}
                        """.formatted(paymentIdFor(request.path("slideId").asText()), request.path("amount").asText()));
            });
            stubServer.createContext("/internal/media/from-data-uri", exchange -> {
                exchange.getRequestBody().readAllBytes();
                int n = MEDIA_UPLOADS.incrementAndGet();
                send(exchange, 200, "{\"id\":\"%s\",\"url\":\"https://cdn.psara.test/media/%d\"}".formatted(UUID.randomUUID(), n));
            });
            stubServer.start();
        }
        String base = "http://127.0.0.1:" + stubServer.getAddress().getPort();
        registry.add("khmercraft.promotion.store-service-uri", () -> base);
        registry.add("khmercraft.promotion.payment-service-uri", () -> base);
        registry.add("khmercraft.promotion.media-service-uri", () -> base);
        registry.add("khmercraft.promotion.expiry-interval-ms", () -> "86400000");
    }

    @AfterAll
    static void stopStub() {
        if (stubServer != null) {
            stubServer.stop(0);
            stubServer = null;
        }
    }

    @TestConfiguration
    static class ClockConfiguration {
        @Bean
        @Primary
        Clock testClock() {
            return CLOCK;
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentSucceededConsumer paymentConsumer;

    @Autowired
    private SlideExpiryJob expiryJob;

    private RestClient client;

    @BeforeEach
    void setUp() {
        CLOCK.set(NOW);
        PAYMENT_REQUESTS.clear();
        PAYMENT_ALREADY_PAID.set(false);
        for (String table : List.of("promotion_audit", "promotion_slides", "promotion_campaigns", "discounts",
                "outbox_events", "processed_events")) {
            jdbc.update("DELETE FROM " + table);
        }
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .defaultStatusHandler(status -> true, (request, response) -> { })
                .build();
    }

    // ------------------------------------------------------------- pricing and apply

    @Test
    @DisplayName("PROMO-1..3: BR-46 pricing on apply; a free slide is 'paid' from the start")
    void applyPricesSlides() {
        ResponseEntity<JsonNode> ten = apply(SELLER_A, STORE_A, Map.of("title", "Silk week", "days", 10));
        assertThat(ten.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode slide = ten.getBody();
        assertThat(slide.path("totalPrice").decimalValue()).as("PROMO-1").isEqualByComparingTo("9.00");
        assertThat(slide.path("billableDays").asInt()).isEqualTo(3);
        assertThat(slide.path("freeDays").asInt()).isEqualTo(7);
        assertThat(slide.path("dailyRate").decimalValue()).isEqualByComparingTo("3");
        assertThat(slide.path("isPaid").asBoolean()).isFalse();
        assertThat(slide.has("paidAt")).isFalse();
        assertThat(slide.path("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(slide.path("isHouse").asBoolean()).isFalse();
        assertThat(slide.path("storeName").asText()).isEqualTo("Angkor Silk Studio");
        assertThat(slide.path("storeSlug").asText()).isEqualTo("angkor-silk");
        assertThat(slide.path("targetUrl").asText()).isEqualTo("/stores/angkor-silk");
        assertThat(slide.path("theme").asText()).isEqualTo("general");
        assertThat(slide.path("badge").asText()).isEqualTo("FEATURED");
        assertThat(slide.path("buttonText").asText()).isEqualTo("Explore Now");
        assertThat(slide.path("startDate").asText()).isEqualTo("2026-12-25T05:00:00.000Z");
        assertThat(slide.path("endDate").asText()).isEqualTo("2027-01-04T05:00:00.000Z");
        assertThat(count("SELECT count(*) FROM outbox_events WHERE event_type = 'slide.submitted.v1'")).isEqualTo(1);

        JsonNode five = apply(SELLER_A, STORE_A, Map.of("title", "Short", "days", 5)).getBody();
        assertThat(five.path("totalPrice").decimalValue()).as("PROMO-2").isEqualByComparingTo("0.00");
        assertThat(five.path("isPaid").asBoolean()).as("PROMO-2: treated as paid/free").isTrue();
        assertThat(five.path("paidAt").asText()).isEqualTo("2026-12-25T05:00:00.000Z");

        String paidCampaign = post("/api/promotions/campaigns", ADMIN, TestUserRole.ADMIN, Map.of(
                "title", "Water festival", "theme", "water-festival", "description", "Boats",
                "startDate", "2026-12-20", "endDate", "2027-01-20", "isFree", false, "dailyRate", 3))
                .getBody().path("id").asText();
        JsonNode paid = apply(SELLER_A, STORE_A, Map.of("title", "Paid", "days", 10, "campaignId", paidCampaign)).getBody();
        assertThat(paid.path("totalPrice").decimalValue()).as("PROMO-3").isEqualByComparingTo("30.00");
        assertThat(paid.path("freeDays").asInt()).isZero();
        assertThat(paid.path("campaignTitle").asText()).isEqualTo("Water festival");
        assertThat(paid.path("theme").asText()).isEqualTo("water-festival");

        // A new length re-prices a pending slide; a paid campaign's slide never gains free days.
        JsonNode edited = patch("/api/promotions/slides/" + paid.path("id").asText(), SELLER_A, TestUserRole.SELLER,
                Map.of("days", 2)).getBody();
        assertThat(edited.path("totalPrice").decimalValue()).isEqualByComparingTo("6.00");

        JsonNode draft = apply(SELLER_A, STORE_A, Map.of("title", "Draft", "isDraft", true)).getBody();
        assertThat(draft.path("status").asText()).isEqualTo("DRAFT");
        assertThat(draft.path("days").asInt()).isEqualTo(7);
        assertThat(count("SELECT count(*) FROM outbox_events WHERE event_type = 'slide.submitted.v1'")).isEqualTo(3);

        JsonNode v1 = post("/api/v1/promotions/slides/apply", SELLER_A, TestUserRole.SELLER,
                body(STORE_A, Map.of("title", "v1", "days", 10))).getBody();
        assertThat(v1.at("/totalPrice/amount").asText()).isEqualTo("9.00");
        assertThat(v1.at("/totalPrice/currency").asText()).isEqualTo("USD");
    }

    @Test
    @DisplayName("Apply validation: days 0 or negative, bad target type, malformed store; a foreign store is 404")
    void applyValidationAndOwnership() {
        for (int days : new int[] {0, -1, 366}) {
            ResponseEntity<JsonNode> bad = apply(SELLER_A, STORE_A, Map.of("title", "x", "days", days));
            assertThat(bad.getStatusCode()).as("days=" + days).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(bad.getBody().at("/error/details/days").isMissingNode()).isFalse();
        }
        assertThat(apply(SELLER_A, STORE_A, Map.of("targetType", "CATEGORY")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(post("/api/promotions/slides/apply", SELLER_A, TestUserRole.SELLER, Map.of("storeId", "nope"))
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(apply(SELLER_A, STORE_A, Map.of("status", "APPROVED")).getStatusCode())
                .as("a seller cannot create an approved slide").isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<JsonNode> foreign = apply(SELLER_B, STORE_A, Map.of("title", "x"));
        assertThat(foreign.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(foreign.getBody().at("/error/code").asText()).isEqualTo("NOT_FOUND");
        assertThat(apply(SELLER_A, UUID.randomUUID(), Map.of("title", "x")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(count("SELECT count(*) FROM promotion_slides")).isZero();

        // A product target links to the product page; an upload is stored as a URL, never kept as base64.
        JsonNode product = apply(SELLER_A, STORE_A, Map.of("title", "Krama", "targetType", "PRODUCT",
                "targetId", "silk-krama", "imageUrl", PNG)).getBody();
        assertThat(product.path("targetUrl").asText()).isEqualTo("/product/silk-krama");
        assertThat(product.path("imageUrl").asText()).startsWith("https://cdn.psara.test/media/");
        assertThat(apply(SELLER_A, STORE_A, Map.of("imageUrl", "ftp://x")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        assertThat(get("/api/promotions/slides/my", SELLER_A, TestUserRole.SELLER).getBody()).hasSize(1);
        assertThat(get("/api/promotions/slides/my", SELLER_B, TestUserRole.SELLER).getBody()).isEmpty();
        assertThat(client.get().uri("/api/promotions/slides/my").retrieve().toEntity(JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ------------------------------------------------------------- seller edits and review

    @Test
    @DisplayName("PROMO-4, PROMO-5: approved slides are not editable; a rejection needs a reason")
    void editSubmitAndReview() {
        String draft = apply(SELLER_A, STORE_A, Map.of("title", "Draft", "isDraft", true)).getBody().path("id").asText();

        ResponseEntity<JsonNode> early = review(draft, "APPROVED", null);
        assertThat(early.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(early.getBody().at("/error/code").asText()).isEqualTo("SLIDE_NOT_SUBMITTED");

        assertThat(patch("/api/promotions/slides/" + draft, SELLER_B, TestUserRole.SELLER, Map.of("title", "x"))
                .getStatusCode()).as("cross-tenant edit").isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post("/api/promotions/slides/" + draft + "/submit", SELLER_B, TestUserRole.SELLER, null)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(patch("/api/promotions/slides/" + draft, SELLER_A, TestUserRole.SELLER, Map.of("status", "APPROVED"))
                .getStatusCode()).as("no self-approval").isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        JsonNode edited = patch("/api/promotions/slides/" + draft, SELLER_A, TestUserRole.SELLER,
                Map.of("title", "Silk week", "subtitle", "Handwoven", "startDate", "2026-12-26")).getBody();
        assertThat(edited.path("title").asText()).isEqualTo("Silk week");
        assertThat(edited.path("startDate").asText()).as("a date is a Phnom Penh day").isEqualTo("2026-12-25T17:00:00.000Z");

        jdbc.update("UPDATE promotion_slides SET title = '' WHERE id = ?", UUID.fromString(draft));
        ResponseEntity<JsonNode> untitled = post("/api/promotions/slides/" + draft + "/submit", SELLER_A, TestUserRole.SELLER, null);
        assertThat(untitled.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(untitled.getBody().at("/error/code").asText()).isEqualTo("MISSING_TITLE");
        jdbc.update("UPDATE promotion_slides SET title = 'Silk week' WHERE id = ?", UUID.fromString(draft));

        JsonNode submitted = post("/api/promotions/slides/" + draft + "/submit", SELLER_A, TestUserRole.SELLER, null).getBody();
        assertThat(submitted.path("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(post("/api/promotions/slides/" + draft + "/submit", SELLER_A, TestUserRole.SELLER, null)
                .getStatusCode()).as("submitting twice is harmless").isEqualTo(HttpStatus.OK);
        assertThat(count("SELECT count(*) FROM outbox_events WHERE event_type = 'slide.submitted.v1'")).isEqualTo(1);

        assertThat(review(draft, "APPROVED", null, SELLER_A, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        ResponseEntity<JsonNode> noReason = review(draft, "REJECTED", "  ");
        assertThat(noReason.getStatusCode()).as("PROMO-5").isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(noReason.getBody().at("/error/details/rejectionReason").isMissingNode()).isFalse();
        assertThat(review(draft, "MAYBE", null).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(review(UUID.randomUUID().toString(), "APPROVED", null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        JsonNode approved = review(draft, "APPROVED", null).getBody();
        assertThat(approved.path("status").asText()).isEqualTo("APPROVED");
        assertThat(approved.path("sortOrder").asInt()).isEqualTo(1);
        assertThat(approved.path("reviewedAt").asText()).isEqualTo("2026-12-25T05:00:00.000Z");
        assertThat(count("SELECT count(*) FROM outbox_events WHERE event_type = 'slide.approved.v1'")).isEqualTo(1);

        ResponseEntity<JsonNode> locked = patch("/api/promotions/slides/" + draft, SELLER_A, TestUserRole.SELLER,
                Map.of("title", "Changed"));
        assertThat(locked.getStatusCode()).as("PROMO-4").isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(locked.getBody().at("/error/code").asText()).isEqualTo("CANNOT_EDIT");
        assertThat(post("/api/promotions/slides/" + draft + "/submit", SELLER_A, TestUserRole.SELLER, null)
                .getBody().at("/error/code").asText()).isEqualTo("CANNOT_EDIT");

        String other = apply(SELLER_A, STORE_A, Map.of("title", "Other")).getBody().path("id").asText();
        JsonNode rejected = review(other, "REJECTED", "Image is blurry").getBody();
        assertThat(rejected.path("status").asText()).isEqualTo("REJECTED");
        assertThat(rejected.path("rejectionReason").asText()).isEqualTo("Image is blurry");
        assertThat(patch("/api/promotions/slides/" + other, SELLER_A, TestUserRole.SELLER, Map.of("title", "x"))
                .getBody().at("/error/code").asText()).isEqualTo("CANNOT_EDIT");
        assertThat(count("SELECT count(*) FROM outbox_events WHERE event_type = 'slide.rejected.v1'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM promotion_audit WHERE action = 'SLIDE_REVIEWED'")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM outbox_events WHERE event_type = 'admin.action.performed.v1' "
                + "AND payload->>'action' = 'SLIDE_REVIEWED' AND payload->>'entityType' = 'slide' "
                + "AND payload->'before'->>'status' IS NOT NULL AND payload->'after'->>'status' IN ('APPROVED', 'REJECTED')"))
                .as("each review also goes to admin-service's audit log (Q-124)").isEqualTo(2);
        assertThat(count("SELECT count(*) FROM outbox_events WHERE event_type = 'admin.action.performed.v1' "
                + "AND payload->>'reason' = 'Image is blurry'")).isEqualTo(1);

        assertThat(delete("/api/promotions/slides/" + other, SELLER_B, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        JsonNode deleted = delete("/api/promotions/slides/" + other, SELLER_A, TestUserRole.SELLER).getBody();
        assertThat(deleted.path("success").asBoolean()).isTrue();
        assertThat(deleted.path("deleted").asBoolean()).isTrue();
        assertThat(patch("/api/promotions/slides/not-a-uuid", SELLER_A, TestUserRole.SELLER, Map.of("title", "x"))
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ------------------------------------------------------------- house slides and admin

    @Test
    @DisplayName("PROMO-6: house slides need a same-site target; admin status, edit and delete")
    void houseSlidesAndAdminStatus() {
        ResponseEntity<JsonNode> evil = post("/api/promotions/admin/slides", ADMIN, TestUserRole.ADMIN,
                house("HERO", "https://evil.example"));
        assertThat(evil.getStatusCode()).as("PROMO-6").isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(evil.getBody().at("/error/details/targetUrl").isMissingNode()).isFalse();
        assertThat(post("/api/promotions/admin/slides", ADMIN, TestUserRole.ADMIN, house("HERO", "//evil.example"))
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        Map<String, Object> noImage = new LinkedHashMap<>(house("HERO", "/stores"));
        noImage.remove("imageUrl");
        assertThat(post("/api/promotions/admin/slides", ADMIN, TestUserRole.ADMIN, noImage).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(post("/api/promotions/admin/slides", SELLER_A, TestUserRole.SELLER, house("HERO", "/stores"))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        Map<String, Object> upload = new LinkedHashMap<>(house("HERO", "/stores"));
        upload.put("imageUrl", PNG);
        ResponseEntity<JsonNode> created = post("/api/promotions/admin/slides", ADMIN, TestUserRole.ADMIN, upload);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode slide = created.getBody();
        String id = slide.path("id").asText();
        assertThat(slide.path("isHouse").asBoolean()).isTrue();
        assertThat(slide.path("isPaid").asBoolean()).isTrue();
        assertThat(slide.path("status").asText()).isEqualTo("APPROVED");
        assertThat(slide.path("storeName").asText()).isEqualTo("Psara");
        assertThat(slide.path("badge").asText()).isEqualTo("PSARA");
        assertThat(slide.path("days").asInt()).isEqualTo(365);
        assertThat(slide.path("imageUrl").asText()).startsWith("https://cdn.psara.test/media/");
        assertThat(slide.has("storeId")).isFalse();

        assertThat(setStatus(id, "PAUSED").getBody().path("status").asText()).isEqualTo("PAUSED");
        assertThat(setStatus(id, "PAUSED").getBody().at("/error/code").asText()).isEqualTo("INVALID_SLIDE_TRANSITION");
        assertThat(setStatus(id, "APPROVED").getBody().path("status").asText()).isEqualTo("APPROVED");
        assertThat(setStatus(id, "DRAFT").getBody().path("status").asText()).as("house slides unpublish").isEqualTo("DRAFT");
        assertThat(setStatus(id, "REJECTED").getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        String seller = approvedSlide(SELLER_A, STORE_A, 5);
        assertThat(setStatus(seller, "DRAFT").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        JsonNode moved = patch("/api/promotions/admin/slides/" + seller, ADMIN, TestUserRole.ADMIN,
                Map.of("title", "Admin rewrite", "placement", "HERO")).getBody();
        assertThat(moved.path("title").asText()).as("a seller's creative is theirs").isEqualTo("Slide");
        assertThat(moved.path("placement").asText()).isEqualTo("HERO");
        assertThat(moved.path("sortOrder").asInt()).isEqualTo(2);
        JsonNode retitled = patch("/api/promotions/admin/slides/" + id, ADMIN, TestUserRole.ADMIN,
                Map.of("title", "New year", "targetUrl", "/products?category=Textiles")).getBody();
        assertThat(retitled.path("title").asText()).isEqualTo("New year");
        assertThat(patch("/api/promotions/admin/slides/" + id, ADMIN, TestUserRole.ADMIN,
                Map.of("endDate", "2020-01-01")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        JsonNode list = get("/api/promotions/admin/slides?placement=HERO", ADMIN, TestUserRole.ADMIN).getBody();
        assertThat(list).hasSize(2);
        assertThat(list.get(0).has("isLive")).isTrue();
        assertThat(get("/api/promotions/admin/slides?status=DRAFT", ADMIN, TestUserRole.ADMIN).getBody()).hasSize(1);
        assertThat(get("/api/promotions/admin/slides?status=NONSENSE", ADMIN, TestUserRole.ADMIN).getBody()).isEmpty();

        JsonNode deleted = delete("/api/promotions/admin/slides/" + id, ADMIN, TestUserRole.ADMIN).getBody();
        assertThat(deleted.path("success").asBoolean()).isTrue();
        assertThat(delete("/api/promotions/admin/slides/" + id, ADMIN, TestUserRole.ADMIN).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(count("SELECT count(*) FROM promotion_audit")).isGreaterThanOrEqualTo(7);
    }

    @Test
    @DisplayName("Reorder is all or nothing: unknown or repeated ids are 422 and nothing moves")
    void reorderIsTransactional() {
        String a = houseSlide("BRAND_ADS");
        String b = houseSlide("BRAND_ADS");
        String c = houseSlide("BRAND_ADS");

        ResponseEntity<JsonNode> unknown = put("/api/promotions/admin/slides/reorder", Map.of(
                "placement", "BRAND_ADS", "ids", List.of(c, UUID.randomUUID().toString(), a)));
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(sortOrders()).containsExactlyInAnyOrder(1, 2, 3);
        assertThat(sortOrder(c)).as("nothing moved").isEqualTo(3);
        assertThat(put("/api/promotions/admin/slides/reorder", Map.of("placement", "BRAND_ADS", "ids", List.of(a, a)))
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(put("/api/promotions/admin/slides/reorder", Map.of("placement", "BRAND_ADS", "ids", List.of("x")))
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(put("/api/promotions/admin/slides/reorder", Map.of("placement", "SIDEBAR", "ids", List.of(a)))
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(put("/api/promotions/admin/slides/reorder", Map.of("placement", "BRAND_ADS", "ids", List.of()))
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<JsonNode> ok = put("/api/promotions/admin/slides/reorder",
                Map.of("placement", "BRAND_ADS", "ids", List.of(c, a, b)));
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ok.getBody().isArray()).as("the legacy client reads an array").isTrue();
        assertThat(ids(ok.getBody())).containsExactly(c, a, b);
        assertThat(ids(publicGet("/api/promotions/active?placement=BRAND_ADS"))).containsExactly(c, a, b);
    }

    // ------------------------------------------------------------- live selection

    @Test
    @DisplayName("PROMO-7, PROMO-8: only live, approved, paid-or-house slides, in order; BRAND_ADS falls back, HERO does not")
    void activeSlides() throws IOException {
        JsonNode fallback = publicGet("/api/promotions/active");
        assertThat(fallback.isArray()).isTrue();
        assertThat(fallback).as("PROMO-8").hasSize(5);
        assertThat(fallback).isEqualTo(contractFixture("promotion/active-slides-response.json"));
        assertThat(fallback.get(0).path("id").asText()).isEqualTo("default-lv");
        assertThat(fallback.get(0).path("isDefault").asBoolean()).isTrue();
        assertThat(fallback.get(0).has("placement")).isFalse();
        assertThat(publicGet("/api/promotions/active?placement=HERO")).as("HERO has no fallback").isEmpty();

        String free = approvedSlide(SELLER_A, STORE_A, 5);
        String unpaid = approvedSlide(SELLER_A, STORE_A, 10);
        String house = houseSlide("BRAND_ADS");
        apply(SELLER_B, STORE_B, Map.of("title", "Pending", "days", 5));
        String future = apply(SELLER_B, STORE_B, Map.of("title", "Later", "days", 5, "startDate", "2027-02-01T00:00:00Z"))
                .getBody().path("id").asText();
        review(future, "APPROVED", null);
        String paused = approvedSlide(SELLER_B, STORE_B, 5);
        setStatus(paused, "PAUSED");
        houseSlide("HERO");

        JsonNode live = publicGet("/api/v1/promotions/active?placement=BRAND_ADS");
        assertThat(ids(live)).as("PROMO-7").containsExactly(free, house);
        assertThat(live.get(0).path("isDefault").asBoolean()).isFalse();
        assertThat(live.get(0).path("storeSlug").asText()).isEqualTo("angkor-silk");
        assertThat(publicGet("/api/promotions/active?placement=HERO")).hasSize(1);
        assertThat(publicGet("/api/promotions/active?placement=nonsense")).hasSize(2);

        // BR-47: an unpaid priced slide is not live; a settled payment makes it live. Inverting isPaid fails here.
        assertThat(ids(publicGet("/api/promotions/active"))).doesNotContain(unpaid);
        settle(UUID.randomUUID(), unpaid, "9.00");
        assertThat(ids(publicGet("/api/promotions/active"))).containsExactly(free, unpaid, house);

        JsonNode admin = get("/api/promotions/admin/slides?placement=BRAND_ADS&status=APPROVED", ADMIN, TestUserRole.ADMIN)
                .getBody();
        Map<String, Boolean> isLive = new LinkedHashMap<>();
        admin.forEach(node -> isLive.put(node.path("id").asText(), node.path("isLive").asBoolean()));
        assertThat(isLive).containsEntry(free, true).containsEntry(future, false).containsEntry(unpaid, true);

        // The window closes at endDate.
        CLOCK.set(NOW.plus(Duration.ofDays(5)).plusSeconds(1));
        assertThat(ids(publicGet("/api/promotions/active"))).doesNotContain(free);
    }

    // ------------------------------------------------------------- payment

    @Test
    @DisplayName("P10-T9: pay opens a PayWay charge; isPaid is set once, only by payment.succeeded.v1")
    void slidePaymentSettlesThroughPaymentService() {
        String pending = apply(SELLER_A, STORE_A, Map.of("title", "Silk", "days", 10)).getBody().path("id").asText();
        ResponseEntity<JsonNode> early = post("/api/promotions/slides/" + pending + "/pay", SELLER_A, TestUserRole.SELLER, null);
        assertThat(early.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(early.getBody().at("/error/code").asText()).isEqualTo("SLIDE_NOT_PAYABLE");
        review(pending, "APPROVED", null);

        assertThat(post("/api/promotions/slides/" + pending + "/pay", SELLER_B, TestUserRole.SELLER, null).getStatusCode())
                .as("cross-tenant pay").isEqualTo(HttpStatus.NOT_FOUND);

        JsonNode paying = post("/api/promotions/slides/" + pending + "/pay", SELLER_A, TestUserRole.SELLER, null).getBody();
        assertThat(paying.path("isPaid").asBoolean()).as("not paid until the charge settles").isFalse();
        assertThat(paying.at("/payment/tranId").asText()).isEqualTo("KC123");
        assertThat(paying.at("/payment/amount").decimalValue()).isEqualByComparingTo("9.00");
        assertThat(paying.at("/payment/qrString").asText()).isEqualTo("000201");
        assertThat(paying.toString()).as("A-15").doesNotContain("base64");
        assertThat(PAYMENT_REQUESTS).hasSize(1);
        assertThat(PAYMENT_REQUESTS.get(0)).contains(pending).contains(SELLER_A.toString()).contains("9.00");
        JsonNode payingV1 = post("/api/v1/promotions/slides/" + pending + "/pay", SELLER_A, TestUserRole.SELLER, null).getBody();
        assertThat(payingV1.at("/payment/amount/amount").asText()).isEqualTo("9.00");

        UUID paymentId = paymentIdFor(pending);
        settle(paymentId, pending, "5.00");
        assertThat(isPaid(pending)).as("a short payment does not mark the slide paid").isFalse();

        UUID eventId = UUID.randomUUID();
        settle(eventId, paymentId, pending, "9.00");
        settle(eventId, paymentId, pending, "9.00");
        settle(UUID.randomUUID(), paymentId, pending, "9.00");
        assertThat(isPaid(pending)).isTrue();
        assertThat(count("SELECT count(*) FROM processed_events WHERE event_id = ?", eventId)).isEqualTo(1);
        JsonNode mine = get("/api/promotions/slides/my", SELLER_A, TestUserRole.SELLER).getBody().get(0);
        assertThat(mine.path("paidAt").asText()).isEqualTo("2026-12-25T05:00:00.000Z");

        PAYMENT_REQUESTS.clear();
        JsonNode again = post("/api/promotions/slides/" + pending + "/pay", SELLER_A, TestUserRole.SELLER, null).getBody();
        assertThat(again.path("isPaid").asBoolean()).isTrue();
        assertThat(again.has("payment")).isFalse();
        assertThat(PAYMENT_REQUESTS).as("a paid slide is not charged twice").isEmpty();

        String free = approvedSlide(SELLER_A, STORE_A, 5);
        JsonNode freePay = post("/api/promotions/slides/" + free + "/pay", SELLER_A, TestUserRole.SELLER, null).getBody();
        assertThat(freePay.path("isPaid").asBoolean()).isTrue();
        assertThat(PAYMENT_REQUESTS).isEmpty();

        String other = approvedSlide(SELLER_A, STORE_A, 10);
        PAYMENT_ALREADY_PAID.set(true);
        ResponseEntity<JsonNode> settledElsewhere = post("/api/promotions/slides/" + other + "/pay", SELLER_A,
                TestUserRole.SELLER, null);
        assertThat(settledElsewhere.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(settledElsewhere.getBody().at("/error/code").asText()).isEqualTo("ALREADY_PAID");

        // Order payments carry no slideId: acknowledged, nothing changes.
        Map<String, Object> orderPayment = new LinkedHashMap<>();
        orderPayment.put("paymentId", UUID.randomUUID());
        orderPayment.put("orderId", UUID.randomUUID());
        orderPayment.put("amount", new BigDecimal("12.00"));
        paymentConsumer.consume(message(UUID.randomUUID(), "payment.succeeded.v1", orderPayment));
        settle(UUID.randomUUID(), UUID.randomUUID().toString(), "9.00");
        assertThat(isPaid(other)).isFalse();
    }

    // ------------------------------------------------------------- expiry

    @Test
    @DisplayName("P10-T12: ended approved and paused slides expire once, with slide.expired.v1")
    void expiryJobIsIdempotent() {
        String approved = approvedSlide(SELLER_A, STORE_A, 5);
        String paused = approvedSlide(SELLER_A, STORE_A, 5);
        setStatus(paused, "PAUSED");
        String pending = apply(SELLER_A, STORE_A, Map.of("title", "Pending", "days", 5)).getBody().path("id").asText();
        String running = approvedSlide(SELLER_A, STORE_A, 30);

        assertThat(expiryJob.expireDue()).isZero();
        CLOCK.set(NOW.plus(Duration.ofDays(6)));
        assertThat(expiryJob.expireDue()).isEqualTo(2);
        assertThat(expiryJob.expireDue()).as("a second run changes nothing").isZero();
        assertThat(status(approved)).isEqualTo("EXPIRED");
        assertThat(status(paused)).isEqualTo("EXPIRED");
        assertThat(status(pending)).isEqualTo("PENDING_APPROVAL");
        assertThat(status(running)).isEqualTo("APPROVED");
        assertThat(count("SELECT count(*) FROM outbox_events WHERE event_type = 'slide.expired.v1'")).isEqualTo(2);
    }

    // ------------------------------------------------------------- campaigns

    @Test
    @DisplayName("Campaigns: the default is seeded once; free campaigns cost nothing (legacy); admin only")
    void campaigns() {
        JsonNode first = publicGet("/api/promotions/campaigns");
        publicGet("/api/promotions/campaigns");
        assertThat(first).hasSize(1);
        assertThat(count("SELECT count(*) FROM promotion_campaigns")).isEqualTo(1);
        assertThat(first.get(0).path("theme").asText()).isEqualTo("pchum-ben");
        assertThat(first.get(0).path("isFree").asBoolean()).isTrue();
        assertThat(first.get(0).path("dailyRate").decimalValue()).isEqualByComparingTo("3");

        Map<String, Object> body = new LinkedHashMap<>(Map.of("title", "Khmer new year", "theme", "khmer-new-year",
                "description", "Celebrate", "startDate", "2027-04-01", "endDate", "2027-04-30", "isFree", true));
        body.put("bannerImage", PNG);
        ResponseEntity<JsonNode> created = post("/api/promotions/campaigns", ADMIN, TestUserRole.ADMIN, body);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode campaign = created.getBody();
        assertThat(campaign.path("dailyRate").decimalValue()).as("Q-92").isEqualByComparingTo("0");
        assertThat(campaign.path("kicker").asText()).isEqualTo("SEASONAL SPECIAL");
        assertThat(campaign.path("bannerImage").asText()).startsWith("https://cdn.psara.test/media/");
        String id = campaign.path("id").asText();

        JsonNode slide = apply(SELLER_A, STORE_A, Map.of("title", "Free", "days", 30, "campaignId", id)).getBody();
        assertThat(slide.path("totalPrice").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(slide.path("badge").asText()).isEqualTo("FEATURED");

        assertThat(post("/api/promotions/campaigns", SELLER_A, TestUserRole.SELLER, body).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        Map<String, Object> bad = new LinkedHashMap<>(body);
        bad.put("theme", "halloween");
        bad.put("endDate", "2027-03-01");
        bad.remove("description");
        ResponseEntity<JsonNode> invalid = post("/api/promotions/campaigns", ADMIN, TestUserRole.ADMIN, bad);
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(invalid.getBody().at("/error/details").size()).isEqualTo(3);

        JsonNode archived = patch("/api/promotions/campaigns/" + id, ADMIN, TestUserRole.ADMIN,
                Map.of("status", "ARCHIVED", "isFree", false, "dailyRate", 2.5)).getBody();
        assertThat(archived.path("status").asText()).isEqualTo("ARCHIVED");
        assertThat(archived.path("dailyRate").decimalValue()).isEqualByComparingTo("2.50");
        assertThat(patch("/api/promotions/campaigns/" + id, ADMIN, TestUserRole.ADMIN, Map.of("status", "GONE"))
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(patch("/api/promotions/campaigns/" + UUID.randomUUID(), ADMIN, TestUserRole.ADMIN, Map.of("title", "x"))
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        JsonNode v1 = publicGet("/api/v1/promotions/campaigns");
        JsonNode edited = null;
        for (JsonNode row : v1) {
            if (id.equals(row.path("id").asText())) {
                edited = row;
            }
        }
        assertThat(edited).as("edited campaign in the v1 list").isNotNull();
        assertThat(edited.at("/dailyRate/amount").asText()).isEqualTo("2.50");
        assertThat(count("SELECT count(*) FROM promotion_audit WHERE action LIKE 'CAMPAIGN_%'")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM outbox_events WHERE event_type = 'admin.action.performed.v1' "
                + "AND payload->>'entityType' = 'campaign'")).isEqualTo(2);
    }

    // ------------------------------------------------------------- discounts

    @Test
    @DisplayName("PROMO-9..11: discount defaults, read-time status, ownership")
    void discounts() {
        String base = "/api/sellers/my-stores/" + STORE_A + "/promotions";
        ResponseEntity<JsonNode> created = post(base, SELLER_A, TestUserRole.SELLER,
                Map.of("name", "Opening week", "startDate", "2026-12-25T05:00:00Z"));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode discount = created.getBody();
        assertThat(discount.path("type").asText()).as("PROMO-9").isEqualTo("PERCENTAGE");
        assertThat(discount.path("value").decimalValue()).isEqualByComparingTo("10");
        assertThat(discount.path("appliesTo").asText()).isEqualTo("ALL_PRODUCTS");
        assertThat(discount.path("endDate").asText()).isEqualTo("2027-01-01T05:00:00.000Z");
        assertThat(discount.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(discount.path("usageCount").asInt()).isZero();
        assertThat(discount.path("productIds")).isEmpty();
        assertThat(discount.has("code")).isFalse();

        assertThat(post(base, SELLER_A, TestUserRole.SELLER, Map.of("name", "Code", "code", "silk10")).getBody()
                .path("code").asText()).isEqualTo("SILK10");
        ResponseEntity<JsonNode> duplicate = post(base, SELLER_A, TestUserRole.SELLER, Map.of("name", "Again", "code", "Silk10"));
        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(duplicate.getBody().at("/error/code").asText()).isEqualTo("DISCOUNT_CODE_TAKEN");
        assertThat(post("/api/sellers/my-stores/" + STORE_B + "/promotions", SELLER_B, TestUserRole.SELLER,
                Map.of("name", "Same code elsewhere", "code", "SILK10")).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        assertThat(post(base, SELLER_A, TestUserRole.SELLER, Map.of("name", "Backwards",
                "startDate", "2027-01-10", "endDate", "2027-01-01")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(post(base, SELLER_A, TestUserRole.SELLER, Map.of("name", "Too much", "value", 150)).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(post(base, SELLER_A, TestUserRole.SELLER, Map.of("name", "Fixed", "type", "FIXED", "value", 150))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(post(base, SELLER_A, TestUserRole.SELLER, Map.of("name", "x", "type", "BOGO")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(post(base, SELLER_A, TestUserRole.SELLER, Map.of("type", "FIXED")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        UUID product = UUID.randomUUID();
        JsonNode specific = post(base, SELLER_A, TestUserRole.SELLER, Map.of("name", "Krama", "appliesTo",
                "SPECIFIC_PRODUCTS", "productIds", List.of(product.toString()), "startDate", "2027-02-01")).getBody();
        assertThat(specific.path("productIds").get(0).asText()).isEqualTo(product.toString());
        assertThat(specific.path("status").asText()).isEqualTo("SCHEDULED");

        // PROMO-10: stored ACTIVE, but the end date has passed.
        UUID stale = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO discounts (id, store_id, seller_user_id, name, type, value, applies_to, start_date, end_date,
                status, created_at, updated_at) VALUES (?, ?, ?, 'Old', 'PERCENTAGE', 5, 'ALL_PRODUCTS', ?, ?, 'ACTIVE', ?, ?)
                """, stale, STORE_A, SELLER_A, Timestamp.from(NOW.minus(Duration.ofDays(30))),
                Timestamp.from(NOW.minus(Duration.ofDays(1))), Timestamp.from(NOW.minus(Duration.ofDays(40))),
                Timestamp.from(NOW.minus(Duration.ofDays(40))));
        JsonNode list = get(base, SELLER_A, TestUserRole.SELLER).getBody();
        assertThat(list).hasSize(5);
        JsonNode old = list.get(4);
        assertThat(old.path("id").asText()).isEqualTo(stale.toString());
        assertThat(old.path("status").asText()).as("PROMO-10").isEqualTo("EXPIRED");

        String discountB = get("/api/v1/sellers/my-stores/" + STORE_B + "/promotions", SELLER_B, TestUserRole.SELLER)
                .getBody().get(0).path("id").asText();
        ResponseEntity<JsonNode> foreign = delete(base + "/" + discountB, SELLER_A, TestUserRole.SELLER);
        assertThat(foreign.getStatusCode()).as("PROMO-11").isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(foreign.getBody().at("/error/code").asText()).isEqualTo("NOT_FOUND");
        ResponseEntity<JsonNode> foreignStore = delete("/api/sellers/my-stores/" + STORE_B + "/promotions/" + discountB,
                SELLER_A, TestUserRole.SELLER);
        assertThat(foreignStore.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(foreignStore.getBody().at("/error/code").asText()).isEqualTo("STORE_NOT_FOUND");
        assertThat(get("/api/sellers/my-stores/" + STORE_B + "/promotions", SELLER_A, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(count("SELECT count(*) FROM discounts WHERE id = ?", UUID.fromString(discountB))).isEqualTo(1);

        JsonNode removed = delete(base + "/" + stale, SELLER_A, TestUserRole.SELLER).getBody();
        assertThat(removed.path("success").asBoolean()).isTrue();
        assertThat(delete(base + "/" + stale, SELLER_A, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/api/sellers/my-stores/not-a-uuid/promotions", SELLER_A, TestUserRole.SELLER).getBody()
                .at("/error/code").asText()).isEqualTo("STORE_NOT_FOUND");
    }

    private static JsonNode contractFixture(String relativePath) throws IOException {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.isDirectory(directory.resolve("contracts"))) {
            directory = directory.getParent();
        }
        if (directory == null) {
            throw new IllegalStateException("Could not locate contracts/fixtures from working directory");
        }
        Path fixture = directory.resolve("contracts/fixtures").resolve(relativePath);
        return new ObjectMapper().readTree(Files.readString(fixture, StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------- helpers

    private ResponseEntity<JsonNode> apply(UUID seller, UUID storeId, Map<String, Object> fields) {
        return post("/api/promotions/slides/apply", seller, TestUserRole.SELLER, body(storeId, fields));
    }

    private static Map<String, Object> body(UUID storeId, Map<String, Object> fields) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("storeId", storeId.toString());
        body.putAll(fields);
        return body;
    }

    private String approvedSlide(UUID seller, UUID storeId, int days) {
        String id = apply(seller, storeId, Map.of("title", "Slide", "days", days)).getBody().path("id").asText();
        assertThat(review(id, "APPROVED", null).getStatusCode()).isEqualTo(HttpStatus.OK);
        return id;
    }

    private String houseSlide(String placement) {
        return post("/api/promotions/admin/slides", ADMIN, TestUserRole.ADMIN, house(placement, "/stores"))
                .getBody().path("id").asText();
    }

    private static Map<String, Object> house(String placement, String targetUrl) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("placement", placement);
        body.put("title", "Psara picks");
        body.put("imageUrl", "https://cdn.psara.test/hero.jpg");
        body.put("targetUrl", targetUrl);
        return body;
    }

    private ResponseEntity<JsonNode> review(String id, String status, String reason) {
        return review(id, status, reason, ADMIN, TestUserRole.ADMIN);
    }

    private ResponseEntity<JsonNode> review(String id, String status, String reason, UUID user, TestUserRole role) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        if (reason != null) {
            body.put("rejectionReason", reason);
        }
        return patch("/api/promotions/admin/slides/" + id + "/review", user, role, body);
    }

    private ResponseEntity<JsonNode> setStatus(String id, String status) {
        return patch("/api/promotions/admin/slides/" + id + "/status", ADMIN, TestUserRole.ADMIN, Map.of("status", status));
    }

    private ResponseEntity<JsonNode> put(String path, Object body) {
        return exchange(HttpMethod.PUT, path, ADMIN, TestUserRole.ADMIN, body);
    }

    private void settle(UUID paymentId, String slideId, String amount) {
        settle(UUID.randomUUID(), paymentId, slideId, amount);
    }

    private void settle(UUID eventId, UUID paymentId, String slideId, String amount) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("paymentId", paymentId);
        data.put("slideId", slideId);
        data.put("tranId", "KC123");
        data.put("amount", new BigDecimal(amount));
        data.put("currency", "USD");
        data.put("paidAt", CLOCK.instant().toString());
        paymentConsumer.consume(message(eventId, "payment.succeeded.v1", data));
    }

    private static Message message(UUID eventId, String type, Map<String, Object> data) {
        EventEnvelope envelope = new EventEnvelope(eventId, type, "test", "payment/" + UUID.randomUUID(), Instant.now(),
                null, null, 1, EventJson.toData(data));
        return new Message(EventJson.writeBytes(envelope));
    }

    private static UUID paymentIdFor(String slideId) {
        return UUID.nameUUIDFromBytes(("payment:" + slideId).getBytes(StandardCharsets.UTF_8));
    }

    private boolean isPaid(String slideId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT is_paid FROM promotion_slides WHERE id = ?", Boolean.class,
                UUID.fromString(slideId)));
    }

    private String status(String slideId) {
        return jdbc.queryForObject("SELECT status FROM promotion_slides WHERE id = ?", String.class, UUID.fromString(slideId));
    }

    private int sortOrder(String slideId) {
        Integer value = jdbc.queryForObject("SELECT sort_order FROM promotion_slides WHERE id = ?", Integer.class,
                UUID.fromString(slideId));
        return value == null ? -1 : value;
    }

    private List<Integer> sortOrders() {
        return jdbc.queryForList("SELECT sort_order FROM promotion_slides", Integer.class);
    }

    private static List<String> ids(JsonNode array) {
        List<String> ids = new ArrayList<>();
        array.forEach(node -> ids.add(node.path("id").asText()));
        return ids;
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    private JsonNode publicGet(String path) {
        ResponseEntity<JsonNode> response = client.get().uri(path).retrieve().toEntity(JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private ResponseEntity<JsonNode> get(String path, UUID user, TestUserRole role) {
        return exchange(HttpMethod.GET, path, user, role, null);
    }

    private ResponseEntity<JsonNode> post(String path, UUID user, TestUserRole role, Object body) {
        return exchange(HttpMethod.POST, path, user, role, body);
    }

    private ResponseEntity<JsonNode> patch(String path, UUID user, TestUserRole role, Object body) {
        return exchange(HttpMethod.PATCH, path, user, role, body);
    }

    private ResponseEntity<JsonNode> delete(String path, UUID user, TestUserRole role) {
        return exchange(HttpMethod.DELETE, path, user, role, null);
    }

    private ResponseEntity<JsonNode> exchange(HttpMethod method, String path, UUID user, TestUserRole role, Object body) {
        RestClient.RequestBodySpec request = client.method(method).uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtFactory.token(new TestUserFixture(user, role, 1)));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        } else if (method != HttpMethod.GET && method != HttpMethod.DELETE) {
            request.contentType(MediaType.APPLICATION_JSON);
        }
        return request.retrieve().toEntity(JsonNode.class);
    }

    private static String storeJson(UUID id, String name, String slug, UUID owner) {
        return "{\"id\":\"%s\",\"name\":\"%s\",\"slug\":\"%s\",\"ownerId\":\"%s\",\"verified\":true}"
                .formatted(id, name, slug, owner);
    }

    private static void send(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    /** A clock the test moves; the service reads it through its {@code Clock} bean. */
    static final class MutableClock extends Clock {

        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.now());

        void set(Instant instant) {
            now.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
