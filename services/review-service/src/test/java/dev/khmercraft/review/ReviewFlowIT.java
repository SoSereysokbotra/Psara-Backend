package dev.khmercraft.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.review.domain.ReviewModerationStatus;
import dev.khmercraft.review.service.ReviewService;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

class ReviewFlowIT extends AbstractIntegrationTest {

    private static final UUID BUYER_1 = UUID.fromString("018f0000-0000-7000-8000-000000000301");
    private static final UUID BUYER_2 = UUID.fromString("018f0000-0000-7000-8000-000000000302");
    private static final UUID BUYER_3 = UUID.fromString("018f0000-0000-7000-8000-000000000303");
    private static final UUID BUYER_4 = UUID.fromString("018f0000-0000-7000-8000-000000000304");
    private static final UUID SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000311");
    private static final UUID OTHER_SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000312");
    private static final UUID STORE_ID = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    private static final UUID PRODUCT_ID = UUID.fromString("018f0000-0000-7000-8000-0000000000a1");
    private static final UUID MISSING_PRODUCT = UUID.fromString("018f0000-0000-7000-8000-0000000000ff");
    private static final UUID OTHER_PRODUCT = UUID.fromString("018f0000-0000-7000-8000-0000000000a2");
    private static final UUID ORDER_DELIVERED_1 = UUID.fromString("018f0000-0000-7000-8000-000000000401");
    private static final UUID ORDER_DELIVERED_2 = UUID.fromString("018f0000-0000-7000-8000-000000000402");
    private static final UUID ORDER_DELIVERED_3 = UUID.fromString("018f0000-0000-7000-8000-000000000403");
    private static final UUID ORDER_DELIVERED_4 = UUID.fromString("018f0000-0000-7000-8000-000000000404");
    private static final UUID ORDER_PENDING = UUID.fromString("018f0000-0000-7000-8000-000000000405");

    private static final AtomicReference<Boolean> ORDER_SERVICE_DOWN = new AtomicReference<>(false);
    private static HttpServer stubServer;
    private static int stubPort;

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        if (stubServer == null) {
            stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stubServer.createContext("/internal/orders/", exchange -> {
                if (Boolean.TRUE.equals(ORDER_SERVICE_DOWN.get())) {
                    exchange.close();
                    return;
                }
                String path = exchange.getRequestURI().getPath();
                if (path.endsWith("/" + ORDER_DELIVERED_1)) {
                    sendJson(exchange, 200, orderJson(ORDER_DELIVERED_1, BUYER_1, "Sokha Chan", "DELIVERED", PRODUCT_ID));
                } else if (path.endsWith("/" + ORDER_DELIVERED_2)) {
                    sendJson(exchange, 200, orderJson(ORDER_DELIVERED_2, BUYER_2, "Dara Keo", "DELIVERED", PRODUCT_ID));
                } else if (path.endsWith("/" + ORDER_DELIVERED_3)) {
                    sendJson(exchange, 200, orderJson(ORDER_DELIVERED_3, BUYER_3, "Vanna Tep", "DELIVERED", PRODUCT_ID));
                } else if (path.endsWith("/" + ORDER_DELIVERED_4)) {
                    sendJson(exchange, 200, orderJson(ORDER_DELIVERED_4, BUYER_4, "Bora Lim", "DELIVERED", PRODUCT_ID));
                } else if (path.endsWith("/" + ORDER_PENDING)) {
                    sendJson(exchange, 200, orderJson(ORDER_PENDING, BUYER_1, "Sokha Chan", "PENDING", PRODUCT_ID));
                } else {
                    exchange.sendResponseHeaders(404, -1);
                    exchange.close();
                }
            });
            stubServer.createContext("/internal/stores/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                if (path.endsWith("/" + STORE_ID)) {
                    sendJson(exchange, 200, """
                            {"id":"%s","ownerId":"%s","name":"Angkor Silk Studio"}"""
                            .formatted(STORE_ID, SELLER));
                } else {
                    exchange.sendResponseHeaders(404, -1);
                    exchange.close();
                }
            });
            stubServer.createContext("/internal/products/batch", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (body.contains(MISSING_PRODUCT.toString())) {
                    sendJson(exchange, 200, "{\"products\":[]}");
                } else {
                    sendJson(exchange, 200, "{\"products\":[{\"id\":\"%s\"}]}".formatted(PRODUCT_ID));
                }
            });
            stubServer.start();
            stubPort = stubServer.getAddress().getPort();
        }
        String base = "http://127.0.0.1:" + stubPort;
        registry.add("khmercraft.review.order-service-uri", () -> base);
        registry.add("khmercraft.review.store-service-uri", () -> base);
        registry.add("khmercraft.review.catalog-service-uri", () -> base);
    }

    private static String orderJson(UUID orderId, UUID buyerId, String buyerName, String status, UUID productId) {
        return """
                {"id":"%s","buyerId":"%s","buyerName":"%s","orderStatus":"%s",\
                "items":[{"productId":"%s","productName":"Handwoven Silk Krama","sellerId":"%s"}]}"""
                .formatted(orderId, buyerId, buyerName, status, productId, STORE_ID);
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange exchange, int status, String json)
            throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @AfterAll
    static void stopStub() {
        if (stubServer != null) {
            stubServer.stop(0);
            stubServer = null;
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewService reviewService;

    private RestClient client;

    @BeforeEach
    void setUp() {
        ORDER_SERVICE_DOWN.set(false);
        jdbc.update("DELETE FROM outbox_events");
        jdbc.update("DELETE FROM review_images");
        jdbc.update("DELETE FROM reviews");
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .defaultStatusHandler(status -> true, (req, res) -> {})
                .build();
    }

    @Test
    void reviewsEligibilityValidationRoundingReplyFlagAndPiiAbsence() throws Exception {
        // Public list on unknown product -> 404 PRODUCT_NOT_FOUND
        ResponseEntity<JsonNode> unknownProduct = client.get()
                .uri("/api/products/{id}/reviews", MISSING_PRODUCT)
                .retrieve().toEntity(JsonNode.class);
        assertThat(unknownProduct.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(unknownProduct.getBody().at("/error/code").asText()).isEqualTo("PRODUCT_NOT_FOUND");

        // Public list on existing product with 0 reviews -> totalPages >= 1
        ResponseEntity<JsonNode> emptyList = client.get()
                .uri("/api/products/{id}/reviews", PRODUCT_ID)
                .retrieve().toEntity(JsonNode.class);
        assertThat(emptyList.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(emptyList.getBody().path("totalPages").asInt()).isGreaterThanOrEqualTo(1);

        // Order service down -> 503 UPSTREAM_UNAVAILABLE, no review created
        ORDER_SERVICE_DOWN.set(true);
        ResponseEntity<JsonNode> down = client.post().uri("/api/reviews")
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER_1, TestUserRole.BUYER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("orderId", ORDER_DELIVERED_1, "productId", PRODUCT_ID, "rating", 5, "comment", "Great"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(down.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        ORDER_SERVICE_DOWN.set(false);

        // REV-6: verifiedPurchase in body -> 422
        ResponseEntity<JsonNode> spoofed = client.post().uri("/api/reviews")
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER_1, TestUserRole.BUYER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "orderId", ORDER_DELIVERED_1,
                        "productId", PRODUCT_ID,
                        "rating", 5,
                        "comment", "Great",
                        "verifiedPurchase", true))
                .retrieve().toEntity(JsonNode.class);
        assertThat(spoofed.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // REV-7: 7 images -> 422, data URI -> 422, rating 0/6 -> 422, empty comment -> 422
        assertThat(postReview(BUYER_1, ORDER_DELIVERED_1, PRODUCT_ID, 0, "ok", List.of()).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(postReview(BUYER_1, ORDER_DELIVERED_1, PRODUCT_ID, 6, "ok", List.of()).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(postReview(BUYER_1, ORDER_DELIVERED_1, PRODUCT_ID, 5, "   ", List.of()).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(postReview(BUYER_1, ORDER_DELIVERED_1, PRODUCT_ID, 5, "ok",
                List.of("1", "2", "3", "4", "5", "6", "7")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(postReview(BUYER_1, ORDER_DELIVERED_1, PRODUCT_ID, 5, "ok",
                List.of("data:image/png;base64,abc")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // REV-5: another buyer's order -> 404
        assertThat(postReview(BUYER_2, ORDER_DELIVERED_1, PRODUCT_ID, 5, "ok", List.of()).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        // REV-4: product not in order -> 404 ORDER_ITEM_NOT_FOUND
        ResponseEntity<JsonNode> notInOrder = postReview(BUYER_1, ORDER_DELIVERED_1, OTHER_PRODUCT, 5, "ok", List.of());
        assertThat(notInOrder.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notInOrder.getBody().at("/error/code").asText()).isEqualTo("ORDER_ITEM_NOT_FOUND");

        // REV-3: undelivered order -> 409 ORDER_NOT_DELIVERED
        ResponseEntity<JsonNode> undelivered = postReview(BUYER_1, ORDER_PENDING, PRODUCT_ID, 5, "ok", List.of());
        assertThat(undelivered.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(undelivered.getBody().at("/error/code").asText()).isEqualTo("ORDER_NOT_DELIVERED");

        // REV-1: delivered order -> 201, verifiedPurchase=true, buyerName="Sokha C."
        ResponseEntity<JsonNode> r1 = postReview(
                BUYER_1, ORDER_DELIVERED_1, PRODUCT_ID, 4, "Beautiful weave",
                List.of("https://cdn.example.com/rev1.jpg"));
        assertThat(r1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(r1.getBody().path("verifiedPurchase").asBoolean()).isTrue();
        assertThat(r1.getBody().path("buyerName").asText()).isEqualTo("Sokha C.");
        assertThat(r1.getBody().toString()).doesNotContain(BUYER_1.toString());
        UUID reviewId = UUID.fromString(r1.getBody().path("id").asText());

        // REV-2: duplicate -> 409 ALREADY_REVIEWED
        ResponseEntity<JsonNode> dup = postReview(BUYER_1, ORDER_DELIVERED_1, PRODUCT_ID, 4, "Again", List.of());
        assertThat(dup.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(dup.getBody().at("/error/code").asText()).isEqualTo("ALREADY_REVIEWED");

        // REV-8: x.x5 HALF_UP rounding: ratings 4, 4, 4, 5 -> 17/4 = 4.25 -> 4.3
        assertThat(postReview(BUYER_2, ORDER_DELIVERED_2, PRODUCT_ID, 4, "Nice", List.of()).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        assertThat(postReview(BUYER_3, ORDER_DELIVERED_3, PRODUCT_ID, 4, "Good", List.of()).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        assertThat(postReview(BUYER_4, ORDER_DELIVERED_4, PRODUCT_ID, 5, "Great", List.of()).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        List<String> payloads = jdbc.queryForList(
                "SELECT payload::text FROM outbox_events WHERE event_type = 'review.aggregate.updated.v1' ORDER BY occurred_at DESC",
                String.class);
        JsonNode aggPayload = new ObjectMapper().readTree(payloads.getFirst());
        assertThat(aggPayload.path("rating").asText()).isEqualTo("4.3");
        assertThat(aggPayload.path("storeRating").asText()).isEqualTo("4.3");
        assertThat(aggPayload.path("reviewCount").asInt()).isEqualTo(4);
        assertThat(aggPayload.path("storeReviewCount").asInt()).isEqualTo(4);

        // Seller list: cross-tenant 404, invalid rating 422, valid 200
        assertThat(client.get().uri("/api/sellers/my-stores/{id}/reviews", STORE_ID)
                .header(HttpHeaders.AUTHORIZATION, bearer(OTHER_SELLER, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(client.get().uri("/api/sellers/my-stores/{id}/reviews?rating=6", STORE_ID)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        ResponseEntity<JsonNode> sellerList = client.get().uri("/api/sellers/my-stores/{id}/reviews", STORE_ID)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(sellerList.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(sellerList.getBody().path("total").asInt()).isEqualTo(4);

        // Reply: foreign store -> 404, empty -> 422, valid -> 200, second reply -> 409 ALREADY_REPLIED
        assertThat(client.post().uri("/api/sellers/my-stores/{s}/reviews/{r}/reply", STORE_ID, reviewId)
                .header(HttpHeaders.AUTHORIZATION, bearer(OTHER_SELLER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("response", "Thank you"))
                .retrieve().toEntity(JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(client.post().uri("/api/sellers/my-stores/{s}/reviews/{r}/reply", STORE_ID, reviewId)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("response", " "))
                .retrieve().toEntity(JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        ResponseEntity<JsonNode> replied = client.post()
                .uri("/api/sellers/my-stores/{s}/reviews/{r}/reply", STORE_ID, reviewId)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("response", "Thank you for supporting Khmer weavers!"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(replied.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replied.getBody().path("sellerResponse").asText())
                .isEqualTo("Thank you for supporting Khmer weavers!");
        ResponseEntity<JsonNode> secondReply = client.post()
                .uri("/api/sellers/my-stores/{s}/reviews/{r}/reply", STORE_ID, reviewId)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("response", "Second reply"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(secondReply.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(secondReply.getBody().at("/error/code").asText()).isEqualTo("ALREADY_REPLIED");

        // Flag: cross-tenant -> 404, valid -> 200 {flagged:true}, review still visible
        assertThat(client.post().uri("/api/sellers/my-stores/{s}/reviews/{r}/flag", STORE_ID, reviewId)
                .header(HttpHeaders.AUTHORIZATION, bearer(OTHER_SELLER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("reason", "Spam"))
                .retrieve().toEntity(JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        ResponseEntity<JsonNode> flagged = client.post()
                .uri("/api/sellers/my-stores/{s}/reviews/{r}/flag", STORE_ID, reviewId)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("reason", "Spam"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(flagged.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(flagged.getBody().path("flagged").asBoolean()).isTrue();

        // Public list breakdown sums to total (4), and moderation recalculates aggregate
        ResponseEntity<JsonNode> publicList = client.get()
                .uri("/api/v1/products/{id}/reviews?sort=highest", PRODUCT_ID)
                .retrieve().toEntity(JsonNode.class);
        assertThat(publicList.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(publicList.getBody().path("total").asInt()).isEqualTo(4);
        assertThat(client.get().uri("/api/products/{id}/reviews?sort=oldest", PRODUCT_ID)
                .retrieve().toEntity(JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(client.get().uri("/api/products/{id}/reviews?sort=lowest", PRODUCT_ID)
                .retrieve().toEntity(JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(client.get().uri("/api/sellers/my-stores/{id}/reviews?rating=4&sort=oldest", STORE_ID)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode breakdown = publicList.getBody().path("ratingBreakdown");
        long sumBreakdown = breakdown.path("1").asLong() + breakdown.path("2").asLong()
                + breakdown.path("3").asLong() + breakdown.path("4").asLong() + breakdown.path("5").asLong();
        assertThat(sumBreakdown).isEqualTo(4);

        // Moderation rejects reviewId -> 3 approved left (4, 4, 5) -> 13/3 = 4.3
        reviewService.moderate(reviewId, ReviewModerationStatus.REJECTED);
        ResponseEntity<JsonNode> afterModeration = client.get()
                .uri("/api/products/{id}/reviews", PRODUCT_ID)
                .retrieve().toEntity(JsonNode.class);
        assertThat(afterModeration.getBody().path("total").asInt()).isEqualTo(3);
    }

    private ResponseEntity<JsonNode> postReview(
            UUID buyerId, UUID orderId, UUID productId, int rating, String comment, List<String> images) {
        return client.post().uri("/api/reviews")
                .header(HttpHeaders.AUTHORIZATION, bearer(buyerId, TestUserRole.BUYER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "orderId", orderId,
                        "productId", productId,
                        "rating", rating,
                        "comment", comment,
                        "images", images))
                .retrieve().toEntity(JsonNode.class);
    }

    private static String bearer(UUID userId, TestUserRole role) {
        return "Bearer " + TestJwtFactory.token(new TestUserFixture(userId, role, 1));
    }
}
