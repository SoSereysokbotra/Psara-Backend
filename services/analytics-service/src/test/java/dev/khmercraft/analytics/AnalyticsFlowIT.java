package dev.khmercraft.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.analytics.consumer.DomainEventConsumer;
import dev.khmercraft.analytics.service.AnalyticsIntake;
import dev.khmercraft.analytics.service.OrderFactsWorker;
import dev.khmercraft.analytics.service.ReportWorker;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.EventJson;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.contract.EventContract;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;

/**
 * P12 analytics-service end to end, with order-service and store-service stubbed: order events become one fact per
 * line, read outside the consumer transaction (ANA-1, A-6), replays add nothing (ANA-2), refunds update facts and
 * rollups (ANA-3), a seller sees only their store (ANA-4), admin counts match the tables (ANA-5), and reports refuse a
 * reversed range (ANA-6).
 */
@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class AnalyticsFlowIT extends AbstractIntegrationTest {

    private static final UUID SELLER_A = UUID.fromString("018f0000-0000-7000-8000-00000000a0a1");
    private static final UUID SELLER_B = UUID.fromString("018f0000-0000-7000-8000-00000000a0b1");
    private static final UUID SELLER_NO_STORE = UUID.fromString("018f0000-0000-7000-8000-00000000a0c1");
    private static final UUID BUYER = UUID.fromString("018f0000-0000-7000-8000-00000000b001");
    private static final UUID ADMIN = UUID.fromString("018f0000-0000-7000-8000-00000000ad01");
    private static final UUID STORE_A = UUID.fromString("018f0000-0000-7000-8000-000000005a01");
    private static final UUID STORE_B = UUID.fromString("018f0000-0000-7000-8000-000000005b01");
    private static final UUID REMOTE_STORE = UUID.fromString("018f0000-0000-7000-8000-000000005c01");
    private static final UUID UNKNOWN_STORE = UUID.fromString("018f0000-0000-7000-8000-000000005fff");
    private static final UUID MUG = UUID.fromString("018f0000-0000-7000-8000-00000000f001");
    private static final UUID BOWL = UUID.fromString("018f0000-0000-7000-8000-00000000f002");
    private static final UUID SCARF = UUID.fromString("018f0000-0000-7000-8000-00000000f003");
    private static final UUID ORDER = UUID.fromString("018f0000-0000-7000-8000-00000000e001");
    private static final UUID DOWN_ORDER = UUID.fromString("018f0000-0000-7000-8000-00000000e0dd");
    private static final UUID UNKNOWN_ORDER = UUID.fromString("018f0000-0000-7000-8000-00000000e0ff");
    /** 10:00 on 25 December in Phnom Penh. */
    private static final Instant MORNING = Instant.parse("2026-12-25T03:00:00Z");
    private static final MutableClock CLOCK = new MutableClock();
    private static final Map<UUID, String> ORDERS = new ConcurrentHashMap<>();
    private static final AtomicInteger ORDER_CALLS = new AtomicInteger();
    private static final Map<UUID, TestUserRole> ROLES = Map.of(SELLER_A, TestUserRole.SELLER, SELLER_B, TestUserRole.SELLER,
            SELLER_NO_STORE, TestUserRole.SELLER, BUYER, TestUserRole.BUYER, ADMIN, TestUserRole.ADMIN);
    private static final List<String> TABLES = List.of("report_files", "report_jobs", "fact_sales", "daily_rollups",
            "dim_store", "dim_product", "fact_users", "analytics_order_refresh", "processed_events");
    private static HttpServer stubServer;

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        if (stubServer == null) {
            stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stubServer.setExecutor(Executors.newCachedThreadPool());
            stubServer.createContext("/internal/orders/", AnalyticsFlowIT::order);
            stubServer.createContext("/internal/stores/", AnalyticsFlowIT::store);
            stubServer.start();
        }
        String stub = "http://127.0.0.1:" + stubServer.getAddress().getPort();
        registry.add("khmercraft.analytics.order-service-uri", () -> stub);
        registry.add("khmercraft.analytics.store-service-uri", () -> stub);
        registry.add("spring.flyway.schemas", () -> "analytics");
        registry.add("spring.flyway.default-schema", () -> "analytics");
        registry.add("spring.flyway.create-schemas", () -> true);
    }

    @AfterAll
    static void stopStub() {
        if (stubServer != null) {
            stubServer.stop(0);
            stubServer = null;
        }
    }

    @TestConfiguration
    static class TestBeans {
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
    private DomainEventConsumer consumer;

    @Autowired
    private OrderFactsWorker orderFacts;

    @Autowired
    private ReportWorker reportWorker;

    private RestClient client;

    @BeforeEach
    void setUp() {
        CLOCK.set(MORNING);
        ORDERS.clear();
        ORDER_CALLS.set(0);
        TABLES.forEach(table -> jdbc.update("DELETE FROM " + table));
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .defaultStatusHandler(status -> true, (request, response) -> { })
                .build();
        storeCreated(STORE_A, SELLER_A, "Angkor Clay");
        storeCreated(STORE_B, SELLER_B, "Mekong Silk");
    }

    // ------------------------------------------------------------------ ANA-1, ANA-2, ANA-3

    @Test
    @DisplayName("ANA-1: a paid order becomes one fact per line, read from order-service after the consumer commits")
    void orderBecomesOneFactPerLine() {
        ORDERS.put(ORDER, order(ORDER, "KC-261225-AAAAAA", "CONFIRMED", "0", MORNING,
                line(1, MUG, "Clay mug", STORE_A, "12.50", 2), line(2, SCARF, "Silk scarf", STORE_B, "30.00", 1)));

        consume("order.placed.v1", orderPlaced(ORDER));

        assertThat(count("SELECT count(*) FROM fact_sales")).isZero();
        assertThat(ORDER_CALLS.get()).as("no remote call inside the consumer transaction (A-6)").isZero();
        assertThat(count("SELECT count(*) FROM analytics_order_refresh")).isEqualTo(1);

        assertThat(orderFacts.refreshDue()).isEqualTo(1);

        List<Map<String, Object>> facts = jdbc.queryForList("SELECT * FROM fact_sales ORDER BY gross");
        assertThat(facts).hasSize(2);
        assertThat(facts.get(0)).satisfies(row -> {
            assertThat(row.get("store_id")).isEqualTo(STORE_A);
            assertThat(row.get("product_id")).isEqualTo(MUG);
            assertThat(row.get("product_name")).isEqualTo("Clay mug");
            assertThat(row.get("buyer_id")).isEqualTo(BUYER);
            assertThat(row.get("channel")).isEqualTo("MARKETPLACE");
            assertThat(row.get("status")).isEqualTo("CONFIRMED");
            assertThat(row.get("quantity")).isEqualTo(2);
            assertThat((BigDecimal) row.get("gross")).isEqualByComparingTo("25.00");
            assertThat((BigDecimal) row.get("net")).isEqualByComparingTo("25.00");
            assertThat((BigDecimal) row.get("commission")).isEqualByComparingTo("0");
        });
        assertThat(jdbc.queryForMap("SELECT * FROM daily_rollups WHERE store_id = ?", STORE_A)).satisfies(row -> {
            assertThat(row.get("day").toString()).isEqualTo("2026-12-25");
            assertThat(row.get("orders")).isEqualTo(1);
            assertThat(row.get("units")).isEqualTo(2);
            assertThat((BigDecimal) row.get("gross")).isEqualByComparingTo("25.00");
        });
        assertThat(count("SELECT count(*) FROM analytics_order_refresh")).as("done").isZero();
        assertThat(orderFacts.refreshDue()).isZero();
    }

    @Test
    @DisplayName("ANA-2: a replayed event and repeated status changes add no fact row")
    void replaysAddNothing() {
        ORDERS.put(ORDER, order(ORDER, "KC-261225-AAAAAA", "CONFIRMED", "0", MORNING,
                line(1, MUG, "Clay mug", STORE_A, "12.50", 2)));
        UUID event = UUID.randomUUID();
        consumer.consume(message(event, "order.placed.v1", orderPlaced(ORDER)));
        consumer.consume(message(event, "order.placed.v1", orderPlaced(ORDER)));
        orderFacts.refreshDue();

        ORDERS.put(ORDER, order(ORDER, "KC-261225-AAAAAA", "DELIVERED", "0", MORNING,
                line(1, MUG, "Clay mug", STORE_A, "12.50", 2)));
        for (int i = 0; i < 2; i++) {
            consume("order.status.changed.v1", Map.of("orderId", ORDER.toString(), "orderNumber", "KC-261225-AAAAAA",
                    "fromStatus", "SHIPPED", "toStatus", "DELIVERED", "actor", "SELLER", "occurredAt", MORNING.toString()));
        }
        assertThat(orderFacts.refreshDue()).isEqualTo(1);

        assertThat(jdbc.queryForList("SELECT status FROM fact_sales", String.class)).containsExactly("DELIVERED");
        assertThat(jdbc.queryForObject("SELECT delivered_at FROM fact_sales", Timestamp.class).toInstant())
                .isEqualTo(MORNING.plus(Duration.ofHours(2)));
        assertThat(count("SELECT orders FROM daily_rollups")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM processed_events")).as("2 store.created, 1 placed, 2 changes").isEqualTo(5);
    }

    @Test
    @DisplayName("ANA-3: a refund is spread over the lines and the rollup is rebuilt; a cancel leaves the rollup")
    void refundUpdatesFactsAndRollups() {
        String mug = line(1, MUG, "Clay mug", STORE_A, "10.00", 1);
        String bowl = line(2, BOWL, "Rice bowl", STORE_A, "20.00", 1);
        ORDERS.put(ORDER, order(ORDER, "KC-261225-AAAAAA", "DELIVERED", "0", MORNING, mug, bowl));
        consume("order.placed.v1", orderPlaced(ORDER));
        orderFacts.refreshDue();

        ORDERS.put(ORDER, order(ORDER, "KC-261225-AAAAAA", "DELIVERED", "10.00", MORNING, mug, bowl));
        consume("payment.refunded.v1", Map.of("paymentId", UUID.randomUUID().toString(), "orderId", ORDER.toString(),
                "amount", "10.00", "refundedAt", MORNING.toString()));
        orderFacts.refreshDue();

        assertThat(jdbc.queryForList("SELECT refunded FROM fact_sales ORDER BY gross", BigDecimal.class))
                .usingElementComparator(BigDecimal::compareTo).containsExactly(new BigDecimal("3.33"), new BigDecimal("6.67"));
        assertThat(jdbc.queryForMap("SELECT * FROM daily_rollups WHERE store_id = ?", STORE_A)).satisfies(row -> {
            assertThat((BigDecimal) row.get("gross")).isEqualByComparingTo("30.00");
            assertThat((BigDecimal) row.get("refunded")).isEqualByComparingTo("10.00");
            assertThat((BigDecimal) row.get("net")).isEqualByComparingTo("20.00");
        });

        ORDERS.put(ORDER, order(ORDER, "KC-261225-AAAAAA", "CANCELLED", "10.00", MORNING, mug, bowl));
        consume("order.cancelled.v1", Map.of("orderId", ORDER.toString(), "orderNumber", "KC-261225-AAAAAA",
                "reason", "changed mind", "actor", "BUYER"));
        orderFacts.refreshDue();
        assertThat(count("SELECT count(*) FROM daily_rollups")).as("a cancelled order is not counted").isZero();
        assertThat(count("SELECT count(*) FROM fact_sales WHERE status = 'CANCELLED'")).isEqualTo(2);
    }

    @Test
    void anUnreadableOrderIsRetriedAndAnUnknownOneDropped() {
        consume("order.placed.v1", orderPlaced(DOWN_ORDER));
        consume("payment.succeeded.v1", Map.of("paymentId", UUID.randomUUID().toString(),
                "orderId", UNKNOWN_ORDER.toString(), "amount", "5", "method", "KHQR"));
        consume("payment.succeeded.v1", Map.of("paymentId", UUID.randomUUID().toString(), "amount", "5", "method", "KHQR"));

        assertThat(orderFacts.refreshDue()).isEqualTo(2);

        assertThat(jdbc.queryForMap("SELECT * FROM analytics_order_refresh")).satisfies(row -> {
            assertThat(row.get("order_id")).isEqualTo(DOWN_ORDER);
            assertThat(row.get("attempts")).isEqualTo(1);
            assertThat(((Timestamp) row.get("due_at")).toInstant()).isEqualTo(MORNING.plusSeconds(30));
            assertThat(row.get("last_error")).isNotNull();
        });
        assertThat(orderFacts.refreshDue()).as("not due yet").isZero();
        CLOCK.set(MORNING.plusSeconds(31));
        assertThat(orderFacts.refreshDue()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT due_at FROM analytics_order_refresh", Timestamp.class).toInstant())
                .as("the delay doubles").isEqualTo(MORNING.plusSeconds(31 + 60));
        assertThat(count("SELECT count(*) FROM fact_sales")).isZero();
    }

    @Test
    void posSalesAndRefundsAreFactsAtOnce() {
        consume("product.created.v1", product(MUG, STORE_A, "Clay mug", 10));
        UUID sale = UUID.randomUUID();
        consume("pos.sale.completed.v1", posSale(sale, "KC-POS-261225-0001", "POS_CASH"));
        consume("pos.refund.completed.v1", Map.of("refundId", UUID.randomUUID().toString(), "posOrderId", sale.toString(),
                "storeId", STORE_A.toString(), "amount", "50", "refundMethod", "CASH", "lines",
                List.of(Map.of("productId", MUG.toString(), "quantity", 2, "lineTotal", "50", "returnToInventory", true))));

        assertThat(jdbc.queryForMap("SELECT * FROM fact_sales")).satisfies(row -> {
            assertThat(row.get("channel")).isEqualTo("POS");
            assertThat(row.get("status")).isEqualTo("COMPLETED");
            assertThat(row.get("product_name")).isEqualTo("Clay mug");
            assertThat(row.get("buyer_id")).isNull();
            assertThat((BigDecimal) row.get("refunded")).as("capped at the line").isEqualByComparingTo("24");
            assertThat((BigDecimal) row.get("net")).isEqualByComparingTo("0");
        });
        assertThat(jdbc.queryForObject("SELECT refunded FROM daily_rollups", BigDecimal.class)).isEqualByComparingTo("24");
    }

    @Test
    void dimensionsFollowTheirEvents() {
        consume("store.updated.v1", Map.of("storeId", STORE_A.toString(), "ownerUserId", SELLER_A.toString(),
                "storeName", "Angkor Clay Studio", "slug", "angkor", "subscriptionPlan", "PRO",
                "verificationStatus", "VERIFIED"));
        consume("user.registered.v1", user(BUYER, "BUYER"));
        consume("user.suspended.v1", Map.of("userId", BUYER.toString(), "reason", "spam", "byUserId", ADMIN.toString()));
        consume("product.created.v1", product(BOWL, STORE_A, "Rice bowl", 9));
        consume("stock.decremented.v1", Map.of("productId", BOWL.toString(), "storeId", STORE_A.toString(),
                "previousStock", 9, "newStock", 4, "delta", -5));

        assertThat(jdbc.queryForMap("SELECT * FROM dim_store WHERE store_id = ?", STORE_A)).satisfies(row -> {
            assertThat(row.get("store_name")).isEqualTo("Angkor Clay Studio");
            assertThat(row.get("plan")).isEqualTo("PRO");
            assertThat(row.get("verified_at")).isNotNull();
        });
        assertThat(jdbc.queryForObject("SELECT status FROM fact_users", String.class)).isEqualTo("SUSPENDED");
        assertThat(jdbc.queryForObject("SELECT stock FROM dim_product", Integer.class)).isEqualTo(4);
    }

    // ------------------------------------------------------------------ ANA-4: seller analytics

    @Test
    @DisplayName("ANA-4: the legacy analytics show only the store's own lines, in the legacy shape")
    void legacyAnalyticsShowOnlyTheStore() {
        seedSales();

        ResponseEntity<JsonNode> response = get("/api/sellers/my-stores/" + STORE_A + "/analytics", SELLER_A);

        assertThat(response.getStatusCode()).as(String.valueOf(response.getBody())).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body.path("period").asText()).isEqualTo("30d");
        assertThat(body.path("totalSales").asText()).as("cancelled orders count, as in legacy").isEqualTo("$69.00");
        assertThat(body.path("rawTotalSales").decimalValue()).isEqualByComparingTo("69.00");
        assertThat(body.path("ordersCount").asLong()).isEqualTo(3);
        assertThat(body.path("aov").asText()).isEqualTo("$23.00");
        assertThat(body.path("completedOrders").asLong()).isEqualTo(2);
        assertThat(body.path("cancelledOrders").asLong()).isEqualTo(1);
        assertThat(body.path("channels").path("marketplace").asText()).isEqualTo("$45.00");
        assertThat(body.path("channels").path("pos").asText()).isEqualTo("$24.00");
        assertThat(body.path("uniqueCustomers").asLong()).isEqualTo(1);
        assertThat(body.path("topProducts").get(0).path("name").asText()).isEqualTo("Clay mug");
        assertThat(body.path("topProducts").get(0).path("units").asLong()).isEqualTo(4);
        assertThat(body.path("topProducts").get(0).path("revenue").decimalValue()).isEqualByComparingTo("49.00");
        assertThat(body.toString()).doesNotContain("scarf");

        JsonNode all = get("/api/sellers/my-stores/" + STORE_A + "/analytics?period=forever", SELLER_A).getBody();
        assertThat(all.path("period").asText()).isEqualTo("forever");
        assertThat(all.path("ordersCount").asLong()).as("an unknown period counts all orders").isEqualTo(4);
        JsonNode today = get("/api/sellers/my-stores/" + STORE_A + "/analytics?period=today", SELLER_A).getBody();
        assertThat(today.path("ordersCount").asLong()).isEqualTo(1);
    }

    @Test
    void anotherSellersStoreIsNotFound() {
        seedSales();
        assertRefused(get("/api/sellers/my-stores/" + STORE_A + "/analytics", SELLER_B), HttpStatus.NOT_FOUND,
                "STORE_NOT_FOUND");
        assertRefused(get("/api/v1/sellers/my-stores/" + STORE_A + "/analytics", SELLER_B), HttpStatus.NOT_FOUND,
                "STORE_NOT_FOUND");
        assertRefused(get("/api/v1/sellers/my-stores/" + UNKNOWN_STORE + "/analytics", SELLER_A), HttpStatus.NOT_FOUND,
                "STORE_NOT_FOUND");
        assertRefused(get("/api/v1/sellers/my-stores/not-a-uuid/analytics", SELLER_A), HttpStatus.NOT_FOUND,
                "STORE_NOT_FOUND");
        ResponseEntity<JsonNode> remote = get("/api/v1/sellers/my-stores/" + REMOTE_STORE + "/analytics", SELLER_A);
        assertThat(remote.getStatusCode()).as("a store analytics has not seen yet is asked of store-service")
                .isEqualTo(HttpStatus.OK);
        assertThat(remote.getBody().path("totals").path("orders").asLong()).isZero();
    }

    @Test
    void theV1AnalyticsTakeADateRange() {
        seedSales();

        JsonNode body = get("/api/v1/sellers/my-stores/" + STORE_A + "/analytics", SELLER_A).getBody();
        assertThat(body.path("from").asText()).isEqualTo("2026-11-26");
        assertThat(body.path("to").asText()).isEqualTo("2026-12-25");
        assertThat(body.path("totals").path("orders").asLong()).as("cancelled left out").isEqualTo(2);
        assertThat(body.path("totals").path("gross").path("amount").asText()).isEqualTo("49.00");
        assertThat(body.path("totals").path("gross").path("currency").asText()).isEqualTo("USD");
        assertThat(body.path("series")).hasSize(2);
        assertThat(body.path("series").get(0).path("day").asText()).isEqualTo("2026-12-20");
        assertThat(body.path("topProducts").get(0).path("revenue").path("amount").asText()).isEqualTo("49.00");

        JsonNode old = get("/api/v1/sellers/my-stores/" + STORE_A + "/analytics?from=2026-01-01&to=2026-01-31", SELLER_A)
                .getBody();
        assertThat(old.path("totals").path("orders").asLong()).isEqualTo(1);

        assertInvalid(get("/api/v1/sellers/my-stores/" + STORE_A + "/analytics?from=2026-12-25&to=2026-12-01", SELLER_A),
                "from");
        assertInvalid(get("/api/v1/sellers/my-stores/" + STORE_A + "/analytics?from=2025-01-01&to=2026-12-01", SELLER_A),
                "to");
        assertInvalid(get("/api/v1/sellers/my-stores/" + STORE_A + "/analytics?from=yesterday", SELLER_A), "from");
    }

    // ------------------------------------------------------------------ seller dashboard

    @Test
    void theDashboardReadsTheLocalModel() {
        seedSales();
        consume("product.created.v1", product(BOWL, STORE_A, "Rice bowl", 3));
        consume("product.created.v1", product(MUG, STORE_A, "Clay mug", 40));

        ResponseEntity<JsonNode> legacy = get("/api/seller/dashboard", SELLER_A);
        assertThat(legacy.getStatusCode()).as(String.valueOf(legacy.getBody())).isEqualTo(HttpStatus.OK);
        JsonNode body = legacy.getBody();
        assertThat(body.path("storeId").asText()).isEqualTo(STORE_A.toString());
        assertThat(body.path("salesToday").decimalValue()).isEqualByComparingTo("24");
        assertThat(body.path("sales30d").decimalValue()).isEqualByComparingTo("49");
        assertThat(body.path("ordersByStatus").path("CANCELLED").asLong()).isEqualTo(1);
        assertThat(body.path("ordersByStatus").path("COMPLETED").asLong()).isEqualTo(1);
        assertThat(body.path("lowStock")).singleElement().satisfies(item ->
                assertThat(item.path("name").asText()).isEqualTo("Rice bowl"));
        assertThat(body.path("recentOrders")).hasSize(4);
        assertThat(body.path("recentOrders").get(0).path("orderNumber").asText()).isEqualTo("KC-POS-261225-0001");
        assertThat(body.path("balance").isNull()).isTrue();
        assertThat(body.path("degraded").get(0).asText()).isEqualTo("balance");

        JsonNode v1 = get("/api/v1/seller/dashboard", SELLER_A).getBody();
        assertThat(v1.path("salesToday").path("amount").asText()).isEqualTo("24.00");
        assertThat(v1.path("recentOrders").get(0).path("total").path("currency").asText()).isEqualTo("USD");

        assertRefused(get("/api/seller/dashboard", SELLER_NO_STORE), HttpStatus.NOT_FOUND, "STORE_NOT_FOUND");
        assertThat(get("/api/seller/dashboard", BUYER).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void theDashboardIsCachedForThirtySeconds() {
        assertThat(get("/api/v1/seller/dashboard", SELLER_B).getBody().path("recentOrders")).isEmpty();
        seedSales();
        assertThat(get("/api/v1/seller/dashboard", SELLER_B).getBody().path("recentOrders")).as("cached").isEmpty();
        CLOCK.set(MORNING.plusSeconds(31));
        assertThat(get("/api/v1/seller/dashboard", SELLER_B).getBody().path("recentOrders")).hasSize(1);
    }

    // ------------------------------------------------------------------ ANA-5: admin overview

    @Test
    @DisplayName("ANA-5: the admin overview counts match the tables")
    void adminOverviewMatchesTheTables() {
        seedSales();
        consume("user.registered.v1", user(BUYER, "BUYER"));
        consume("user.registered.v1", user(SELLER_A, "SELLER"));
        consume("product.created.v1", product(BOWL, STORE_A, "Rice bowl", 3));

        ResponseEntity<JsonNode> response = get("/api/v1/admin/analytics", ADMIN);
        assertThat(response.getStatusCode()).as(String.valueOf(response.getBody())).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body.at("/users/total").asLong()).isEqualTo(count("SELECT count(*) FROM fact_users"));
        assertThat(body.at("/users/buyers").asLong()).isEqualTo(1);
        assertThat(body.at("/users/sellers").asLong()).isEqualTo(1);
        assertThat(body.at("/stores/total").asLong()).isEqualTo(count("SELECT count(*) FROM dim_store"));
        assertThat(body.at("/products/active").asLong()).isEqualTo(1);
        assertThat(body.at("/orders/total").asLong()).isEqualTo(count(
                "SELECT count(DISTINCT order_id) FROM fact_sales WHERE status NOT IN ('CANCELLED','VOIDED')"));
        assertThat(body.at("/orders/last30Days").asLong()).isEqualTo(3);
        assertThat(body.at("/revenue/gross/amount").asText()).isEqualTo("119.00");
        assertThat(body.at("/revenue/gross30Days/amount").asText()).isEqualTo("79.00");

        assertThat(get("/api/v1/admin/analytics", SELLER_A).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    // ------------------------------------------------------------------ ANA-6: reports

    @Test
    void aJsonReportIsAnsweredAtOnce() {
        seedSales();
        ResponseEntity<JsonNode> response = get("/api/admin/reports?type=sellers&from=2026-12-01&to=2026-12-25", ADMIN);
        assertThat(response.getStatusCode()).as(String.valueOf(response.getBody())).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body.path("type").asText()).isEqualTo("sellers");
        assertThat(body.path("columns").get(1).asText()).isEqualTo("storeName");
        assertThat(body.path("rows")).hasSize(2);
        assertThat(body.path("rows").get(0).get(1).asText()).isEqualTo("Angkor Clay");

        for (String type : List.of("sales", "products", "growth")) {
            ResponseEntity<JsonNode> each = get("/api/v1/admin/reports?type=" + type, ADMIN);
            assertThat(each.getStatusCode()).as(type + " " + each.getBody()).isEqualTo(HttpStatus.OK);
        }
        JsonNode growth = get("/api/admin/reports?type=growth&from=2026-12-24&to=2026-12-25", ADMIN).getBody();
        assertThat(growth.path("rows")).hasSize(2);
        assertThat(growth.path("rows").get(1).get(2).asLong()).as("stores created today").isEqualTo(2);
    }

    @Test
    @DisplayName("ANA-6: a report with from after to is refused with 422")
    void reportRequestsAreValidated() {
        assertInvalid(get("/api/admin/reports?type=sales&from=2026-12-25&to=2026-12-01", ADMIN), "from");
        assertInvalid(get("/api/admin/reports?type=weekly", ADMIN), "type");
        assertInvalid(get("/api/admin/reports?type=sales&format=xlsx", ADMIN), "format");
        assertInvalid(post("/api/v1/admin/reports", ADMIN, Map.of("type", "sales", "from", "2026-12-25", "to", "2026-12-01")),
                "from");
        assertThat(get("/api/admin/reports?type=sales", SELLER_A).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(client.get().uri("/api/admin/reports?type=sales").retrieve().toEntity(JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertRefused(get("/api/v1/admin/reports/" + UUID.randomUUID(), ADMIN), HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    @Test
    void aCsvExportIsAJobWithASignedDownload() {
        seedSales();
        ResponseEntity<JsonNode> accepted = get("/api/admin/reports?type=products&format=csv", ADMIN);
        assertThat(accepted.getStatusCode()).as(String.valueOf(accepted.getBody())).isEqualTo(HttpStatus.ACCEPTED);
        String jobId = accepted.getBody().path("jobId").asText();
        assertThat(get("/api/v1/admin/reports/" + jobId, ADMIN).getBody().path("status").asText()).isEqualTo("PENDING");

        assertThat(reportWorker.runPending()).isEqualTo(1);

        JsonNode job = get("/api/admin/reports/" + jobId, ADMIN).getBody();
        assertThat(job.path("status").asText()).isEqualTo("DONE");
        String link = job.path("downloadUrl").asText();
        assertThat(link).startsWith("/api/v1/admin/reports/" + jobId + "/download?expires=");

        ResponseEntity<String> file = client.get().uri(link).retrieve().toEntity(String.class);
        assertThat(file.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(file.getHeaders().getContentType().toString()).startsWith("text/csv");
        assertThat(file.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .contains("products-2026-11-26-2026-12-25.csv");
        assertThat(file.getBody()).startsWith("productId,productName,storeId,units,gross,refunded,net\r\n")
                .contains(",Clay mug,").contains(",'=cmd scarf,");

        assertThat(client.get().uri(link.replace("signature=", "signature=x")).retrieve().toEntity(String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(client.get().uri("/api/v1/admin/reports/" + jobId + "/download").retrieve().toEntity(String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        CLOCK.set(MORNING.plus(Duration.ofMinutes(16)));
        assertThat(client.get().uri(link).retrieve().toEntity(String.class).getStatusCode())
                .as("an expired link").isEqualTo(HttpStatus.NOT_FOUND);

        ResponseEntity<JsonNode> posted = post("/api/v1/admin/reports", ADMIN, Map.of("type", "growth"));
        assertThat(posted.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(reportWorker.runPending()).isEqualTo(1);
        assertThat(get("/api/v1/admin/reports/" + posted.getBody().path("jobId").asText(), ADMIN).getBody()
                .path("format").asText()).isEqualTo("CSV");
    }

    // ------------------------------------------------------------------ event contract

    @Test
    void theDocumentedEventsAreTheOnesHandled() {
        EventContract contract = EventContract.load();
        assertThat(contract.typesReceivedBy("analytics-service")).containsExactlyInAnyOrderElementsOf(AnalyticsIntake.HANDLED);
        assertThat(contract.typesSentBy("analytics-service")).isEmpty();
        assertThat(EventContract.typesNamedIn(Path.of("src/main/java")))
                .containsExactlyInAnyOrderElementsOf(AnalyticsIntake.HANDLED);
        for (String type : AnalyticsIntake.HANDLED) {
            contract.examples(type).forEach(example -> {
                assertThat(contract.violations(example.toString())).as(type).isEmpty();
                consumer.consume(new Message(example.toString().getBytes(StandardCharsets.UTF_8)));
            });
        }
        assertThat(count("SELECT count(*) FROM processed_events")).as("each example handled without error").isPositive();
    }

    // ------------------------------------------------------------------ fixtures

    /**
     * Store A: a delivered order five days ago ($25), a cancelled one four days ago ($20), a POS sale today ($24) and a
     * delivered order in January ($40). Store B: a confirmed order yesterday ($30).
     */
    private void seedSales() {
        UUID delivered = UUID.fromString("018f0000-0000-7000-8000-00000000e101");
        UUID cancelled = UUID.fromString("018f0000-0000-7000-8000-00000000e102");
        UUID january = UUID.fromString("018f0000-0000-7000-8000-00000000e103");
        UUID scarf = UUID.fromString("018f0000-0000-7000-8000-00000000e104");
        ORDERS.put(delivered, order(delivered, "KC-261220-BBBBBB", "DELIVERED", "0", MORNING.minus(Duration.ofDays(5)),
                line(11, MUG, "Clay mug", STORE_A, "12.50", 2)));
        ORDERS.put(cancelled, order(cancelled, "KC-261221-CCCCCC", "CANCELLED", "0", MORNING.minus(Duration.ofDays(4)),
                line(12, BOWL, "Rice bowl", STORE_A, "20.00", 1)));
        ORDERS.put(january, order(january, "KC-260110-DDDDDD", "DELIVERED", "0", Instant.parse("2026-01-10T03:00:00Z"),
                line(13, BOWL, "Rice bowl", STORE_A, "40.00", 1)));
        ORDERS.put(scarf, order(scarf, "KC-261224-EEEEEE", "CONFIRMED", "0", MORNING.minus(Duration.ofDays(1)),
                line(14, SCARF, "=cmd scarf", STORE_B, "30.00", 1)));
        for (UUID id : List.of(delivered, cancelled, january, scarf)) {
            consume("order.placed.v1", orderPlaced(id));
        }
        assertThat(orderFacts.refreshDue()).isEqualTo(4);
        consume("pos.sale.completed.v1", posSale(UUID.randomUUID(), "KC-POS-261225-0001", "POS_KHQR"));
    }

    private static Map<String, Object> posSale(UUID sale, String number, String paymentMethod) {
        return Map.of("posOrderId", sale.toString(), "orderNumber", number, "storeId", STORE_A.toString(),
                "shiftId", UUID.randomUUID().toString(), "total", "24", "paymentMethod", paymentMethod,
                "lines", List.of(Map.of("productId", MUG.toString(), "quantity", 2, "unitPrice", "12", "lineTotal", "24")));
    }

    private void storeCreated(UUID storeId, UUID ownerId, String name) {
        consume("store.created.v1", Map.of("storeId", storeId.toString(), "ownerId", ownerId.toString(), "name", name,
                "slug", name.toLowerCase(Locale.ROOT).replace(' ', '-')));
    }

    private static Map<String, Object> user(UUID userId, String role) {
        return Map.of("userId", userId.toString(), "email", "u@example.com", "name", "U", "role", role, "locale", "km");
    }

    private static Map<String, Object> product(UUID productId, UUID storeId, String name, int stock) {
        Map<String, Object> data = new HashMap<>();
        data.put("productId", productId.toString());
        data.put("storeId", storeId.toString());
        data.put("sellerUserId", SELLER_A.toString());
        data.put("name", name);
        data.put("slug", name.toLowerCase(Locale.ROOT).replace(' ', '-'));
        data.put("price", "10");
        data.put("category", "CERAMICS");
        data.put("status", "ACTIVE");
        data.put("stock", stock);
        return data;
    }

    private static Map<String, Object> orderPlaced(UUID orderId) {
        return Map.of("orderId", orderId.toString(), "orderNumber", "KC-261225-AAAAAA", "buyerId", BUYER.toString(),
                "paymentMethod", "COD", "totalAmount", "25", "occurredAt", MORNING.toString());
    }

    private static String line(int n, UUID productId, String name, UUID storeId, String unitPrice, int quantity) {
        BigDecimal subtotal = new BigDecimal(unitPrice).multiply(BigDecimal.valueOf(quantity));
        return ("{\"lineId\":\"018f0000-0000-7000-8000-0000000%05d\",\"productId\":\"%s\",\"productName\":\"%s\","
                + "\"storeId\":\"%s\",\"unitPrice\":%s,\"quantity\":%d,\"subtotal\":%s}")
                .formatted(n, productId, name, storeId, unitPrice, quantity, subtotal.toPlainString());
    }

    private static String order(UUID id, String number, String status, String refunded, Instant createdAt,
            String... lines) {
        String delivered = "DELIVERED".equals(status)
                ? ",{\"status\":\"DELIVERED\",\"at\":\"" + createdAt.plus(Duration.ofHours(2)) + "\"}" : "";
        return ("{\"id\":\"%s\",\"orderNumber\":\"%s\",\"buyerId\":\"%s\",\"buyerName\":\"B\",\"paymentMethod\":\"COD\","
                + "\"orderStatus\":\"%s\",\"channel\":\"MARKETPLACE\",\"voided\":false,\"refundStatus\":\"NONE\","
                + "\"refundedAmount\":%s,\"createdAt\":\"%s\",\"statusHistory\":[{\"status\":\"PENDING\",\"at\":\"%s\"}%s],"
                + "\"lines\":[%s]}")
                .formatted(id, number, BUYER, status, refunded, createdAt, createdAt, delivered, String.join(",", lines));
    }

    private void consume(String type, Map<String, Object> data) {
        consumer.consume(message(UUID.randomUUID(), type, data));
    }

    private static Message message(UUID id, String type, Map<String, Object> data) {
        EventEnvelope envelope = new EventEnvelope(id, type, "test", "test/" + id, CLOCK.instant(), null, null, 1,
                EventJson.toData(new HashMap<>(data)));
        MessageProperties properties = new MessageProperties();
        properties.setMessageId(id.toString());
        properties.setType(type);
        properties.setContentType("application/json");
        return new Message(EventJson.writeBytes(envelope), properties);
    }

    private static void assertRefused(ResponseEntity<JsonNode> response, HttpStatus status, String code) {
        assertThat(response.getStatusCode()).as(String.valueOf(response.getBody())).isEqualTo(status);
        JsonNode body = response.getBody();
        assertThat(body.has("error") ? body.at("/error/code").asText() : body.path("code").asText()).isEqualTo(code);
    }

    private static void assertInvalid(ResponseEntity<JsonNode> response, String field) {
        assertRefused(response, HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertThat(response.getBody().toString()).contains("\"" + field + "\"");
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private ResponseEntity<JsonNode> get(String path, UUID user) {
        return client.get().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token(user))
                .retrieve().toEntity(JsonNode.class);
    }

    private ResponseEntity<JsonNode> post(String path, UUID user, Object body) {
        return client.post().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token(user))
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toEntity(JsonNode.class);
    }

    private static String token(UUID user) {
        return TestJwtFactory.token(new TestUserFixture(user, ROLES.get(user), 1));
    }

    // ------------------------------------------------------------------ stubs

    private static void order(HttpExchange exchange) throws IOException {
        ORDER_CALLS.incrementAndGet();
        String path = exchange.getRequestURI().getPath();
        UUID id = UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
        if (DOWN_ORDER.equals(id)) {
            send(exchange, 500, "{}");
        } else if (ORDERS.containsKey(id)) {
            send(exchange, 200, ORDERS.get(id));
        } else {
            send(exchange, 404, "{}");
        }
    }

    private static void store(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String id = path.substring(path.lastIndexOf('/') + 1);
        if (path.contains("/by-owner/")) {
            send(exchange, 200, "{\"stores\":[]}");
        } else if (REMOTE_STORE.toString().equals(id)) {
            send(exchange, 200, "{\"id\":\"%s\",\"name\":\"Remote\",\"slug\":\"r\",\"ownerId\":\"%s\"}"
                    .formatted(id, SELLER_A));
        } else {
            send(exchange, 404, "{}");
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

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
