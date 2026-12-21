package dev.khmercraft.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class OrderCheckoutIT extends AbstractIntegrationTest {

    private static final UUID BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000101");
    private static final UUID PRODUCT_A = UUID.fromString("018f0000-0000-7000-8000-000000000201");
    private static final UUID SELLER_STORE = UUID.fromString("018f0000-0000-7000-8000-000000000301");
    private static final UUID SELLER_USER = UUID.fromString("018f0000-0000-7000-8000-000000000401");

    private static final ObjectMapper JSON = new ObjectMapper();

    private static HttpServer upstream;
    private static final AtomicInteger reserveCalls = new AtomicInteger();
    private static final AtomicInteger releaseCalls = new AtomicInteger();
    private static final AtomicInteger cartClearCalls = new AtomicInteger();
    private static final List<String> cartLinesJson = new CopyOnWriteArrayList<>();
    private static final List<String> reserveRequestBodies = new CopyOnWriteArrayList<>();
    private static final AtomicReference<Integer> reserveStatus = new AtomicReference<>(200);

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void startMockUpstreams() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress(0), 0);
        upstream.createContext("/internal/stock/reserve", exchange -> {
            reserveCalls.incrementAndGet();
            reserveRequestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int status = reserveStatus.get();
            if (status == 409) {
                respond(exchange, 409, """
                        {"error":{"code":"INSUFFICIENT_STOCK","message":"Insufficient stock","details":{"available":1,"requested":5}}}
                        """);
                return;
            }
            if (status != 200) {
                respond(exchange, status, "{\"error\":{\"code\":\"INTERNAL_ERROR\",\"message\":\"down\"}}");
                return;
            }
            respond(exchange, 200, """
                    {"lines":[{"productId":"%s","name":"Silk Krama","price":20.00,"quantity":2,
                    "subtotal":40.00,"sellerId":"%s","sellerUserId":"%s","sellerName":"Angkor Silk",
                    "storeName":"Angkor Silk Studio","image":"https://cdn.test/krama.webp"}]}
                    """.replace("\n", "").formatted(PRODUCT_A, SELLER_STORE, SELLER_USER));
        });
        upstream.createContext("/internal/stock/release", exchange -> {
            releaseCalls.incrementAndGet();
            respond(exchange, 200, "{\"released\":true}");
        });
        upstream.createContext("/internal/carts/", exchange -> {
            if ("DELETE".equals(exchange.getRequestMethod())) {
                cartClearCalls.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
                return;
            }
            String items = String.join(",", cartLinesJson);
            respond(exchange, 200, "{\"items\":[" + items + "]}");
        });
        upstream.start();
    }

    @AfterAll
    static void stopMockUpstreams() {
        if (upstream != null) {
            upstream.stop(0);
        }
    }

    @DynamicPropertySource
    static void upstreamUrls(DynamicPropertyRegistry registry) {
        String baseUrl = "http://localhost:" + upstream.getAddress().getPort();
        registry.add("khmercraft.order.catalog-uri", () -> baseUrl);
        registry.add("khmercraft.order.cart-uri", () -> baseUrl);
    }

    @BeforeEach
    void resetState() {
        reserveCalls.set(0);
        releaseCalls.set(0);
        cartClearCalls.set(0);
        reserveStatus.set(200);
        cartLinesJson.clear();
        reserveRequestBodies.clear();
        cleanDatabase();
    }

    @AfterEach
    void cleanDatabase() {
        jdbcTemplate.update("DELETE FROM processed_events");
        jdbcTemplate.update("DELETE FROM outbox_events");
        jdbcTemplate.update("DELETE FROM idempotency_keys");
        jdbcTemplate.update("DELETE FROM order_sagas");
        jdbcTemplate.update("DELETE FROM order_status_history");
        jdbcTemplate.update("DELETE FROM delivery_info");
        jdbcTemplate.update("DELETE FROM order_items");
        jdbcTemplate.update("DELETE FROM orders");
    }

    @Test
    @DisplayName("ORD-1 COD checkout from cart: 201, PENDING/PENDING, cart cleared, stock reserved")
    void ord1CodCheckoutFromCart() {
        cartLinesJson.add("{\"productId\":\"" + PRODUCT_A + "\",\"quantity\":2}");
        ResponseEntity<JsonNode> response = post("/api/orders", Map.of(
                "deliveryInfo", validDelivery(),
                "paymentMethod", "COD"), null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode order = response.getBody();
        assertThat(order.path("orderStatus").asText()).isEqualTo("PENDING");
        assertThat(order.path("paymentStatus").asText()).isEqualTo("PENDING");
        assertThat(order.path("subtotal").decimalValue()).isEqualByComparingTo("40.00");
        assertThat(order.path("deliveryFee").decimalValue()).isEqualByComparingTo("3.50");
        assertThat(order.path("totalAmount").decimalValue()).isEqualByComparingTo("43.50");
        assertThat(order.path("statusHistory")).hasSize(1);
        assertThat(cartClearCalls.get()).isEqualTo(1);
        assertThat(reserveCalls.get()).isEqualTo(1);
        Integer outboxCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE event_type = 'order.placed.v1'", Integer.class);
        assertThat(outboxCount).isEqualTo(1);
    }

    @Test
    @DisplayName("ORD-3 totalAmount in request body -> 422 VALIDATION_ERROR")
    void ord3RequestBodyTotalAmountRejected() {
        ResponseEntity<JsonNode> response = post("/api/orders", Map.of(
                "items", List.of(Map.of("productId", PRODUCT_A, "quantity", 1)),
                "deliveryInfo", validDelivery(),
                "paymentMethod", "COD",
                "totalAmount", 0.01), null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody().at("/error/code").asText()).isEqualTo("VALIDATION_ERROR");
        assertThat(reserveCalls.get()).isZero();
    }

    @Test
    @DisplayName("ORD-5 duplicate product ids merged before reservation")
    void ord5DuplicateProductIdsMerged() throws IOException {
        Map<String, Object> body = Map.of(
                "items", List.of(
                        Map.of("productId", PRODUCT_A, "quantity", 1),
                        Map.of("productId", PRODUCT_A, "quantity", 1)),
                "deliveryInfo", validDelivery(),
                "paymentMethod", "COD");

        ResponseEntity<JsonNode> response = post("/api/orders", body, null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode reserveRequest = JSON.readTree(reserveRequestBodies.getFirst());
        assertThat(reserveRequest.path("lines")).hasSize(1);
        assertThat(reserveRequest.at("/lines/0/productId").asText()).isEqualTo(PRODUCT_A.toString());
        assertThat(reserveRequest.at("/lines/0/quantity").asInt()).isEqualTo(2);
        assertThat(response.getBody().path("items")).hasSize(1);
    }

    @Test
    @DisplayName("ORD-6 one line out of stock: 409 INSUFFICIENT_STOCK and nothing persisted")
    void ord6OutOfStockPersistsNothing() {
        reserveStatus.set(409);
        ResponseEntity<JsonNode> response = post("/api/orders", Map.of(
                "items", List.of(Map.of("productId", PRODUCT_A, "quantity", 5)),
                "deliveryInfo", validDelivery(),
                "paymentMethod", "COD"), null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().at("/error/code").asText()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(response.getBody().at("/error/details/available").asInt()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM orders", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM order_items", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM outbox_events", Integer.class)).isZero();
        assertThat(releaseCalls.get()).isZero();
    }

    @Test
    @DisplayName("ORD-13 order number matches KC-YYMMDD-XXXXXX and is unique")
    void ord13OrderNumberFormatAndUniqueness() {
        String first = createOrderAndGetNumber();
        String second = createOrderAndGetNumber();
        assertThat(first).matches("^KC-\\d{6}-[0-9A-Z]{6}$");
        assertThat(second).matches("^KC-\\d{6}-[0-9A-Z]{6}$");
        assertThat(first).isNotEqualTo(second);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(DISTINCT order_number) FROM orders", Integer.class)).isEqualTo(2);
    }

    @Test
    @DisplayName("POST /api/orders validation rejects missing deliveryInfo and invalid quantity")
    void createValidationRejectsInvalidPayload() {
        ResponseEntity<JsonNode> missingDelivery = post("/api/orders", Map.of(
                "items", List.of(Map.of("productId", PRODUCT_A, "quantity", 1)),
                "paymentMethod", "COD"), null);
        assertThat(missingDelivery.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(missingDelivery.getBody().at("/error/code").asText()).isEqualTo("VALIDATION_ERROR");

        ResponseEntity<JsonNode> zeroQuantity = post("/api/orders", Map.of(
                "items", List.of(Map.of("productId", PRODUCT_A, "quantity", 0)),
                "deliveryInfo", validDelivery(),
                "paymentMethod", "COD"), null);
        assertThat(zeroQuantity.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(zeroQuantity.getBody().at("/error/code").asText()).isEqualTo("VALIDATION_ERROR");
        assertThat(reserveCalls.get()).isZero();
    }

    @Test
    @DisplayName("POST /api/v1/orders success returns the money envelope")
    void v1CreateWrapsMoneyFields() {
        ResponseEntity<JsonNode> response = post("/api/v1/orders", Map.of(
                "items", List.of(Map.of("productId", PRODUCT_A, "quantity", 2)),
                "deliveryInfo", validDelivery(),
                "paymentMethod", "COD"), null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().at("/totalAmount/amount").asText()).isEqualTo("43.50");
        assertThat(response.getBody().at("/totalAmount/currency").asText()).isEqualTo("USD");
    }

    @Test
    @DisplayName("POST /api/v1/orders validation rejects a malformed body with 422")
    void v1CreateValidationRejectsMalformedBody() {
        ResponseEntity<JsonNode> response = post("/api/v1/orders", Map.of(
                "deliveryInfo", validDelivery(), "paymentMethod", "COD", "extra", true), null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody().path("code").asText()).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    @DisplayName("POST /api/orders empty cart returns 400 CART_EMPTY")
    void checkoutFromEmptyCartReturns400() {
        ResponseEntity<JsonNode> empty = post("/api/orders", Map.of(
                "deliveryInfo", validDelivery(),
                "paymentMethod", "COD"), null);
        assertThat(empty.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(empty.getBody().at("/error/code").asText()).isEqualTo("CART_EMPTY");
    }

    @Test
    @DisplayName("POST /api/orders with items ignores the cart and does not clear it")
    void checkoutWithItemsIgnoresCart() {
        cartLinesJson.add("{\"productId\":\"" + PRODUCT_A + "\",\"quantity\":9}");
        ResponseEntity<JsonNode> response = post("/api/orders", Map.of(
                "items", List.of(Map.of("productId", PRODUCT_A, "quantity", 1)),
                "deliveryInfo", validDelivery(),
                "paymentMethod", "COD"), null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(cartClearCalls.get()).isZero();
    }

    @Test
    @DisplayName("Idempotency-Key replays the stored 201 and rejects a different payload with 409")
    void idempotencyKeyReplaysAndRejectsDifferentPayload() {
        String key = "checkout-key-1";
        Map<String, Object> body = Map.of(
                "items", List.of(Map.of("productId", PRODUCT_A, "quantity", 2)),
                "deliveryInfo", validDelivery(),
                "paymentMethod", "COD");

        ResponseEntity<JsonNode> first = post("/api/orders", body, key);
        ResponseEntity<JsonNode> replay = post("/api/orders", body, key);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replay.getBody()).isEqualTo(first.getBody());
        assertThat(reserveCalls.get()).isEqualTo(1);

        Map<String, Object> differentBody = Map.of(
                "items", List.of(Map.of("productId", PRODUCT_A, "quantity", 3)),
                "deliveryInfo", validDelivery(),
                "paymentMethod", "COD");
        ResponseEntity<JsonNode> conflict = post("/api/orders", differentBody, key);
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflict.getBody().at("/error/code").asText()).isEqualTo("ILLEGAL_TRANSITION");
    }

    @Test
    @DisplayName("ABA_PAYWAY disabled returns 503 PAYMENT_UNAVAILABLE and releases stock once")
    void abaPaywayDisabledReturns503AndCompensatesStock() {
        ResponseEntity<JsonNode> response = post("/api/orders", Map.of(
                "items", List.of(Map.of("productId", PRODUCT_A, "quantity", 2)),
                "deliveryInfo", validDelivery(),
                "paymentMethod", "ABA_PAYWAY"), null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().at("/error/code").asText()).isEqualTo("PAYMENT_UNAVAILABLE");
        assertThat(releaseCalls.get()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT order_status FROM orders", String.class))
                .isEqualTo("CANCELLED");
        Integer cancelled = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE event_type = 'order.cancelled.v1'", Integer.class);
        assertThat(cancelled).isEqualTo(1);
    }

    private String createOrderAndGetNumber() {
        ResponseEntity<JsonNode> response = post("/api/orders", Map.of(
                "items", List.of(Map.of("productId", PRODUCT_A, "quantity", 2)),
                "deliveryInfo", validDelivery(),
                "paymentMethod", "COD"), null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().path("orderNumber").asText();
    }

    private ResponseEntity<JsonNode> post(String path, Object body, String idempotencyKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(BUYER, TestUserRole.BUYER, 1)));
        if (idempotencyKey != null) {
            headers.set("Idempotency-Key", idempotencyKey);
        }
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private static Map<String, Object> validDelivery() {
        return Map.of(
                "fullName", "Sokha Chan",
                "phone", "+85512345678",
                "province", "Siem Reap",
                "city", "Siem Reap",
                "address", "Wat Bo village, house 12");
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String json)
            throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
