package dev.khmercraft.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.EventJson;
import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.order.domain.OrderStatus;
import dev.khmercraft.order.domain.PaymentStatus;
import dev.khmercraft.order.repo.OrderRepository;
import dev.khmercraft.security.ServiceTokens;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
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

class OrderLifecycleIT extends AbstractIntegrationTest {

    private static final UUID BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000101");
    private static final UUID OTHER_BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000102");
    private static final UUID SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000401");
    private static final UUID OTHER_SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000402");
    private static final UUID IDLE_SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000403");
    private static final UUID ADMIN = UUID.fromString("018f0000-0000-7000-8000-000000000999");
    private static final UUID PRODUCT_A = UUID.fromString("018f0000-0000-7000-8000-000000000201");
    private static final UUID PRODUCT_B = UUID.fromString("018f0000-0000-7000-8000-000000000202");
    private static final UUID STORE_A = UUID.fromString("018f0000-0000-7000-8000-000000000301");
    private static final UUID STORE_B = UUID.fromString("018f0000-0000-7000-8000-000000000302");

    private static HttpServer upstream;
    private static final AtomicInteger releaseCalls = new AtomicInteger();
    private static final AtomicReference<BigDecimal> priceA = new AtomicReference<>(new BigDecimal("20.00"));

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private OrderRepository orders;

    @Autowired
    private dev.khmercraft.order.event.PaymentEventConsumer paymentEvents;

    @BeforeAll
    static void startMockUpstreams() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress(0), 0);
        upstream.createContext("/internal/stock/reserve", exchange -> respond(exchange, 200, """
                {"lines":[
                  {"productId":"%s","name":"Silk Krama","price":%s,"quantity":1,"subtotal":%s,
                   "sellerId":"%s","sellerUserId":"%s","sellerName":"Angkor Silk","storeName":"Angkor Silk Studio"},
                  {"productId":"%s","name":"Clay Bowl","price":15.00,"quantity":2,"subtotal":30.00,
                   "sellerId":"%s","sellerUserId":"%s","sellerName":"Kampot Clay","storeName":"Kampot Clay Studio"}
                ]}
                """.formatted(PRODUCT_A, priceA.get(), priceA.get(), STORE_A, SELLER,
                PRODUCT_B, STORE_B, OTHER_SELLER)));
        upstream.createContext("/internal/stock/release", exchange -> {
            releaseCalls.incrementAndGet();
            respond(exchange, 200, "{\"released\":true}");
        });
        upstream.createContext("/internal/stores/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String id = path.substring(path.lastIndexOf('/') + 1);
            UUID storeId;
            try {
                storeId = UUID.fromString(id);
            } catch (IllegalArgumentException invalid) {
                respond(exchange, 404, "{\"error\":{\"code\":\"STORE_NOT_FOUND\",\"message\":\"Store not found\"}}");
                return;
            }
            UUID owner;
            if (STORE_A.equals(storeId)) {
                owner = SELLER;
            } else if (STORE_B.equals(storeId)) {
                owner = OTHER_SELLER;
            } else {
                respond(exchange, 404, "{\"error\":{\"code\":\"STORE_NOT_FOUND\",\"message\":\"Store not found\"}}");
                return;
            }
            respond(exchange, 200, """
                    {"id":"%s","name":"Store","slug":"store-%s","ownerId":"%s"}
                    """.formatted(storeId, storeId.toString().substring(0, 8), owner));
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
        registry.add("khmercraft.order.store-uri", () -> baseUrl);
    }

    @BeforeEach
    void resetState() {
        releaseCalls.set(0);
        priceA.set(new BigDecimal("20.00"));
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
    @DisplayName("ORD-7 seller confirms: CONFIRMED and a history row appended")
    void ord7SellerConfirmAppendsHistory() {
        UUID orderId = createSampleOrderId();
        ResponseEntity<JsonNode> confirmed = call(
                HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "CONFIRMED", "note", "Packed"), SELLER, TestUserRole.SELLER);

        assertThat(confirmed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(confirmed.getBody().path("orderStatus").asText()).isEqualTo("CONFIRMED");
        assertThat(confirmed.getBody().path("statusHistory")).hasSize(2);
        assertThat(confirmed.getBody().at("/statusHistory/1/status").asText()).isEqualTo("CONFIRMED");
        assertThat(confirmed.getBody().at("/statusHistory/1/by").asText()).isEqualTo("SELLER");
        Integer historyRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM order_status_history WHERE order_id = ?", Integer.class, orderId);
        assertThat(historyRows).isEqualTo(2);
        Integer changedEvents = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE event_type = 'order.status.changed.v1'", Integer.class);
        assertThat(changedEvents).isEqualTo(1);
    }

    @Test
    @DisplayName("ORD-8 buyer cannot cancel after CONFIRMED -> 409 ILLEGAL_TRANSITION")
    void ord8BuyerCannotCancelAfterConfirm() {
        UUID orderId = createSampleOrderId();
        assertThat(call(HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "CONFIRMED"), SELLER, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        ResponseEntity<JsonNode> cancel = call(
                HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "CANCELLED"), BUYER, TestUserRole.BUYER);
        assertThat(cancel.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(cancel.getBody().at("/error/code").asText()).isEqualTo("ILLEGAL_TRANSITION");
        assertThat(releaseCalls.get()).isZero();
    }

    @Test
    @DisplayName("ORD-9 cancel from PENDING restores stock once")
    void ord9CancelFromPendingRestoresStockOnce() {
        UUID orderId = createSampleOrderId();
        ResponseEntity<JsonNode> cancelled = call(
                HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "CANCELLED", "note", "Changed mind"), BUYER, TestUserRole.BUYER);

        assertThat(cancelled.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cancelled.getBody().path("orderStatus").asText()).isEqualTo("CANCELLED");
        assertThat(releaseCalls.get()).isEqualTo(1);
        Integer cancelledOutbox = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE event_type = 'order.cancelled.v1'", Integer.class);
        assertThat(cancelledOutbox).isEqualTo(1);
    }

    @Test
    @DisplayName("ORD-10 cancel twice: second call is 409 and stock is not double-restored")
    void ord10DoubleCancelDoesNotDoubleRestore() {
        UUID orderId = createSampleOrderId();
        assertThat(call(HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "CANCELLED"), BUYER, TestUserRole.BUYER).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(releaseCalls.get()).isEqualTo(1);

        ResponseEntity<JsonNode> second = call(
                HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "CANCELLED"), BUYER, TestUserRole.BUYER);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(second.getBody().at("/error/code").asText()).isEqualTo("ALREADY_IN_STATUS");
        assertThat(releaseCalls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("ORD-11 other buyer reads or mutates the order -> 404")
    void ord11OtherBuyerGets404() {
        UUID orderId = createSampleOrderId();
        String orderNumber = orders.findById(orderId).orElseThrow().getOrderNumber();

        assertThat(call(HttpMethod.GET, "/api/orders/" + orderId, null, OTHER_BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/orders/" + orderNumber, null, OTHER_BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        ResponseEntity<JsonNode> patch = call(HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "CANCELLED"), OTHER_BUYER, TestUserRole.BUYER);
        assertThat(patch.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(patch.getBody().at("/error/code").asText()).isEqualTo("ORDER_NOT_FOUND");

        assertThat(call(HttpMethod.GET, "/api/orders/" + orderId, null, IDLE_SELLER, TestUserRole.SELLER)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/orders/" + orderId, null, OTHER_BUYER, TestUserRole.BUYER)
                .getStatusCode()).isNotEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("ORD-12 seller with one line in the order reads it -> 200 with only that line")
    void ord12SellerWithOneLineReadsOrder() {
        UUID orderId = createSampleOrderId();
        ResponseEntity<JsonNode> response = call(
                HttpMethod.GET, "/api/orders/" + orderId, null, SELLER, TestUserRole.SELLER);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().path("myItems")).hasSize(1);
        assertThat(response.getBody().at("/myItems/0/productId").asText()).isEqualTo(PRODUCT_A.toString());
        assertThat(response.getBody().path("myTotal").decimalValue()).isEqualByComparingTo("20.00");
        assertThat(response.getBody().path("items")).hasSize(2);
    }

    @Test
    @DisplayName("ORD-14 page 2 of buyer orders returns the correct slice, newest first")
    void ord14PageTwoNewestFirst() {
        UUID first = createSampleOrderId();
        UUID second = createSampleOrderId();
        UUID third = createSampleOrderId();
        jdbcTemplate.update("UPDATE orders SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.parse("2026-12-01T10:00:00Z")), first);
        jdbcTemplate.update("UPDATE orders SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.parse("2026-12-02T10:00:00Z")), second);
        jdbcTemplate.update("UPDATE orders SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.parse("2026-12-03T10:00:00Z")), third);

        ResponseEntity<JsonNode> pageOne = call(
                HttpMethod.GET, "/api/orders/my-orders?page=1&limit=2", null, BUYER, TestUserRole.BUYER);
        assertThat(pageOne.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pageOne.getBody().path("total").asInt()).isEqualTo(3);
        assertThat(pageOne.getBody().path("totalPages").asInt()).isEqualTo(2);
        assertThat(pageOne.getBody().path("orders")).hasSize(2);
        assertThat(pageOne.getBody().at("/orders/0/id").asText()).isEqualTo(third.toString());
        assertThat(pageOne.getBody().at("/orders/1/id").asText()).isEqualTo(second.toString());

        ResponseEntity<JsonNode> pageTwo = call(
                HttpMethod.GET, "/api/orders/my-orders?page=2&limit=2", null, BUYER, TestUserRole.BUYER);
        assertThat(pageTwo.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pageTwo.getBody().path("orders")).hasSize(1);
        assertThat(pageTwo.getBody().at("/orders/0/id").asText()).isEqualTo(first.toString());
    }

    @Test
    @DisplayName("GET /api/orders/my-orders validates paging and isolates buyers (Q-04 filter)")
    void myOrdersValidationIsolationAndStatusFilter() {
        createSampleOrderId();
        createSampleOrderId();
        UUID cancelled = createSampleOrderId();
        assertThat(call(HttpMethod.PATCH, "/api/orders/" + cancelled + "/status",
                Map.of("status", "CANCELLED"), BUYER, TestUserRole.BUYER).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        assertThat(call(HttpMethod.GET, "/api/orders/my-orders?page=0", null, BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/orders/my-orders?limit=51", null, BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/orders/my-orders?status=UNKNOWN", null, BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<JsonNode> filtered = call(
                HttpMethod.GET, "/api/orders/my-orders?status=CANCELLED", null, BUYER, TestUserRole.BUYER);
        assertThat(filtered.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(filtered.getBody().path("total").asInt()).isEqualTo(1);
        assertThat(filtered.getBody().at("/orders/0/id").asText()).isEqualTo(cancelled.toString());

        ResponseEntity<JsonNode> otherBuyer = call(
                HttpMethod.GET, "/api/orders/my-orders", null, OTHER_BUYER, TestUserRole.BUYER);
        assertThat(otherBuyer.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(otherBuyer.getBody().path("total").asInt()).isZero();
        assertThat(otherBuyer.getBody().path("orders")).isEmpty();
    }

    @Test
    @DisplayName("GET /api/orders/seller lists the seller lines, validates paging and forbids buyers")
    void sellerOrderListSuccessValidationAndForbidden() {
        createSampleOrderId();
        ResponseEntity<JsonNode> list = call(
                HttpMethod.GET, "/api/orders/seller", null, SELLER, TestUserRole.SELLER);
        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(list.getBody().path("orders")).hasSize(1);
        assertThat(list.getBody().at("/orders/0/myItems")).hasSize(1);
        assertThat(list.getBody().at("/orders/0/myTotal").decimalValue()).isEqualByComparingTo("20.00");
        assertThat(list.getBody().at("/orders/0/availableActions").toString()).contains("CONFIRMED", "CANCELLED");

        assertThat(call(HttpMethod.GET, "/api/orders/seller?page=0", null, SELLER, TestUserRole.SELLER)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/orders/seller", null, BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("Lookup by order number works in GET and PATCH")
    void lookupByOrderNumberWorksInGetAndPatch() {
        UUID orderId = createSampleOrderId();
        String orderNumber = orders.findById(orderId).orElseThrow().getOrderNumber();

        ResponseEntity<JsonNode> get = call(
                HttpMethod.GET, "/api/orders/" + orderNumber, null, BUYER, TestUserRole.BUYER);
        assertThat(get.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get.getBody().path("id").asText()).isEqualTo(orderId.toString());

        ResponseEntity<JsonNode> patch = call(
                HttpMethod.PATCH, "/api/orders/" + orderNumber + "/status",
                Map.of("status", "CONFIRMED"), SELLER, TestUserRole.SELLER);
        assertThat(patch.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(patch.getBody().path("orderStatus").asText()).isEqualTo("CONFIRMED");

        assertThat(call(HttpMethod.GET, "/api/orders/KC-000000-NOPE00", null, BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("PATCH /api/orders/{id}/status validates the body and requires the right actor")
    void transitionValidationAndIllegalCase() {
        UUID orderId = createSampleOrderId();
        ResponseEntity<JsonNode> missingStatus = call(
                HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("note", "no status"), SELLER, TestUserRole.SELLER);
        assertThat(missingStatus.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(missingStatus.getBody().at("/error/code").asText()).isEqualTo("VALIDATION_ERROR");

        ResponseEntity<JsonNode> unknownField = call(
                HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "CONFIRMED", "totalAmount", 1), SELLER, TestUserRole.SELLER);
        assertThat(unknownField.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<JsonNode> badEnum = call(
                HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "LOST"), SELLER, TestUserRole.SELLER);
        assertThat(badEnum.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<JsonNode> buyerConfirm = call(
                HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "CONFIRMED"), BUYER, TestUserRole.BUYER);
        assertThat(buyerConfirm.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(buyerConfirm.getBody().at("/error/code").asText()).isEqualTo("ILLEGAL_TRANSITION");
    }

    @Test
    @DisplayName("BR-06 price snapshot stays unchanged after the catalog price changes")
    void priceSnapshotUnchangedAfterProductEdit() {
        UUID orderId = createSampleOrderId();
        priceA.set(new BigDecimal("99.99"));

        ResponseEntity<JsonNode> fetched = call(
                HttpMethod.GET, "/api/orders/" + orderId, null, BUYER, TestUserRole.BUYER);
        assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fetched.getBody().at("/items/0/price").decimalValue()).isEqualByComparingTo("20.00");
        assertThat(fetched.getBody().at("/items/0/subtotal").decimalValue()).isEqualByComparingTo("20.00");
        assertThat(fetched.getBody().path("subtotal").decimalValue()).isEqualByComparingTo("50.00");
    }

    @Test
    @DisplayName("GET /api/admin/orders supports status, storeId, buyerId, from, to and paging")
    void adminOrdersAllFilters() {
        UUID orderId = createSampleOrderId();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        String query = "/api/admin/orders?status=PENDING&storeId=" + STORE_A + "&buyerId=" + BUYER
                + "&from=" + today.minusDays(1) + "&to=" + today.plusDays(1) + "&page=1&limit=20";
        ResponseEntity<JsonNode> response = call(HttpMethod.GET, query, null, ADMIN, TestUserRole.ADMIN);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().path("total").asInt()).isEqualTo(1);
        assertThat(response.getBody().at("/orders/0/id").asText()).isEqualTo(orderId.toString());

        assertThat(call(HttpMethod.GET, "/api/admin/orders?storeId=" + STORE_B, null, ADMIN, TestUserRole.ADMIN)
                .getBody().path("total").asInt()).isEqualTo(1);
        assertThat(call(HttpMethod.GET, "/api/admin/orders?buyerId=" + OTHER_BUYER, null, ADMIN, TestUserRole.ADMIN)
                .getBody().path("total").asInt()).isZero();
        assertThat(call(HttpMethod.GET, "/api/admin/orders?status=DELIVERED", null, ADMIN, TestUserRole.ADMIN)
                .getBody().path("total").asInt()).isZero();
    }

    @Test
    @DisplayName("GET /api/admin/orders validates filters and is ADMIN only")
    void adminOrdersValidationAndForbidden() {
        assertThat(call(HttpMethod.GET, "/api/admin/orders", null, BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, "/api/admin/orders", null, SELLER, TestUserRole.SELLER)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, "/api/admin/orders?page=0", null, ADMIN, TestUserRole.ADMIN)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/admin/orders?status=NOPE", null, ADMIN, TestUserRole.ADMIN)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/admin/orders?from=not-a-date", null, ADMIN, TestUserRole.ADMIN)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/admin/orders?from=2026-12-10&to=2026-12-01", null,
                ADMIN, TestUserRole.ADMIN).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    @DisplayName("GET /api/sellers/my-stores/{storeId}/orders returns only that store's lines")
    void storeOrdersScopedToStore() {
        createSampleOrderId();
        ResponseEntity<JsonNode> storeA = call(
                HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/orders?status=PENDING&dateRange=7d",
                null, SELLER, TestUserRole.SELLER);
        assertThat(storeA.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(storeA.getBody().path("total").asInt()).isEqualTo(1);
        assertThat(storeA.getBody().at("/orders/0/myItems")).hasSize(1);
        assertThat(storeA.getBody().at("/orders/0/myItems/0/productId").asText()).isEqualTo(PRODUCT_A.toString());
        assertThat(storeA.getBody().at("/orders/0/myTotal").decimalValue()).isEqualByComparingTo("20.00");

        ResponseEntity<JsonNode> storeB = call(
                HttpMethod.GET, "/api/sellers/my-stores/" + STORE_B + "/orders?search=Sokha",
                null, OTHER_SELLER, TestUserRole.SELLER);
        assertThat(storeB.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(storeB.getBody().path("total").asInt()).isEqualTo(1);
        assertThat(storeB.getBody().at("/orders/0/myItems/0/productId").asText()).isEqualTo(PRODUCT_B.toString());
        assertThat(storeB.getBody().at("/orders/0/myTotal").decimalValue()).isEqualByComparingTo("30.00");

        ResponseEntity<JsonNode> noMatch = call(
                HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/orders?search=zzzz",
                null, SELLER, TestUserRole.SELLER);
        assertThat(noMatch.getBody().path("total").asInt()).isZero();
    }

    @Test
    @DisplayName("Seller store orders validate query params, return 404 for other owners and 403 for buyers")
    void storeOrdersValidationCrossTenantAndForbidden() {
        createSampleOrderId();
        assertThat(call(HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/orders?page=0",
                null, SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/orders?dateRange=bad",
                null, SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/orders?status=NOPE",
                null, SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/sellers/my-stores/not-a-uuid/orders",
                null, SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<JsonNode> foreign = call(
                HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/orders",
                null, OTHER_SELLER, TestUserRole.SELLER);
        assertThat(foreign.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/orders",
                null, BUYER, TestUserRole.BUYER).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("Store customer list returns per-store aggregates and supports search")
    void storeCustomersAggregatePerStore() {
        createSampleOrderId();
        ResponseEntity<JsonNode> storeA = call(
                HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/customers",
                null, SELLER, TestUserRole.SELLER);
        assertThat(storeA.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(storeA.getBody().path("customers")).hasSize(1);
        assertThat(storeA.getBody().at("/customers/0/buyerId").asText()).isEqualTo(BUYER.toString());
        assertThat(storeA.getBody().at("/customers/0/totalSpent").decimalValue()).isEqualByComparingTo("20.00");

        ResponseEntity<JsonNode> storeB = call(
                HttpMethod.GET, "/api/sellers/my-stores/" + STORE_B + "/customers",
                null, OTHER_SELLER, TestUserRole.SELLER);
        assertThat(storeB.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(storeB.getBody().at("/customers/0/totalSpent").decimalValue()).isEqualByComparingTo("30.00");

        ResponseEntity<JsonNode> searchHit = call(
                HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/customers?search=Sokha",
                null, SELLER, TestUserRole.SELLER);
        assertThat(searchHit.getBody().path("total").asInt()).isEqualTo(1);
        ResponseEntity<JsonNode> searchMiss = call(
                HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/customers?search=zzzz",
                null, SELLER, TestUserRole.SELLER);
        assertThat(searchMiss.getBody().path("total").asInt()).isZero();
    }

    @Test
    @DisplayName("Store customer detail returns that store's orders only")
    void storeCustomerDetailScopedToStore() {
        createSampleOrderId();
        ResponseEntity<JsonNode> response = call(
                HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/customers/" + BUYER,
                null, SELLER, TestUserRole.SELLER);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().at("/customer/totalSpent").decimalValue()).isEqualByComparingTo("20.00");
        assertThat(response.getBody().path("orders")).hasSize(1);
        assertThat(response.getBody().at("/orders/0/myTotal").decimalValue()).isEqualByComparingTo("20.00");
    }

    @Test
    @DisplayName("Store customer endpoints validate, return 404 for foreign stores and 403 for buyers")
    void storeCustomersValidationCrossTenantAndForbidden() {
        createSampleOrderId();
        assertThat(call(HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/customers?page=0",
                null, SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/customers/not-a-uuid",
                null, SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/customers/" + UUID.randomUUID(),
                null, SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(call(HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/customers",
                null, OTHER_SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/customers/" + BUYER,
                null, OTHER_SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/customers",
                null, BUYER, TestUserRole.BUYER).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, "/api/sellers/my-stores/" + STORE_A + "/customers/" + BUYER,
                null, BUYER, TestUserRole.BUYER).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("v1 aliases return success with money envelopes for every corrected path")
    void v1AliasesReturnMoneyEnvelope() {
        UUID orderId = createSampleOrderId();
        String orderNumber = orders.findById(orderId).orElseThrow().getOrderNumber();

        ResponseEntity<JsonNode> myOrders = call(
                HttpMethod.GET, "/api/v1/orders/my-orders", null, BUYER, TestUserRole.BUYER);
        assertThat(myOrders.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(myOrders.getBody().at("/orders/0/totalAmount/currency").asText()).isEqualTo("USD");
        assertThat(call(HttpMethod.GET, "/api/v1/orders/seller", null, SELLER, TestUserRole.SELLER)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/orders/" + orderId, null, BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/orders/" + orderNumber, null, BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/orders/" + orderId, null, OTHER_BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/sellers/my-stores/" + STORE_A + "/orders",
                null, SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/sellers/my-stores/" + STORE_A + "/orders",
                null, OTHER_SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/sellers/my-stores/" + STORE_A + "/customers",
                null, SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/sellers/my-stores/" + STORE_A + "/customers/" + BUYER,
                null, SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<JsonNode> admin = call(
                HttpMethod.GET, "/api/v1/admin/orders", null, ADMIN, TestUserRole.ADMIN);
        assertThat(admin.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(admin.getBody().at("/orders/0/totalAmount/amount").asText()).isEqualTo("50.00");
        assertThat(call(HttpMethod.GET, "/api/v1/admin/orders", null, BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<JsonNode> patch = call(
                HttpMethod.PATCH, "/api/v1/orders/" + orderNumber + "/status",
                Map.of("status", "CONFIRMED"), SELLER, TestUserRole.SELLER);
        assertThat(patch.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(patch.getBody().at("/totalAmount/currency").asText()).isEqualTo("USD");
    }

    @Test
    @DisplayName("v1 aliases validate paging and the status body")
    void v1AliasesValidation() {
        createSampleOrderId();
        List<String> listPaths = List.of(
                "/api/v1/orders/my-orders?page=0",
                "/api/v1/orders/seller?page=0",
                "/api/v1/sellers/my-stores/" + STORE_A + "/orders?page=0",
                "/api/v1/sellers/my-stores/" + STORE_A + "/customers?page=0",
                "/api/v1/admin/orders?page=0");
        TestUserRole[] roles = {
            TestUserRole.BUYER, TestUserRole.SELLER, TestUserRole.SELLER, TestUserRole.SELLER, TestUserRole.ADMIN,
        };
        UUID[] callers = {BUYER, SELLER, SELLER, SELLER, ADMIN};
        for (int i = 0; i < listPaths.size(); i++) {
            assertThat(call(HttpMethod.GET, listPaths.get(i), null, callers[i], roles[i]).getStatusCode())
                    .as(listPaths.get(i))
                    .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        }
        assertThat(call(HttpMethod.PATCH, "/api/v1/orders/" + UUID.randomUUID() + "/status",
                Map.of("status", "CONFIRMED"), SELLER, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PATCH, "/api/v1/orders/" + UUID.randomUUID() + "/status",
                Map.of("note", "x"), SELLER, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    @DisplayName("Invented order paths and their v1 aliases are removed")
    void inventedPathsAreRemoved() {
        createSampleOrderId();
        assertThat(call(HttpMethod.GET, "/api/orders/admin", null, ADMIN, TestUserRole.ADMIN)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/orders/seller/customers", null, SELLER, TestUserRole.SELLER)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/orders/admin", null, ADMIN, TestUserRole.ADMIN)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/orders/seller/customers", null, SELLER, TestUserRole.SELLER)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("Internal GET /internal/orders/{id} success and validation")
    void internalGetOrderSuccessAndValidation() {
        UUID orderId = createSampleOrderId();
        ResponseEntity<JsonNode> found = callInternal(HttpMethod.GET, "/internal/orders/" + orderId, null);
        assertThat(found.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(found.getBody().path("id").asText()).isEqualTo(orderId.toString());
        JsonNode line = found.getBody().path("lines").get(0);
        assertThat(found.getBody().path("lines")).hasSameSizeAs(found.getBody().path("items"));
        assertThat(line.path("lineId").asText()).as("the order line id, for analytics").isNotBlank();
        assertThat(line.path("productId").asText()).isEqualTo(found.getBody().path("items").get(0).path("productId").asText());
        assertThat(line.path("quantity").asInt()).isPositive();

        assertThat(callInternal(HttpMethod.GET, "/internal/orders/not-a-uuid", null).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(callInternal(HttpMethod.GET, "/internal/orders/" + UUID.randomUUID(), null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("BUG-040: delivering a COD order makes it PAID; the internal view carries settlement fields")
    void deliveringCodOrderMarksItPaidAndInternalViewCarriesSettlementFields() {
        UUID orderId = createSampleOrderId();
        JsonNode before = callInternal(HttpMethod.GET, "/internal/orders/" + orderId, null).getBody();
        assertThat(before.path("paymentMethod").asText()).isEqualTo("COD");
        assertThat(before.path("paymentStatus").asText()).isEqualTo("PENDING");
        assertThat(before.path("channel").asText()).isEqualTo("MARKETPLACE");
        assertThat(before.path("voided").asBoolean()).isFalse();
        assertThat(before.path("refundStatus").asText()).isEqualTo("NONE");

        for (String status : List.of("CONFIRMED", "SHIPPED", "DELIVERED")) {
            assertThat(call(HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                    Map.of("status", status), SELLER, TestUserRole.SELLER).getStatusCode())
                    .isEqualTo(HttpStatus.OK);
        }

        JsonNode after = callInternal(HttpMethod.GET, "/internal/orders/" + orderId, null).getBody();
        assertThat(after.path("orderStatus").asText()).isEqualTo("DELIVERED");
        assertThat(after.path("paymentStatus").asText()).isEqualTo("PAID");
        assertThat(after.path("items").get(0).path("sellerUserId").asText()).isNotBlank();
    }

    @Test
    @DisplayName("Internal POST mark-paid success, validation and cancelled-order conflict")
    void internalMarkPaidSuccessAndValidation() {
        UUID orderId = createSampleOrderId();
        ResponseEntity<JsonNode> paid = callInternal(
                HttpMethod.POST, "/internal/orders/" + orderId + "/mark-paid",
                Map.of("paymentTranId", "tran-internal"));
        assertThat(paid.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(paid.getBody().path("paymentStatus").asText()).isEqualTo("PAID");
        assertThat(paid.getBody().path("hasPaymentTranId").asBoolean()).isTrue();

        assertThat(callInternal(HttpMethod.POST, "/internal/orders/not-a-uuid/mark-paid",
                Map.of("paymentTranId", "x")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(callInternal(HttpMethod.POST, "/internal/orders/" + orderId + "/mark-paid",
                Map.of("unknown", "x")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        UUID cancelled = createSampleOrderId();
        call(HttpMethod.PATCH, "/api/orders/" + cancelled + "/status",
                Map.of("status", "CANCELLED"), BUYER, TestUserRole.BUYER);
        ResponseEntity<JsonNode> conflict = callInternal(
                HttpMethod.POST, "/internal/orders/" + cancelled + "/mark-paid",
                Map.of("paymentTranId", "tran-2"));
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflict.getBody().at("/error/code").asText()).isEqualTo("ORDER_NOT_PAYABLE");
    }

    @Test
    @DisplayName("Internal POST refund success and validation")
    void internalRefundSuccessAndValidation() {
        UUID orderId = createSampleOrderId();
        callInternal(HttpMethod.POST, "/internal/orders/" + orderId + "/mark-paid", Map.of("paymentTranId", "tran-1"));
        ResponseEntity<JsonNode> partial = callInternal(
                HttpMethod.POST, "/internal/orders/" + orderId + "/refund", Map.of("amount", 10.00));
        assertThat(partial.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(partial.getBody().path("paymentStatus").asText()).isEqualTo("PAID");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT refunded_amount FROM orders WHERE id = ?", BigDecimal.class, orderId))
                .isEqualByComparingTo("10.00");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT refund_status FROM orders WHERE id = ?", String.class, orderId)).isEqualTo("PARTIAL");

        ResponseEntity<JsonNode> full = callInternal(
                HttpMethod.POST, "/internal/orders/" + orderId + "/refund", null);
        assertThat(full.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(full.getBody().path("paymentStatus").asText()).isEqualTo("REFUNDED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT refund_status FROM orders WHERE id = ?", String.class, orderId)).isEqualTo("FULL");

        assertThat(callInternal(HttpMethod.POST, "/internal/orders/not-a-uuid/refund", null).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(callInternal(HttpMethod.POST, "/internal/orders/" + UUID.randomUUID() + "/refund", null)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("Internal GET open-for-product success and validation")
    void internalOpenForProductSuccessAndValidation() {
        UUID orderId = createSampleOrderId();
        ResponseEntity<JsonNode> open = callInternal(
                HttpMethod.GET, "/internal/orders/open-for-product/" + PRODUCT_A, null);
        assertThat(open.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(open.getBody().path("open").asBoolean()).isTrue();
        assertThat(open.getBody().path("count").asLong()).isEqualTo(1L);

        call(HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "CANCELLED"), BUYER, TestUserRole.BUYER);
        ResponseEntity<JsonNode> closed = callInternal(
                HttpMethod.GET, "/internal/orders/open-for-product/" + PRODUCT_A, null);
        assertThat(closed.getBody().path("open").asBoolean()).isFalse();

        assertThat(callInternal(HttpMethod.GET, "/internal/orders/open-for-product/not-a-uuid", null)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    @DisplayName("payment.succeeded.v1 marks the order PAID once per event_id")
    void paymentSucceededEventIsIdempotent() throws Exception {
        UUID orderId = createSampleOrderId();
        UUID eventId = UUID.randomUUID();
        publishPaymentEvent(eventId, "payment.succeeded.v1", orderId, "tran-123", null, null);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(orders.findById(orderId).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        });
        publishPaymentEvent(eventId, "payment.succeeded.v1", orderId, "tran-123", null, null);
        Thread.sleep(500);
        Integer processed = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM processed_events WHERE event_id = ?", Integer.class, eventId);
        assertThat(processed).isEqualTo(1);
        assertThat(orders.findById(orderId).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
    }

    @Test
    @DisplayName("payment.succeeded.v1 for a promotion slide is acknowledged and changes no order (P10-T9)")
    void slidePaymentSucceededIsIgnored() {
        UUID eventId = UUID.randomUUID();
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("paymentId", UUID.randomUUID());
        data.put("slideId", UUID.randomUUID());
        data.put("amount", new BigDecimal("9.00"));
        EventEnvelope envelope = new EventEnvelope(
                eventId, "payment.succeeded.v1", "payment-service", "payment/" + UUID.randomUUID(), Instant.now(),
                null, null, 1, EventJson.toData(data));
        rabbitTemplate.send(EventTopology.EVENTS_EXCHANGE, "payment.succeeded.v1",
                MessageBuilder.withBody(EventJson.write(envelope).getBytes(StandardCharsets.UTF_8))
                        .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                        .build());
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM processed_events WHERE event_id = ?", Integer.class, eventId)).isEqualTo(1));
    }

    @Test
    @DisplayName("payment.failed.v1 cancels a PENDING order and releases stock once")
    void paymentFailedEventCancelsAndReleasesOnce() {
        UUID orderId = createSampleOrderId();
        publishPaymentEvent(UUID.randomUUID(), "payment.failed.v1", orderId, null, null, "EXPIRED");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(orders.findById(orderId).orElseThrow().getOrderStatus()).isEqualTo(OrderStatus.CANCELLED);
        });
        assertThat(releaseCalls.get()).isEqualTo(1);
        Integer cancelledOutbox = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE event_type = 'order.cancelled.v1'", Integer.class);
        assertThat(cancelledOutbox).isEqualTo(1);
    }

    @Test
    @DisplayName("payment.refunded.v1 marks a full refund")
    void paymentRefundedEventMarksRefunded() {
        UUID orderId = createSampleOrderId();
        publishPaymentEvent(UUID.randomUUID(), "payment.succeeded.v1", orderId, "tran-123", null, null);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(orders.findById(orderId).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        });
        publishPaymentEvent(UUID.randomUUID(), "payment.refunded.v1", orderId, null, new BigDecimal("50.00"), null);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(orders.findById(orderId).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.REFUNDED);
        });
    }

    @Test
    @DisplayName("BUG-041: partial refunds add up; together they reach a full refund; a redelivery adds nothing")
    void partialRefundsAccumulate() {
        UUID orderId = createSampleOrderId();
        BigDecimal total = jdbcTemplate.queryForObject("SELECT total_amount FROM orders WHERE id = ?", BigDecimal.class,
                orderId);
        publishPaymentEvent(UUID.randomUUID(), "payment.succeeded.v1", orderId, "tran-acc", null, null);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(orders.findById(orderId).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.PAID));

        UUID first = UUID.randomUUID();
        publishPaymentEvent(first, "payment.refunded.v1", orderId, null, new BigDecimal("10.00"), null);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(refunded(orderId)).isEqualByComparingTo("10.00"));
        publishPaymentEvent(UUID.randomUUID(), "payment.refunded.v1", orderId, null, new BigDecimal("20.00"), null);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(refunded(orderId)).isEqualByComparingTo("30.00"));
        assertThat(jdbcTemplate.queryForObject("SELECT refund_status FROM orders WHERE id = ?", String.class, orderId))
                .isEqualTo("PARTIAL");
        assertThat(orders.findById(orderId).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.PAID);

        paymentEvents.consume(paymentMessage(first, "payment.refunded.v1", orderId, null, new BigDecimal("10.00"), null));
        assertThat(refunded(orderId)).as("a redelivered refund adds nothing").isEqualByComparingTo("30.00");

        BigDecimal rest = total.subtract(new BigDecimal("30.00"));
        publishPaymentEvent(UUID.randomUUID(), "payment.refunded.v1", orderId, null, rest, null);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(orders.findById(orderId).orElseThrow().getPaymentStatus()).isEqualTo(PaymentStatus.REFUNDED));
        assertThat(refunded(orderId)).isEqualByComparingTo(total);
        assertThat(jdbcTemplate.queryForObject("SELECT refund_status FROM orders WHERE id = ?", String.class, orderId))
                .isEqualTo("FULL");

        callInternal(HttpMethod.POST, "/internal/orders/" + orderId + "/refund", Map.of("amount", 5.00));
        assertThat(refunded(orderId)).as("never more than the order total").isEqualByComparingTo(total);
    }

    private BigDecimal refunded(UUID orderId) {
        return jdbcTemplate.queryForObject("SELECT refunded_amount FROM orders WHERE id = ?", BigDecimal.class, orderId);
    }

    @Test
    @DisplayName("Concurrent transitions: one wins and the other returns 409, no last-writer-wins")
    void concurrentTransitionsOneWinsOneConflict() throws Exception {
        UUID orderId = createSampleOrderId();
        call(HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "CONFIRMED"), SELLER, TestUserRole.SELLER);
        call(HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                Map.of("status", "SHIPPED"), SELLER, TestUserRole.SELLER);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<ResponseEntity<JsonNode>> seller = () -> {
                ready.countDown();
                go.await();
                return call(HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                        Map.of("status", "DELIVERED"), SELLER, TestUserRole.SELLER);
            };
            Callable<ResponseEntity<JsonNode>> admin = () -> {
                ready.countDown();
                go.await();
                return call(HttpMethod.PATCH, "/api/orders/" + orderId + "/status",
                        Map.of("status", "DELIVERED"), ADMIN, TestUserRole.ADMIN);
            };
            Future<ResponseEntity<JsonNode>> first = pool.submit(seller);
            Future<ResponseEntity<JsonNode>> second = pool.submit(admin);
            ready.await();
            go.countDown();

            ResponseEntity<JsonNode> r1 = first.get();
            ResponseEntity<JsonNode> r2 = second.get();
            long ok = List.of(r1, r2).stream().filter(r -> r.getStatusCode() == HttpStatus.OK).count();
            long conflict = List.of(r1, r2).stream().filter(r -> r.getStatusCode() == HttpStatus.CONFLICT).count();
            assertThat(ok).isEqualTo(1);
            assertThat(conflict).isEqualTo(1);
            assertThat(orders.findById(orderId).orElseThrow().getOrderStatus())
                    .isEqualTo(OrderStatus.DELIVERED);
            Integer deliveredRows = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM order_status_history WHERE order_id = ? AND status = 'DELIVERED'",
                    Integer.class, orderId);
            assertThat(deliveredRows).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    private UUID createSampleOrderId() {
        Map<String, Object> body = Map.of(
                "items", List.of(
                        Map.of("productId", PRODUCT_A, "quantity", 1),
                        Map.of("productId", PRODUCT_B, "quantity", 2)),
                "deliveryInfo", Map.of(
                        "fullName", "Sokha Chan",
                        "phone", "+85512345678",
                        "province", "Siem Reap",
                        "city", "Siem Reap",
                        "address", "Wat Bo village, house 12"),
                "paymentMethod", "COD");
        ResponseEntity<JsonNode> created = call(HttpMethod.POST, "/api/orders", body, BUYER, TestUserRole.BUYER);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return UUID.fromString(created.getBody().path("id").asText());
    }

    private void publishPaymentEvent(
            UUID eventId, String type, UUID orderId, String tranId, BigDecimal amount, String reason) {
        rabbitTemplate.send(EventTopology.EVENTS_EXCHANGE, type, paymentMessage(eventId, type, orderId, tranId, amount, reason));
    }

    private static Message paymentMessage(
            UUID eventId, String type, UUID orderId, String tranId, BigDecimal amount, String reason) {
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("orderId", orderId);
        if (tranId != null) {
            data.put("tranId", tranId);
        }
        if (amount != null) {
            data.put("amount", amount);
        }
        if (reason != null) {
            data.put("reason", reason);
        }
        EventEnvelope envelope = new EventEnvelope(
                eventId, type, "payment-service", "order/" + orderId, Instant.now(), null, null, 1,
                EventJson.toData(data));
        return MessageBuilder.withBody(EventJson.write(envelope).getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .build();
    }

    private ResponseEntity<JsonNode> call(
            HttpMethod method, String path, Object body, UUID userId, TestUserRole role) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(userId, role, 1)));
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> callInternal(HttpMethod method, String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(ServiceTokens.HEADER,
                new ServiceTokens("catalog-service", SERVICE_TOKEN_SECRET, Clock.systemUTC()).mint("order-service"));
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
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
