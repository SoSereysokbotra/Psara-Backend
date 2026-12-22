package dev.khmercraft.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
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

class StoreWriteIT extends AbstractIntegrationTest {

    private static final UUID BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000101");
    private static final UUID OTHER_USER = UUID.fromString("018f0000-0000-7000-8000-000000000102");
    private static final UUID ADMIN = UUID.fromString("018f0000-0000-7000-8000-000000000199");
    private static final UUID OWN_PRODUCT = UUID.fromString("018f0000-0000-7000-8000-000000000501");
    private static final UUID FOREIGN_PRODUCT = UUID.fromString("018f0000-0000-7000-8000-000000000502");

    private static final AtomicReference<UUID> ACTIVE_STORE_ID = new AtomicReference<>();
    private static final AtomicReference<String> AUTH_MODE = new AtomicReference<>("OK");
    /** What store-service last sent to auth-service's onboarding route: path, body and the forwarded headers. */
    private static final AtomicReference<Map<String, String>> ONBOARDING_CALL = new AtomicReference<>(Map.of());
    private static HttpServer stubServer;
    private static int stubPort;

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        if (stubServer == null) {
            stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stubServer.createContext("/internal/users/", exchange -> {
                String mode = AUTH_MODE.get();
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                Map<String, String> call = new java.util.HashMap<>();
                call.put("path", exchange.getRequestURI().getPath());
                call.put("body", body);
                call.put("forwardedFor", String.valueOf(exchange.getRequestHeaders().getFirst("X-Forwarded-For")));
                call.put("userAgent", String.valueOf(exchange.getRequestHeaders().getFirst("User-Agent")));
                call.put("serviceToken", String.valueOf(exchange.getRequestHeaders().getFirst("X-Service-Token") != null));
                ONBOARDING_CALL.set(call);
                if ("UNVERIFIED".equals(mode)) {
                    sendJson(exchange, 403, "{\"error\":{\"code\":\"EMAIL_NOT_VERIFIED\"}}");
                    return;
                }
                if ("DOWN".equals(mode)) {
                    sendJson(exchange, 500, "{\"error\":{\"code\":\"INTERNAL_ERROR\"}}");
                    return;
                }
                boolean promote = body.contains("\"promoteToSeller\":true");
                // The shared contract fixture auth-service's InternalSellerOnboardingIT checks its answer against.
                String resp = promote ? onboardingFixture() : "{\"roleChanged\":false,\"setCookies\":[]}";
                sendJson(exchange, 200, resp);
            });
            stubServer.createContext("/internal/products/batch", exchange -> {
                UUID storeId = ACTIVE_STORE_ID.get();
                String resp = """
                        {"products":[
                          {"id":"%s","name":"Silk Scarf","price":15.00,"image":null,\
                          "status":"ACTIVE","sellerId":"%s","category":"Weaving","description":""},
                          {"id":"%s","name":"Other Bowl","price":22.00,"image":null,\
                          "status":"ACTIVE","sellerId":"%s","category":"Pottery","description":""}
                        ]}""".formatted(OWN_PRODUCT, storeId, FOREIGN_PRODUCT, UUID.randomUUID());
                sendJson(exchange, 200, resp);
            });
            stubServer.start();
            stubPort = stubServer.getAddress().getPort();
        }
        String base = "http://127.0.0.1:" + stubPort;
        registry.add("khmercraft.store.auth.base-url", () -> base);
        registry.add("khmercraft.store.catalog.base-url", () -> base);
    }

    private static String onboardingFixture() throws IOException {
        java.nio.file.Path directory = java.nio.file.Path.of("").toAbsolutePath();
        while (directory != null && !java.nio.file.Files.isDirectory(directory.resolve("contracts"))) {
            directory = directory.getParent();
        }
        return java.nio.file.Files.readString(directory.resolve("contracts/fixtures/internal/seller-onboarding-response.json"));
    }

    @Test
    @org.junit.jupiter.api.DisplayName("BUG-043: auth-service is asked before the store transaction; when it is down, nothing is written")
    void anAuthOutageOpensNoStore() {
        AUTH_MODE.set("DOWN");
        ResponseEntity<JsonNode> refused = client.post().uri("/api/sellers/my-stores")
                .header(HttpHeaders.AUTHORIZATION, bearer(OTHER_USER, TestUserRole.BUYER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("storeName", "Kampot Pepper", "paymentMethod", "ABA"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(refused.getBody().at("/error/code").asText()).isEqualTo("UPSTREAM_UNAVAILABLE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stores WHERE user_id = ?", Integer.class, OTHER_USER)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class)).isZero();

        AUTH_MODE.set("OK");
        ResponseEntity<JsonNode> created = client.post().uri("/api/sellers/my-stores")
                .header(HttpHeaders.AUTHORIZATION, bearer(OTHER_USER, TestUserRole.BUYER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("storeName", "Kampot Pepper"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody().path("roleChanged").asBoolean()).as("no plan or payment method").isFalse();
        assertThat(created.getHeaders().get(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(ONBOARDING_CALL.get()).containsEntry("body", "{\"promoteToSeller\":false}");

        ResponseEntity<JsonNode> second = client.post().uri("/api/sellers/my-stores")
                .header(HttpHeaders.AUTHORIZATION, bearer(OTHER_USER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("storeName", "Kampot Pepper Two"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stores WHERE user_id = ?", Integer.class, OTHER_USER))
                .isEqualTo(1);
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
    private RabbitTemplate rabbit;

    private RestClient client;

    @BeforeEach
    void setUp() {
        AUTH_MODE.set("OK");
        ACTIVE_STORE_ID.set(null);
        jdbc.update("DELETE FROM outbox_events");
        jdbc.update("DELETE FROM warehouses");
        jdbc.update("DELETE FROM store_collection_products");
        jdbc.update("DELETE FROM store_collections");
        jdbc.update("DELETE FROM store_subcategories");
        jdbc.update("DELETE FROM store_categories");
        jdbc.update("DELETE FROM seller_applications");
        jdbc.update("DELETE FROM stores");
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .defaultStatusHandler(status -> true, (req, res) -> {})
                .build();
    }

    @Test
    void storeCreateProfileCategoriesCollectionsAndWarehouses() {
        // Unverified email from auth-service -> 403 EMAIL_NOT_VERIFIED
        AUTH_MODE.set("UNVERIFIED");
        ResponseEntity<JsonNode> unverified = client.post().uri("/api/sellers/my-stores")
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.BUYER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("storeName", "Phnom Penh Crafts", "subscriptionPlan", "PREMIUM"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(unverified.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(unverified.getBody().at("/error/code").asText()).isEqualTo("EMAIL_NOT_VERIFIED");

        // Create store with PREMIUM requested -> persists STARTER, echoes pendingPlan=PREMIUM, reissues cookies
        AUTH_MODE.set("OK");
        ResponseEntity<JsonNode> created = client.post().uri("/api/sellers/my-stores")
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.BUYER))
                .header("X-Forwarded-For", "203.0.113.9")
                .header(HttpHeaders.USER_AGENT, "Onboarding-Browser/2.0")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "storeName", "Phnom Penh Crafts",
                        "location", "Phnom Penh",
                        "subscriptionPlan", "PREMIUM",
                        "paymentMethod", "ABA"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody().path("roleChanged").asBoolean()).isTrue();
        assertThat(created.getBody().path("pendingPlan").asText()).isEqualTo("PREMIUM");
        assertThat(created.getBody().at("/store/subscriptionPlan").asText()).isEqualTo("STARTER");
        assertThat(created.getHeaders().get(HttpHeaders.SET_COOKIE)).hasSize(2)
                .allSatisfy(cookie -> assertThat(cookie).startsWith("khmercraft_"));
        assertThat(ONBOARDING_CALL.get())
                .containsEntry("path", "/internal/users/" + BUYER + "/seller-onboarding")
                .containsEntry("body", "{\"promoteToSeller\":true}")
                .containsEntry("forwardedFor", "203.0.113.9")
                .containsEntry("userAgent", "Onboarding-Browser/2.0")
                .containsEntry("serviceToken", "true");

        UUID storeId = UUID.fromString(created.getBody().at("/store/id").asText());
        ACTIVE_STORE_ID.set(storeId);

        // Empty profile update -> 422
        ResponseEntity<JsonNode> emptyProfile = client.put().uri("/api/sellers/my-stores/{id}/profile", storeId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of())
                .retrieve().toEntity(JsonNode.class);
        assertThat(emptyProfile.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // Cross-tenant profile update -> 404
        ResponseEntity<JsonNode> foreignProfile = client.put().uri("/api/sellers/my-stores/{id}/profile", storeId)
                .header(HttpHeaders.AUTHORIZATION, bearer(OTHER_USER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("storeTagline", "Hijack"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(foreignProfile.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Valid profile update -> 200
        ResponseEntity<JsonNode> updated = client.put().uri("/api/sellers/my-stores/{id}/profile", storeId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("storeTagline", "Handcrafted in Phnom Penh", "theme", "CLAY", "showContact", true))
                .retrieve().toEntity(JsonNode.class);
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody().path("theme").asText()).isEqualTo("CLAY");

        // Store category + subcategory + reorder (422 on unknown id)
        ResponseEntity<JsonNode> cat1 = client.post().uri("/api/store-categories/my-stores/{id}", storeId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Scarves"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(cat1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID catId = UUID.fromString(cat1.getBody().path("id").asText());

        ResponseEntity<JsonNode> badReorder = client.patch()
                .uri("/api/store-categories/my-stores/{id}/reorder", storeId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("orderedIds", List.of(UUID.randomUUID().toString())))
                .retrieve().toEntity(JsonNode.class);
        assertThat(badReorder.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<JsonNode> sub = client.post()
                .uri("/api/store-categories/my-stores/{id}/{catId}/subcategories", storeId, catId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Silk Krama"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(sub.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        UUID subId = UUID.fromString(sub.getBody().path("id").asText());

        ResponseEntity<JsonNode> updCat = client.patch()
                .uri("/api/store-categories/my-stores/{id}/{catId}", storeId, catId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Silk Scarves", "visible", true))
                .retrieve().toEntity(JsonNode.class);
        assertThat(updCat.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> reorderCats = client.patch()
                .uri("/api/store-categories/my-stores/{id}/reorder", storeId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("orderedIds", List.of(catId.toString())))
                .retrieve().toEntity(JsonNode.class);
        assertThat(reorderCats.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> reorderSubs = client.patch()
                .uri("/api/store-categories/my-stores/{id}/{catId}/subcategories/reorder", storeId, catId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("orderedIds", List.of(subId.toString())))
                .retrieve().toEntity(JsonNode.class);
        assertThat(reorderSubs.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> updSub = client.patch()
                .uri("/api/store-categories/my-stores/{id}/{catId}/subcategories/{subId}", storeId, catId, subId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Handwoven Krama", "visible", true))
                .retrieve().toEntity(JsonNode.class);
        assertThat(updSub.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> delSub = client.delete()
                .uri("/api/store-categories/my-stores/{id}/{catId}/subcategories/{subId}", storeId, catId, subId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(delSub.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> delCat = client.delete()
                .uri("/api/store-categories/my-stores/{id}/{catId}", storeId, catId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(delCat.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(delCat.getBody().path("deleted").asBoolean()).isTrue();

        // Store collections: foreign product -> 422; own product -> 201
        ResponseEntity<JsonNode> foreignColl = client.post()
                .uri("/api/store-collections/my-stores/{id}", storeId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Featured", "productIds", List.of(FOREIGN_PRODUCT.toString())))
                .retrieve().toEntity(JsonNode.class);
        assertThat(foreignColl.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<JsonNode> validColl = client.post()
                .uri("/api/store-collections/my-stores/{id}", storeId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Featured", "productIds", List.of(OWN_PRODUCT.toString())))
                .retrieve().toEntity(JsonNode.class);
        assertThat(validColl.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID collId = UUID.fromString(validColl.getBody().path("id").asText());

        ResponseEntity<JsonNode> listColls = client.get()
                .uri("/api/store-collections/my-stores/{id}", storeId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(listColls.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> updColl = client.patch()
                .uri("/api/store-collections/my-stores/{id}/{collId}", storeId, collId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Featured Items", "description", "Best picks"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(updColl.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> delColl = client.delete()
                .uri("/api/store-collections/my-stores/{id}/{collId}", storeId, collId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(delColl.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Warehouses: atomic single-default rule
        ResponseEntity<JsonNode> wh1 = client.post().uri("/api/warehouses/my-stores/{id}", storeId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Main Shop", "province", "Phnom Penh", "isDefault", true))
                .retrieve().toEntity(JsonNode.class);
        assertThat(wh1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(wh1.getBody().path("isDefault").asBoolean()).isTrue();

        ResponseEntity<JsonNode> wh2 = client.post().uri("/api/warehouses/my-stores/{id}", storeId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Storage", "province", "Kandal", "isDefault", true))
                .retrieve().toEntity(JsonNode.class);
        assertThat(wh2.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(wh2.getBody().path("isDefault").asBoolean()).isTrue();
        UUID wh1Id = UUID.fromString(wh1.getBody().path("id").asText());
        UUID wh2Id = UUID.fromString(wh2.getBody().path("id").asText());

        ResponseEntity<JsonNode> listWh = client.get().uri("/api/warehouses/my-stores/{id}", storeId)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(listWh.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> updWh = client.patch().uri("/api/warehouses/my-stores/{id}/{whId}", storeId, wh1Id)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Flagship Shop", "isDefault", true))
                .retrieve().toEntity(JsonNode.class);
        assertThat(updWh.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> delWh = client.delete().uri("/api/warehouses/my-stores/{id}/{whId}", storeId, wh2Id)
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(delWh.getStatusCode()).isEqualTo(HttpStatus.OK);

        Integer defaultCount = jdbc.queryForObject(
                "SELECT count(*) FROM warehouses WHERE store_id = ? AND is_default = true",
                Integer.class, storeId);
        assertThat(defaultCount).isEqualTo(1);

        List<String> events = jdbc.queryForList("SELECT event_type FROM outbox_events ORDER BY occurred_at", String.class);
        assertThat(events).contains("store.created.v1", "store.updated.v1");
    }

    @Test
    void sellerApplicationSubmitQueueAndAdminDecision() {
        ResponseEntity<JsonNode> applied = client.post().uri("/api/sellers/apply")
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.BUYER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "firstName", "Sophea",
                        "lastName", "Sok",
                        "phoneNumber", "+85512345678",
                        "province", "Siem Reap",
                        "primaryCategory", "Weaving"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(applied.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID appId = UUID.fromString(applied.getBody().path("id").asText());

        // Duplicate application -> 409 ALREADY_APPLIED
        ResponseEntity<JsonNode> dup = client.post().uri("/api/sellers/apply")
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.BUYER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "firstName", "Sophea",
                        "lastName", "Sok",
                        "phoneNumber", "+85512345678",
                        "province", "Siem Reap",
                        "primaryCategory", "Weaving"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(dup.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(dup.getBody().at("/error/code").asText()).isEqualTo("ALREADY_APPLIED");

        // Non-admin queue -> 403
        ResponseEntity<JsonNode> buyerQueue = client.get().uri("/api/sellers/apply")
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.BUYER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(buyerQueue.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<JsonNode> adminQueue = client.get().uri("/api/sellers/apply?status=SUBMITTED")
                .header(HttpHeaders.AUTHORIZATION, bearer(ADMIN, TestUserRole.ADMIN))
                .retrieve().toEntity(JsonNode.class);
        assertThat(adminQueue.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(adminQueue.getBody().path("total").asInt()).isEqualTo(1);

        // Reject without reason -> 422
        ResponseEntity<JsonNode> noReason = client.patch().uri("/api/sellers/apply/{id}", appId)
                .header(HttpHeaders.AUTHORIZATION, bearer(ADMIN, TestUserRole.ADMIN))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("decision", "REJECTED"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(noReason.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // Reject with reason -> 200 + store.rejected.v1
        ResponseEntity<JsonNode> rejected = client.patch().uri("/api/sellers/apply/{id}", appId)
                .header(HttpHeaders.AUTHORIZATION, bearer(ADMIN, TestUserRole.ADMIN))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("decision", "REJECTED", "rejectionReason", "Incomplete phone number"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rejected.getBody().path("status").asText()).isEqualTo("REJECTED");

        // Approve -> 200 + store.approved.v1
        ResponseEntity<JsonNode> approved = client.patch().uri("/api/sellers/apply/{id}", appId)
                .header(HttpHeaders.AUTHORIZATION, bearer(ADMIN, TestUserRole.ADMIN))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("decision", "APPROVED", "adminNotes", "Verified"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(approved.getBody().path("status").asText()).isEqualTo("APPROVED");

        List<String> events = jdbc.queryForList("SELECT event_type FROM outbox_events ORDER BY occurred_at", String.class);
        assertThat(events).contains("store.rejected.v1", "store.approved.v1");

        // Each review is also sent to admin-service's audit log (§21.5, Q-124).
        List<String> audits = jdbc.queryForList("SELECT concat(payload->>'action', ':', payload->'before'->>'status', "
                + "'>', payload->'after'->>'status', ':', coalesce(payload->>'reason', '-')) FROM outbox_events "
                + "WHERE event_type = 'admin.action.performed.v1' AND payload->>'entityId' = ? ORDER BY occurred_at, id",
                String.class, appId.toString());
        assertThat(audits).containsExactly(
                "SELLER_APPLICATION_REVIEWED:SUBMITTED>REJECTED:Incomplete phone number",
                "SELLER_APPLICATION_REVIEWED:REJECTED>APPROVED:-");
    }

    @Test
    void reviewAggregateUpdatedEventUpdatesStoreRating() throws Exception {
        ResponseEntity<JsonNode> created = client.post().uri("/api/sellers/my-stores")
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.BUYER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("storeName", "Kampot Spice"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID storeId = UUID.fromString(created.getBody().at("/store/id").asText());

        EventEnvelope envelope = new EventEnvelope(
                UUID.randomUUID(),
                "review.aggregate.updated.v1",
                "review-service",
                "review-aggregate/" + OWN_PRODUCT,
                Instant.now(),
                null,
                null,
                1,
                new ObjectMapper().valueToTree(Map.of(
                        "productId", OWN_PRODUCT,
                        "storeId", storeId,
                        "rating", 4.5,
                        "reviewCount", 12,
                        "storeRating", 4.3,
                        "storeReviewCount", 19)));
        byte[] payload = new ObjectMapper().findAndRegisterModules().writeValueAsBytes(envelope);
        rabbit.send("kc.events", "review.aggregate.updated.v1",
                MessageBuilder.withBody(payload).setContentType("application/json").build());

        long deadline = System.currentTimeMillis() + 5000;
        BigDecimal rating = null;
        while (System.currentTimeMillis() < deadline) {
            rating = jdbc.queryForObject("SELECT rating FROM stores WHERE id = ?", BigDecimal.class, storeId);
            if (new BigDecimal("4.3").compareTo(rating) == 0) {
                break;
            }
            Thread.sleep(100);
        }
        assertThat(rating).isEqualByComparingTo("4.3");
        Integer count = jdbc.queryForObject("SELECT review_count FROM stores WHERE id = ?", Integer.class, storeId);
        assertThat(count).isEqualTo(19);
    }

    private static String bearer(UUID userId, TestUserRole role) {
        return "Bearer " + TestJwtFactory.token(new TestUserFixture(userId, role, 1));
    }
}
