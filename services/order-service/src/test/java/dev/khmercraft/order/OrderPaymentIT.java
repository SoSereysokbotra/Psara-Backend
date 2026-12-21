package dev.khmercraft.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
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

@TestPropertySource(properties = {
    "khmercraft.order.payment-enabled=true",
    "spring.rabbitmq.listener.simple.auto-startup=false",
})
class OrderPaymentIT extends AbstractIntegrationTest {

    private static final UUID BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000101");
    private static final UUID PRODUCT_A = UUID.fromString("018f0000-0000-7000-8000-000000000201");
    private static final UUID SELLER_STORE = UUID.fromString("018f0000-0000-7000-8000-000000000301");
    private static final UUID SELLER_USER = UUID.fromString("018f0000-0000-7000-8000-000000000401");

    private static HttpServer upstream;
    private static final AtomicInteger releaseCalls = new AtomicInteger();
    private static final AtomicInteger paymentCalls = new AtomicInteger();
    private static final AtomicReference<Integer> paymentStatus = new AtomicReference<>(200);

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void startMockUpstreams() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress(0), 0);
        upstream.createContext("/internal/stock/reserve", exchange -> respond(exchange, 200, """
                {"lines":[{"productId":"%s","name":"Silk Krama","price":20.00,"quantity":1,
                "subtotal":20.00,"sellerId":"%s","sellerUserId":"%s","sellerName":"Angkor Silk",
                "storeName":"Angkor Silk Studio"}]}
                """.replace("\n", "").formatted(PRODUCT_A, SELLER_STORE, SELLER_USER)));
        upstream.createContext("/internal/stock/release", exchange -> {
            releaseCalls.incrementAndGet();
            respond(exchange, 200, "{\"released\":true}");
        });
        upstream.createContext("/internal/carts/", exchange -> {
            if ("DELETE".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
                return;
            }
            respond(exchange, 200, "{\"items\":[]}");
        });
        upstream.createContext("/internal/payments", exchange -> {
            paymentCalls.incrementAndGet();
            if (paymentStatus.get() != 200) {
                respond(exchange, paymentStatus.get(), "{\"error\":{\"code\":\"PAYMENT_UNAVAILABLE\"}}");
                return;
            }
            respond(exchange, 200, """
                    {"tranId":"tran-1","qrImage":"https://cdn.test/qr.png","qrString":"qr-data","deeplink":"aba://pay"}
                    """);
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
        registry.add("khmercraft.order.payment-uri", () -> baseUrl);
    }

    @BeforeEach
    void resetState() {
        releaseCalls.set(0);
        paymentCalls.set(0);
        paymentStatus.set(200);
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
    @DisplayName("ORD-2 PayWay checkout: 201 with payment PENDING and a payment intent")
    void ord2PaywayCheckoutReturns201Pending() {
        ResponseEntity<JsonNode> response = postPayway();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().path("orderStatus").asText()).isEqualTo("PENDING");
        assertThat(response.getBody().path("paymentStatus").asText()).isEqualTo("PENDING");
        assertThat(response.getBody().path("hasPaymentTranId").asBoolean()).isTrue();
        assertThat(paymentCalls.get()).isEqualTo(1);
        assertThat(releaseCalls.get()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT payment_tran_id FROM orders", String.class))
                .isEqualTo("tran-1");
    }

    @Test
    @DisplayName("Payment-intent failure cancels the order and releases stock exactly once")
    void paymentIntentFailureReleasesStockOnce() {
        paymentStatus.set(500);
        ResponseEntity<JsonNode> response = postPayway();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().at("/error/code").asText()).isEqualTo("PAYMENT_UNAVAILABLE");
        assertThat(paymentCalls.get()).isEqualTo(1);
        assertThat(releaseCalls.get()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT order_status FROM orders", String.class))
                .isEqualTo("CANCELLED");
        Integer historyRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM order_status_history WHERE status = 'CANCELLED'", Integer.class);
        assertThat(historyRows).isEqualTo(1);
    }

    private ResponseEntity<JsonNode> postPayway() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(BUYER, TestUserRole.BUYER, 1)));
        Map<String, Object> body = Map.of(
                "items", List.of(Map.of("productId", PRODUCT_A, "quantity", 1)),
                "deliveryInfo", Map.of(
                        "fullName", "Sokha Chan",
                        "phone", "+85512345678",
                        "province", "Siem Reap",
                        "city", "Siem Reap",
                        "address", "Wat Bo village, house 12"),
                "paymentMethod", "ABA_PAYWAY");
        return http.exchange("/api/orders", HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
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
