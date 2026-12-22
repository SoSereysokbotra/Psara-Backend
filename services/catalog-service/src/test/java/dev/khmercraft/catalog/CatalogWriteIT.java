package dev.khmercraft.catalog;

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
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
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

class CatalogWriteIT extends AbstractIntegrationTest {

    private static final UUID SELLER_A = UUID.fromString("018f0000-0000-7000-8000-000000000011");
    private static final UUID SELLER_B = UUID.fromString("018f0000-0000-7000-8000-000000000012");
    private static final UUID BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000013");
    private static final UUID STORE_A = UUID.fromString("018f0000-0000-7000-8000-000000000911");
    private static final UUID STORE_B = UUID.fromString("018f0000-0000-7000-8000-000000000912");
    private static final UUID READY_MEDIA = UUID.fromString("018f0000-0000-7000-8000-000000000901");
    private static final UUID PENDING_MEDIA = UUID.fromString("018f0000-0000-7000-8000-000000000902");

    private static final AtomicReference<String> ORDER_MODE = new AtomicReference<>("CLOSED");
    private static HttpServer stubServer;
    private static int stubPort;

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        if (stubServer == null) {
            stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stubServer.createContext("/internal/stores/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String body;
                if (path.endsWith("/by-owner/" + SELLER_A)) {
                    body = """
                            {"stores":[{"id":"%s","name":"Angkor Silk Studio","slug":"angkor-silk-studio",\
                            "ownerId":"%s","logoUrl":null,"verified":true}]}""".formatted(STORE_A, SELLER_A);
                } else if (path.endsWith("/by-owner/" + SELLER_B)) {
                    body = """
                            {"stores":[{"id":"%s","name":"Kampot Pottery","slug":"kampot-pottery",\
                            "ownerId":"%s","logoUrl":null,"verified":true}]}""".formatted(STORE_B, SELLER_B);
                } else if (path.endsWith("/" + STORE_A)) {
                    body = """
                            {"id":"%s","name":"Angkor Silk Studio","slug":"angkor-silk-studio",\
                            "ownerId":"%s","logoUrl":null,"verified":true}""".formatted(STORE_A, SELLER_A);
                } else {
                    exchange.sendResponseHeaders(404, -1);
                    exchange.close();
                    return;
                }
                sendJson(exchange, 200, body);
            });
            stubServer.createContext("/internal/media/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                if (path.endsWith("/" + READY_MEDIA)) {
                    sendJson(exchange, 200, """
                            {"id":"%s","kind":"IMAGE","status":"READY",\
                            "url":"https://cdn.example.com/full.jpg",\
                            "variants":{"thumb":"https://cdn.example.com/thumb.jpg",\
                            "card":"https://cdn.example.com/card.jpg",\
                            "full":"https://cdn.example.com/full.jpg"}}""".formatted(READY_MEDIA));
                } else if (path.endsWith("/" + PENDING_MEDIA)) {
                    sendJson(exchange, 200, """
                            {"id":"%s","kind":"IMAGE","status":"PENDING","url":null,"variants":{}}"""
                            .formatted(PENDING_MEDIA));
                } else {
                    exchange.sendResponseHeaders(404, -1);
                    exchange.close();
                }
            });
            stubServer.createContext("/internal/orders/open-for-product/", exchange -> {
                String mode = ORDER_MODE.get();
                if ("DOWN".equals(mode)) {
                    exchange.close();
                    return;
                }
                if ("OPEN".equals(mode)) {
                    sendJson(exchange, 200, "{\"open\":true,\"count\":2}");
                } else {
                    sendJson(exchange, 200, "{\"open\":false,\"count\":0}");
                }
            });
            stubServer.start();
            stubPort = stubServer.getAddress().getPort();
        }
        String base = "http://127.0.0.1:" + stubPort;
        registry.add("khmercraft.catalog.store-service-uri", () -> base);
        registry.add("khmercraft.catalog.media-service-uri", () -> base);
        registry.add("khmercraft.catalog.order-service-uri", () -> base);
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
        ORDER_MODE.set("CLOSED");
        cleanup();
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .defaultStatusHandler(status -> true, (req, res) -> {})
                .build();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    private void cleanup() {
        jdbc.update("DELETE FROM outbox_events WHERE aggregate_type = 'product'");
        jdbc.update("DELETE FROM processed_events");
        jdbc.update("DELETE FROM products WHERE store_id IN (?, ?)", STORE_A, STORE_B);
    }

    @Test
    void createEditMineStockAndArchiveLifecycle() {
        // Buyer is forbidden from creating or listing mine
        ResponseEntity<JsonNode> buyerCreate = client.post().uri("/api/products")
                .header(HttpHeaders.AUTHORIZATION, bearer(BUYER, TestUserRole.BUYER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Silk Krama", "price", 15, "category", "Weaving"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(buyerCreate.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Validation failure (422)
        ResponseEntity<JsonNode> invalid = client.post().uri("/api/v1/products")
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "X", "price", -1, "category", ""))
                .retrieve().toEntity(JsonNode.class);
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(invalid.getBody().path("code").asText()).isEqualTo("VALIDATION_ERROR");

        // Reject PENDING media id (422)
        ResponseEntity<JsonNode> pendingMedia = client.post().uri("/api/products")
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "name", "Silk Krama",
                        "price", 15,
                        "category", "Weaving",
                        "images", List.of(PENDING_MEDIA.toString())))
                .retrieve().toEntity(JsonNode.class);
        assertThat(pendingMedia.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // Create with READY media + spoofed sellerId/sellerName (BR-43 strips & derives from store-service)
        ResponseEntity<JsonNode> created = client.post().uri("/api/products")
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "name", "Silk Krama",
                        "price", 18.50,
                        "category", "Weaving",
                        "stock", 10,
                        "sellerId", SELLER_B.toString(),
                        "sellerName", "Spoofed Name",
                        "storeName", "Spoofed Store",
                        "images", List.of(READY_MEDIA.toString())))
                .retrieve().toEntity(JsonNode.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID productId = UUID.fromString(created.getBody().path("id").asText());
        assertThat(created.getBody().path("slug").asText()).isEqualTo("silk-krama");
        assertThat(created.getBody().path("sellerId").asText()).isEqualTo(STORE_A.toString());
        assertThat(created.getBody().path("storeName").asText()).isEqualTo("Angkor Silk Studio");
        assertThat(created.getBody().path("image").asText()).isEqualTo("https://cdn.example.com/full.jpg");

        // Slug auto-suffixing (BR-45)
        ResponseEntity<JsonNode> second = client.post().uri("/api/products")
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Silk Krama", "price", 20, "category", "Weaving"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getBody().path("slug").asText()).isEqualTo("silk-krama-2");

        // Explicit duplicate slug -> 409 SLUG_TAKEN
        ResponseEntity<JsonNode> dupSlug = client.post().uri("/api/products")
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Another", "slug", "silk-krama", "price", 20, "category", "Weaving"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(dupSlug.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(dupSlug.getBody().at("/error/code").asText()).isEqualTo("SLUG_TAKEN");

        // Cross-tenant edit -> 404 PRODUCT_NOT_FOUND
        ResponseEntity<JsonNode> crossEdit = client.patch().uri("/api/products/{id}", productId)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_B, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("price", 99))
                .retrieve().toEntity(JsonNode.class);
        assertThat(crossEdit.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // Seller A updates product details, images and variants
        ResponseEntity<JsonNode> patched = client.patch().uri("/api/products/{id}", productId)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "name", "Silk Krama Deluxe",
                        "description", "Updated handwoven scarf",
                        "price", 22.50,
                        "compareAtPrice", 28.00,
                        "images", List.of("https://cdn.example.com/updated.jpg"),
                        "variants", List.of(Map.of("label", "Red", "image", READY_MEDIA.toString()))))
                .retrieve().toEntity(JsonNode.class);
        assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(patched.getBody().path("slug").asText()).isEqualTo("silk-krama-deluxe");
        assertThat(patched.getBody().path("variants")).hasSize(1);

        // Seller A mine lists both products with search & status filters
        ResponseEntity<JsonNode> mine = client.get().uri("/api/products/mine?status=ACTIVE&search=Silk")
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(mine.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(mine.getBody().path("total").asInt()).isEqualTo(2);

        // Stock decrement & restore emits outbox events
        ResponseEntity<JsonNode> dec = client.patch().uri("/api/products/{id}/stock", productId)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("stock", 4))
                .retrieve().toEntity(JsonNode.class);
        assertThat(dec.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(dec.getBody().path("stock").asInt()).isEqualTo(4);

        ResponseEntity<JsonNode> inc = client.patch().uri("/api/products/{id}/stock", productId)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("stock", 8))
                .retrieve().toEntity(JsonNode.class);
        assertThat(inc.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(inc.getBody().path("stock").asInt()).isEqualTo(8);

        // BR-57: order-service unreachable -> 503 UPSTREAM_UNAVAILABLE
        ORDER_MODE.set("DOWN");
        ResponseEntity<JsonNode> downArchive = client.delete().uri("/api/products/{id}", productId)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(downArchive.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(downArchive.getBody().at("/error/code").asText()).isEqualTo("UPSTREAM_UNAVAILABLE");

        // BR-57: open orders -> 409 PRODUCT_IN_OPEN_ORDERS
        ORDER_MODE.set("OPEN");
        ResponseEntity<JsonNode> openArchive = client.delete().uri("/api/products/{id}", productId)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(openArchive.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(openArchive.getBody().at("/error/code").asText()).isEqualTo("PRODUCT_IN_OPEN_ORDERS");

        // BR-57: no open orders -> 200 {archived:true}
        ORDER_MODE.set("CLOSED");
        ResponseEntity<JsonNode> archived = client.delete().uri("/api/products/{id}", productId)
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(archived.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(archived.getBody().path("archived").asBoolean()).isTrue();

        List<String> eventTypes = jdbc.queryForList(
                "SELECT event_type FROM outbox_events ORDER BY occurred_at", String.class);
        assertThat(eventTypes).contains(
                "product.created.v1",
                "product.updated.v1",
                "stock.decremented.v1",
                "stock.restored.v1",
                "product.archived.v1");
    }

    @Test
    void storeUpdatedEventSyncsProductStoreName() throws Exception {
        ResponseEntity<JsonNode> created = client.post().uri("/api/products")
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER_A, TestUserRole.SELLER))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Woven Scarf", "price", 12, "category", "Weaving"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID productId = UUID.fromString(created.getBody().path("id").asText());

        UUID eventId = UUID.randomUUID();
        EventEnvelope envelope = new EventEnvelope(
                eventId,
                "store.updated.v1",
                "store-service",
                "store/" + STORE_A,
                Instant.now(),
                null,
                null,
                1,
                new ObjectMapper().valueToTree(Map.of("storeId", STORE_A, "storeName", "Angkor Silk Atelier")));
        byte[] payload = new ObjectMapper().findAndRegisterModules().writeValueAsBytes(envelope);
        rabbit.send("kc.events", "store.updated.v1",
                MessageBuilder.withBody(payload).setContentType("application/json").build());

        long deadline = System.currentTimeMillis() + 5000;
        String storeName = null;
        while (System.currentTimeMillis() < deadline) {
            storeName = jdbc.queryForObject(
                    "SELECT store_name FROM products WHERE id = ?", String.class, productId);
            if ("Angkor Silk Atelier".equals(storeName)) {
                break;
            }
            Thread.sleep(100);
        }
        assertThat(storeName).isEqualTo("Angkor Silk Atelier");
    }

    private static String bearer(UUID userId, TestUserRole role) {
        return "Bearer " + TestJwtFactory.token(new TestUserFixture(userId, role, 1));
    }
}
