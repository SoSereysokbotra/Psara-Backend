package dev.khmercraft.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.order.domain.OrderSaga;
import dev.khmercraft.order.repo.OrderSagaRepository;
import dev.khmercraft.order.service.OrderSagaRecoveryJob;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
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

@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class OrderCompensationIT extends AbstractIntegrationTest {

    private static final UUID BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000101");
    private static final UUID PRODUCT_A = UUID.fromString("018f0000-0000-7000-8000-000000000201");
    private static final UUID SELLER_STORE = UUID.fromString("018f0000-0000-7000-8000-000000000301");
    private static final UUID SELLER_USER = UUID.fromString("018f0000-0000-7000-8000-000000000401");

    private static HttpServer upstream;
    private static final AtomicInteger releaseCalls = new AtomicInteger();
    private static final AtomicReference<Integer> reserveStatus = new AtomicReference<>(200);
    private static final AtomicReference<Boolean> badLine = new AtomicReference<>(false);

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OrderSagaRepository sagas;

    @Autowired
    private OrderSagaRecoveryJob recoveryJob;

    @BeforeAll
    static void startMockUpstreams() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress(0), 0);
        upstream.createContext("/internal/stock/reserve", exchange -> {
            if (reserveStatus.get() != 200) {
                respond(exchange, reserveStatus.get(), "{\"error\":{\"code\":\"INTERNAL_ERROR\",\"message\":\"down\"}}");
                return;
            }
            String sellerName = Boolean.TRUE.equals(badLine.get()) ? "X".repeat(500) : "Angkor Silk";
            respond(exchange, 200, """
                    {"lines":[{"productId":"%s","name":"Silk Krama","price":20.00,"quantity":1,
                    "subtotal":20.00,"sellerId":"%s","sellerUserId":"%s","sellerName":"%s",
                    "storeName":"Angkor Silk Studio"}]}
                    """.replace("\n", "").formatted(PRODUCT_A, SELLER_STORE, SELLER_USER, sellerName));
        });
        upstream.createContext("/internal/stock/release", exchange -> {
            releaseCalls.incrementAndGet();
            respond(exchange, 200, "{\"released\":true}");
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
        releaseCalls.set(0);
        reserveStatus.set(200);
        badLine.set(false);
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
    @DisplayName("Compensation: catalog fails before reserve -> 503, no order, no release call")
    void catalogFailsBeforeReserve() {
        reserveStatus.set(500);
        ResponseEntity<JsonNode> response = postOrder();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody().at("/error/code").asText()).isEqualTo("UPSTREAM_UNAVAILABLE");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM orders", Integer.class)).isZero();
        assertThat(releaseCalls.get()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT state FROM order_sagas", String.class)).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("Compensation: persistence fails after reserve -> 500, stock released exactly once")
    void persistenceFailsAfterReserveReleasesOnce() {
        badLine.set(true);
        ResponseEntity<JsonNode> response = postOrder();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM orders", Integer.class)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM order_items", Integer.class)).isZero();
        assertThat(releaseCalls.get()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT state FROM order_sagas", String.class)).isEqualTo("COMPENSATED");
    }

    @Test
    @DisplayName("Recovery job releases a reservation without an order exactly once")
    void recoveryJobReleasesOrphanReservation() {
        UUID orphanId = UUID.randomUUID();
        Instant stale = Instant.now().minusSeconds(600);
        OrderSaga saga = new OrderSaga();
        saga.setId(UUID.randomUUID());
        saga.setOrderId(orphanId);
        saga.setState("RESERVING");
        saga.setIdempotencyKey("order:" + orphanId);
        saga.setAttempts(1);
        saga.setCreatedAt(stale);
        saga.setUpdatedAt(stale);
        sagas.save(saga);
        jdbcTemplate.update(
                "UPDATE order_sagas SET updated_at = ? WHERE order_id = ?",
                java.sql.Timestamp.from(stale), orphanId);

        int reconciled = recoveryJob.reconcileOrphanedReservations();
        assertThat(reconciled).isEqualTo(1);
        assertThat(releaseCalls.get()).isEqualTo(1);
        assertThat(sagas.findByOrderId(orphanId).orElseThrow().getState()).isEqualTo("COMPENSATED");
    }

    @Test
    @DisplayName("Recovery job marks a stale saga complete when its order exists")
    void recoveryJobCompletesSagaWhenOrderExists() {
        postOrder();
        jdbcTemplate.update("UPDATE order_sagas SET state = 'RESERVING'");
        Instant stale = Instant.now().minusSeconds(600);
        jdbcTemplate.update("UPDATE order_sagas SET updated_at = ?", java.sql.Timestamp.from(stale));

        int reconciled = recoveryJob.reconcileOrphanedReservations();
        assertThat(reconciled).isEqualTo(1);
        assertThat(releaseCalls.get()).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT state FROM order_sagas", String.class))
                .isEqualTo("COMPLETED");
    }

    private ResponseEntity<JsonNode> postOrder() {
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
