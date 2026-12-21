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
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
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
class OrderOversellRaceIT extends AbstractIntegrationTest {

    private static final UUID BUYER_ONE = UUID.fromString("018f0000-0000-7000-8000-000000000111");
    private static final UUID BUYER_TWO = UUID.fromString("018f0000-0000-7000-8000-000000000112");
    private static final UUID PRODUCT_A = UUID.fromString("018f0000-0000-7000-8000-000000000201");
    private static final UUID SELLER_STORE = UUID.fromString("018f0000-0000-7000-8000-000000000301");
    private static final UUID SELLER_USER = UUID.fromString("018f0000-0000-7000-8000-000000000401");

    private static HttpServer upstream;
    private static final AtomicBoolean lastUnitAvailable = new AtomicBoolean(true);

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void startMockUpstreams() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress(0), 0);
        upstream.createContext("/internal/stock/reserve", exchange -> {
            if (lastUnitAvailable.compareAndSet(true, false)) {
                respond(exchange, 200, """
                        {"lines":[{"productId":"%s","name":"Last Krama","price":20.00,"quantity":1,
                        "subtotal":20.00,"sellerId":"%s","sellerUserId":"%s","sellerName":"Angkor Silk",
                        "storeName":"Angkor Silk Studio"}]}
                        """.replace("\n", "").formatted(PRODUCT_A, SELLER_STORE, SELLER_USER));
            } else {
                respond(exchange, 409, """
                        {"error":{"code":"INSUFFICIENT_STOCK","message":"Insufficient stock","details":{"available":0,"requested":1}}}
                        """);
            }
        });
        upstream.createContext("/internal/stock/release", exchange -> respond(exchange, 200, "{\"released\":true}"));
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
        lastUnitAvailable.set(true);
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

    @RepeatedTest(100)
    @DisplayName("ORD-4 two buyers race for the last unit: exactly one 201, the other 409")
    void ord4OversellRaceNeverDoubleSucceeds() throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<ResponseEntity<JsonNode>> buyerOne = () -> {
                ready.countDown();
                go.await();
                return placeOrder(BUYER_ONE);
            };
            Callable<ResponseEntity<JsonNode>> buyerTwo = () -> {
                ready.countDown();
                go.await();
                return placeOrder(BUYER_TWO);
            };
            Future<ResponseEntity<JsonNode>> first = pool.submit(buyerOne);
            Future<ResponseEntity<JsonNode>> second = pool.submit(buyerTwo);
            ready.await();
            go.countDown();

            ResponseEntity<JsonNode> r1 = first.get();
            ResponseEntity<JsonNode> r2 = second.get();
            long created = List.of(r1, r2).stream()
                    .filter(r -> r.getStatusCode() == HttpStatus.CREATED)
                    .count();
            long conflict = List.of(r1, r2).stream()
                    .filter(r -> r.getStatusCode() == HttpStatus.CONFLICT
                            && "INSUFFICIENT_STOCK".equals(r.getBody().at("/error/code").asText()))
                    .count();
            assertThat(created).isEqualTo(1);
            assertThat(conflict).isEqualTo(1);
            assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM orders", Integer.class)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    private ResponseEntity<JsonNode> placeOrder(UUID buyerId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(buyerId, TestUserRole.BUYER, 1)));
        Map<String, Object> body = Map.of(
                "items", List.of(Map.of("productId", PRODUCT_A, "quantity", 1)),
                "deliveryInfo", Map.of(
                        "fullName", "Race Buyer",
                        "phone", "+85512345678",
                        "province", "Siem Reap",
                        "city", "Siem Reap",
                        "address", "Wat Bo village, house 12"),
                "paymentMethod", "COD");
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
