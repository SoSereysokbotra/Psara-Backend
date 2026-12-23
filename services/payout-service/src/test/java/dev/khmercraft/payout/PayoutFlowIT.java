package dev.khmercraft.payout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.EventJson;
import dev.khmercraft.payout.event.OrderDeliveredConsumer;
import dev.khmercraft.payout.event.PaymentRefundedConsumer;
import dev.khmercraft.security.ServiceTokens;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import org.springframework.dao.DataIntegrityViolationException;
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

/** P9 payouts end to end: accrual, refunds, balances, accounts, the payout lifecycle and run-due. */
class PayoutFlowIT extends AbstractIntegrationTest {

    private static final UUID ADMIN = UUID.fromString("018f0000-0000-7000-8000-000000000901");
    private static final UUID SELLER_A = UUID.fromString("018f0000-0000-7000-8000-000000000911");
    private static final UUID SELLER_B = UUID.fromString("018f0000-0000-7000-8000-000000000912");
    private static final UUID STORE_A = UUID.fromString("018f0000-0000-7000-8000-0000000009a1");
    private static final UUID STORE_B = UUID.fromString("018f0000-0000-7000-8000-0000000009b1");
    private static final UUID MISSING_STORE = UUID.fromString("018f0000-0000-7000-8000-0000000009ff");
    /** Friday 25 December 2026, 12:00 in Phnom Penh: a WEEKLY/Friday payout day. */
    private static final Instant FRIDAY_NOON = Instant.parse("2026-12-25T05:00:00Z");
    private static final String PNG = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGNgYGD4DwABBAEAwS2OUAAAAABJRU5ErkJggg==";
    private static final String PDF = "data:application/pdf;base64,JVBERi0xLjQKJcTl8uXrp/Og0MTGCg==";

    private static final Map<UUID, String> ORDERS = new ConcurrentHashMap<>();
    private static final AtomicBoolean ORDER_SERVICE_DOWN = new AtomicBoolean(false);
    private static final AtomicInteger MEDIA_UPLOADS = new AtomicInteger();
    /** The {@code kind} of each upload sent to media-service, "-" when none was given (BUG-042). */
    private static final java.util.List<String> MEDIA_KINDS = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final MutableClock CLOCK = new MutableClock();
    private static HttpServer stubServer;

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        if (stubServer == null) {
            stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stubServer.createContext("/internal/orders/", exchange -> {
                if (ORDER_SERVICE_DOWN.get()) {
                    send(exchange, 503, "{\"error\":{\"code\":\"UPSTREAM_UNAVAILABLE\"}}");
                    return;
                }
                String path = exchange.getRequestURI().getPath();
                String json = ORDERS.get(UUID.fromString(path.substring(path.lastIndexOf('/') + 1)));
                send(exchange, json == null ? 404 : 200, json == null ? "{}" : json);
            });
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
            stubServer.createContext("/internal/media/from-data-uri", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (body.contains("REJECTME")) {
                    send(exchange, 415, "{\"error\":{\"code\":\"UNSUPPORTED_MEDIA_TYPE\"}}");
                    return;
                }
                MEDIA_KINDS.add(body.contains("\"kind\":\"DOCUMENT\"") ? "DOCUMENT"
                        : body.contains("\"kind\":\"") ? "OTHER" : "-");
                int n = MEDIA_UPLOADS.incrementAndGet();
                send(exchange, 200, "{\"id\":\"%s\",\"url\":\"https://cdn.psara.test/media/%d\"}".formatted(UUID.randomUUID(), n));
            });
            stubServer.start();
        }
        String base = "http://127.0.0.1:" + stubServer.getAddress().getPort();
        registry.add("khmercraft.payout.order-service-uri", () -> base);
        registry.add("khmercraft.payout.store-service-uri", () -> base);
        registry.add("khmercraft.payout.media-service-uri", () -> base);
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
    private OrderDeliveredConsumer deliveredConsumer;

    @Autowired
    private PaymentRefundedConsumer refundedConsumer;

    private RestClient client;

    @BeforeEach
    void setUp() {
        CLOCK.set(FRIDAY_NOON);
        ORDERS.clear();
        ORDER_SERVICE_DOWN.set(false);
        for (String table : List.of("payout_audit", "payout_lines", "seller_payouts", "payable_ledger", "order_refunds",
                "payout_accounts", "payout_stores", "outbox_events", "processed_events")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("""
                UPDATE platform_settings SET commission_rate = 3, payout_schedule = 'WEEKLY', payout_weekday = 5,
                hold_days = 7, minimum_payout = 10""");
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .defaultStatusHandler(status -> true, (request, response) -> { })
                .build();
    }

    // ------------------------------------------------------------- accrual

    @Test
    @DisplayName("PAYOUT-1..4: online and COD lines settle with the signed net and the hold window")
    void accrualSettlesOnlineAndCodLinesWithHoldWindow() {
        UUID online = order(STORE_A, SELLER_A, "ABA_PAYWAY", "100.00", days(8));
        UUID cod = order(STORE_A, SELLER_A, "COD", "100.00", days(1));
        deliver(online);
        deliver(cod);

        JsonNode summary = get("/api/payouts/my-stores/" + STORE_A, SELLER_A, TestUserRole.SELLER).getBody();
        assertThat(summary.path("available").decimalValue()).as("PAYOUT-1, PAYOUT-4").isEqualByComparingTo("97.00");
        assertThat(summary.path("onHold").decimalValue()).as("PAYOUT-2, PAYOUT-3").isEqualByComparingTo("-3.00");
        assertThat(summary.path("grossSales").decimalValue()).isEqualByComparingTo("200.00");
        assertThat(summary.path("commission").decimalValue()).isEqualByComparingTo("6.00");
        assertThat(summary.at("/balance/available").decimalValue()).isEqualByComparingTo("97.00");
        assertThat(summary.at("/balance/pendingDelivery").isNull()).isTrue();
        assertThat(summary.path("lines")).hasSize(2);
        JsonNode codLine = summary.path("lines").get(0);
        assertThat(codLine.path("collectedBy").asText()).isEqualTo("SELLER");
        assertThat(codLine.path("status").asText()).isEqualTo("ON_HOLD");
        assertThat(codLine.path("net").decimalValue()).isEqualByComparingTo("-3.00");
        assertThat(summary.path("lines").get(1).path("status").asText()).isEqualTo("AVAILABLE");
        assertThat(summary.at("/settings/nextPayoutDate").asText()).isEqualTo("2026-12-25T00:00:00.000Z");

        JsonNode v1 = get("/api/v1/payouts/my-stores/" + STORE_A, SELLER_A, TestUserRole.SELLER).getBody();
        assertThat(v1.at("/available/amount").asText()).isEqualTo("97.00");
        assertThat(v1.at("/available/currency").asText()).isEqualTo("USD");
        assertThat(v1.at("/lines/0/net/amount").asText()).isEqualTo("-3.00");

        JsonNode finance = get("/api/sellers/my-stores/" + STORE_A + "/finance", SELLER_A, TestUserRole.SELLER).getBody();
        assertThat(finance.path("available").decimalValue()).as("STORE-15").isEqualByComparingTo("97.00");
        assertThat(finance.path("onHold").decimalValue()).isEqualByComparingTo("-3.00");
        assertThat(finance.path("grossSales").decimalValue()).isEqualByComparingTo("200.00");
        assertThat(finance.path("commission").decimalValue()).isEqualByComparingTo("6.00");
        assertThat(finance.path("nextPayoutDate").asText()).isEqualTo("2026-12-25T00:00:00.000Z");

        JsonNode financeV1 = get("/api/v1/sellers/my-stores/" + STORE_A + "/finance", SELLER_A, TestUserRole.SELLER).getBody();
        assertThat(financeV1.at("/available/amount").asText()).isEqualTo("97.00");
        assertThat(financeV1.at("/available/currency").asText()).isEqualTo("USD");
        assertThat(financeV1.path("nextPayoutDate").asText()).isEqualTo("2026-12-25T00:00:00.000Z");
    }

    @Test
    @DisplayName("Duplicate order.delivered events write one ledger row per store")
    void duplicateDeliveredEventsWriteOneRow() {
        UUID orderId = order(STORE_A, SELLER_A, "ABA_PAYWAY", "50.00", days(8));
        UUID eventId = UUID.randomUUID();
        deliver(orderId, eventId);
        deliver(orderId, eventId);
        deliver(orderId, UUID.randomUUID());
        assertThat(count("SELECT COUNT(*) FROM payable_ledger WHERE order_id = ?", orderId)).isEqualTo(1);
    }

    @Test
    @DisplayName("order-service down: the event fails so it is retried, then accrues once order-service is back")
    void orderServiceDownFailsTheEvent() {
        UUID orderId = order(STORE_A, SELLER_A, "ABA_PAYWAY", "50.00", days(8));
        UUID eventId = UUID.randomUUID();
        ORDER_SERVICE_DOWN.set(true);
        assertThatThrownBy(() -> deliver(orderId, eventId)).isInstanceOf(RuntimeException.class);
        assertThat(count("SELECT COUNT(*) FROM payable_ledger WHERE order_id = ?", orderId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM processed_events WHERE event_id = ?", eventId)).isZero();

        ORDER_SERVICE_DOWN.set(false);
        deliver(orderId, eventId);
        assertThat(count("SELECT COUNT(*) FROM payable_ledger WHERE order_id = ?", orderId)).isEqualTo(1);
    }

    @Test
    @DisplayName("PAYOUT-6, PAYOUT-7: POS, voided, unpaid and fully refunded orders never reach the ledger")
    void ineligibleOrdersAreNotAccrued() {
        UUID pos = register(new OrderSpec(UUID.randomUUID(), "ABA_PAYWAY", "PAID", "POS", false, "NONE", null, days(8),
                List.of(new Item(STORE_A, SELLER_A, "10.00"))));
        UUID voided = register(new OrderSpec(UUID.randomUUID(), "ABA_PAYWAY", "PAID", "MARKETPLACE", true, "NONE", null,
                days(8), List.of(new Item(STORE_A, SELLER_A, "10.00"))));
        UUID unpaid = register(new OrderSpec(UUID.randomUUID(), "COD", "PENDING", "MARKETPLACE", false, "NONE", null,
                days(8), List.of(new Item(STORE_A, SELLER_A, "10.00"))));
        UUID refunded = register(new OrderSpec(UUID.randomUUID(), "ABA_PAYWAY", "PAID", "MARKETPLACE", false, "FULL",
                "10.00", days(8), List.of(new Item(STORE_A, SELLER_A, "10.00"))));
        UUID cash = register(new OrderSpec(UUID.randomUUID(), "CASH", "PAID", "MARKETPLACE", false, "NONE", null,
                days(8), List.of(new Item(STORE_A, SELLER_A, "10.00"))));
        for (UUID orderId : List.of(pos, voided, unpaid, refunded, cash)) {
            deliver(orderId);
        }
        assertThat(count("SELECT COUNT(*) FROM payable_ledger")).isZero();
    }

    // ------------------------------------------------------------- refunds

    @Test
    @DisplayName("PAYOUT-5, PAYOUT-6: refunds are summed per order, prorated per store, and a full refund reverses the lines")
    void refundsProrateAcrossStoresAndFullRefundReverses() {
        UUID orderId = register(new OrderSpec(UUID.randomUUID(), "ABA_PAYWAY", "PAID", "MARKETPLACE", false, "NONE",
                null, days(8), List.of(new Item(STORE_A, SELLER_A, "40.00"), new Item(STORE_B, SELLER_B, "60.00"))));
        refund(orderId, "10.00");
        deliver(orderId);
        refund(orderId, "20.00");

        Map<String, Object> lineA = jdbc.queryForMap(
                "SELECT refunded, commission, net, status FROM payable_ledger WHERE order_id = ? AND store_id = ?", orderId, STORE_A);
        assertThat((BigDecimal) lineA.get("refunded")).isEqualByComparingTo("12.00");
        assertThat((BigDecimal) lineA.get("commission")).isEqualByComparingTo("0.84");
        assertThat((BigDecimal) lineA.get("net")).isEqualByComparingTo("27.16");
        Map<String, Object> lineB = jdbc.queryForMap(
                "SELECT refunded, net FROM payable_ledger WHERE order_id = ? AND store_id = ?", orderId, STORE_B);
        assertThat((BigDecimal) lineB.get("refunded")).isEqualByComparingTo("18.00");
        assertThat((BigDecimal) lineB.get("net")).isEqualByComparingTo("40.74");

        refund(orderId, "70.00");
        assertThat(count("SELECT COUNT(*) FROM payable_ledger WHERE order_id = ? AND status = 'REVERSED'", orderId))
                .isEqualTo(2);
        JsonNode summary = get("/api/payouts/my-stores/" + STORE_A, SELLER_A, TestUserRole.SELLER).getBody();
        assertThat(summary.path("lines")).isEmpty();
        assertThat(summary.path("available").decimalValue()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("A refund after payout creation leaves the payout as created and applies only if it is cancelled")
    void refundAfterPayoutCreationIsFrozenUntilCancel() {
        verifiedAccount(STORE_A, SELLER_A);
        UUID orderId = order(STORE_A, SELLER_A, "ABA_PAYWAY", "100.00", days(8));
        deliver(orderId);
        JsonNode payout = createPayout(STORE_A).getBody();
        assertThat(payout.path("amount").decimalValue()).isEqualByComparingTo("97.00");

        refund(orderId, "50.00");
        JsonNode unchanged = get("/api/payouts/" + payout.path("id").asText(), ADMIN, TestUserRole.ADMIN).getBody();
        assertThat(unchanged.path("amount").decimalValue()).isEqualByComparingTo("97.00");
        assertThat(unchanged.at("/lines/0/refunded").decimalValue()).isEqualByComparingTo("0.00");

        cancel(payout.path("id").asText(), "Buyer returned half the order");
        JsonNode summary = get("/api/payouts/my-stores/" + STORE_A, SELLER_A, TestUserRole.SELLER).getBody();
        assertThat(summary.path("available").decimalValue()).isEqualByComparingTo("48.50");
    }

    // ------------------------------------------------------------- payouts

    @Test
    @DisplayName("PAYOUT-8..10, BR-28: create, block a second payout, mark paid, keep the snapshot, cancel and recreate")
    void payoutLifecycle() {
        verifiedAccount(STORE_A, SELLER_A);
        UUID first = order(STORE_A, SELLER_A, "ABA_PAYWAY", "100.00", days(9));
        UUID held = order(STORE_A, SELLER_A, "ABA_PAYWAY", "20.00", days(1));
        deliver(first);
        deliver(held);

        ResponseEntity<JsonNode> created = createPayout(STORE_A);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode payout = created.getBody();
        String payoutId = payout.path("id").asText();
        assertThat(payout.path("payoutNumber").asText()).matches("PO-20261225-[0-9A-F]{6}");
        assertThat(payout.path("amount").decimalValue()).isEqualByComparingTo("97.00");
        assertThat(payout.path("orderCount").asInt()).isEqualTo(1);
        assertThat(payout.path("status").asText()).isEqualTo("PENDING");
        assertThat(payout.at("/account/accountNumber").asText()).as("PAYOUT-11").isEqualTo("•••• 6789");
        assertThat(payout.has("proofUrl")).isFalse();
        assertThat(count("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'payout.created.v1'")).isEqualTo(1);

        ResponseEntity<JsonNode> second = createPayout(STORE_A);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(second.getBody().at("/error/code").asText()).isEqualTo("PAYOUT_IN_PROGRESS");

        assertThatThrownBy(() -> {
            UUID otherPayout = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO seller_payouts (id, payout_number, store_id, store_name, user_id, amount, commission_rate,
                    gross_sales, commission_total, account_snapshot, created_by)
                    VALUES (?, 'PO-TEST', ?, 'x', ?, 1, 3, 1, 0, '{}'::jsonb, ?)""", otherPayout, STORE_A, SELLER_A, ADMIN);
            jdbc.update("""
                    INSERT INTO payout_lines (id, payout_id, store_id, order_id, order_number, payment_method, collected_by,
                    delivered_at, gross, commission, net) VALUES (?, ?, ?, ?, 'KC-X', 'ABA_PAYWAY', 'KHMERCRAFT', now(), 1, 0, 1)""",
                    UUID.randomUUID(), otherPayout, STORE_A, first);
        }).as("PAYOUT-8: the partial unique index refuses a second active line for the order")
                .isInstanceOf(DataIntegrityViolationException.class);
        jdbc.update("DELETE FROM seller_payouts WHERE payout_number = 'PO-TEST'");

        MEDIA_KINDS.clear();
        ResponseEntity<JsonNode> paid = post("/api/payouts/admin/payouts/" + payoutId + "/paid", ADMIN, TestUserRole.ADMIN,
                Map.of("reference", "ABA-TRX-1", "proofUrl", PDF, "note", "Weekly run"));
        assertThat(paid.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(MEDIA_KINDS).as("BUG-042: a receipt may be a PDF").containsExactly("DOCUMENT");
        assertThat(paid.getBody().path("status").asText()).isEqualTo("PAID");
        assertThat(paid.getBody().path("paidAt").asText()).as("PAYOUT-10").isNotBlank();
        assertThat(paid.getBody().path("hasProof").asBoolean()).isTrue();
        assertThat(paid.getBody().toString()).doesNotContain("data:");
        assertThat(count("SELECT COUNT(*) FROM payable_ledger WHERE order_id = ? AND status = 'PAID'", first)).isEqualTo(1);

        ResponseEntity<JsonNode> again = post("/api/payouts/admin/payouts/" + payoutId + "/paid", ADMIN, TestUserRole.ADMIN,
                Map.of("proofUrl", PNG));
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(again.getBody().at("/error/code").asText()).isEqualTo("PAYOUT_NOT_PENDING");
        assertThat(post("/api/payouts/admin/payouts/" + payoutId + "/cancel", ADMIN, TestUserRole.ADMIN,
                Map.of("reason", "Too late")).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        put("/api/payouts/admin/settings", ADMIN, TestUserRole.ADMIN, Map.of("commissionRate", 10));
        JsonNode detail = get("/api/payouts/" + payoutId, SELLER_A, TestUserRole.SELLER).getBody();
        assertThat(detail.path("commissionRate").decimalValue()).as("BR-28").isEqualByComparingTo("3.00");
        assertThat(detail.path("amount").decimalValue()).isEqualByComparingTo("97.00");
        assertThat(detail.path("proofUrl").asText()).startsWith("https://cdn.psara.test/media/");
        assertThat(detail.at("/lines/0/commission").decimalValue()).isEqualByComparingTo("3.00");

        CLOCK.set(FRIDAY_NOON.plus(Duration.ofDays(7)));
        ResponseEntity<JsonNode> next = createPayout(STORE_A);
        assertThat(next.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(next.getBody().path("amount").decimalValue()).as("re-settled at 10%").isEqualByComparingTo("18.00");
        String nextId = next.getBody().path("id").asText();

        ResponseEntity<JsonNode> shortReason = post("/api/payouts/admin/payouts/" + nextId + "/cancel", ADMIN,
                TestUserRole.ADMIN, Map.of("reason", " x "));
        assertThat(shortReason.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        ResponseEntity<JsonNode> cancelled = cancel(nextId, "Wrong account");
        assertThat(cancelled.getBody().path("status").asText()).isEqualTo("CANCELLED");
        assertThat(cancelled.getBody().path("cancelReason").asText()).isEqualTo("Wrong account");
        assertThat(count("SELECT COUNT(*) FROM payout_lines WHERE payout_id = ?::uuid AND status = 'RELEASED'", nextId))
                .as("PAYOUT-9").isEqualTo(1);

        ResponseEntity<JsonNode> recreated = createPayout(STORE_A);
        assertThat(recreated.getStatusCode()).as("cancel-then-recreate").isEqualTo(HttpStatus.CREATED);
        assertThat(recreated.getBody().path("amount").decimalValue()).isEqualByComparingTo("18.00");
        assertThat(cancel(recreated.getBody().path("id").asText(), "Second thoughts").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(createPayout(STORE_A).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(count("SELECT COUNT(*) FROM payout_audit WHERE action = 'PAYOUT_CANCELLED'")).isEqualTo(2);
    }

    @Test
    @DisplayName("Create with paid records the transfer in one step; create refuses unverified, missing and empty cases")
    void createGuards() {
        assertThat(createPayout(MISSING_STORE).getBody().at("/error/code").asText()).isEqualTo("STORE_NOT_FOUND");
        assertThat(createPayout(STORE_A).getBody().at("/error/code").asText()).isEqualTo("NO_PAYOUT_ACCOUNT");
        saveAccount(STORE_A, SELLER_A, "ABA", null);
        assertThat(createPayout(STORE_A).getBody().at("/error/code").asText()).isEqualTo("PAYOUT_ACCOUNT_UNVERIFIED");
        verifiedAccount(STORE_A, SELLER_A);
        assertThat(createPayout(STORE_A).getBody().at("/error/code").asText()).isEqualTo("NOTHING_TO_PAY");

        UUID cod = order(STORE_A, SELLER_A, "COD", "100.00", days(9));
        deliver(cod);
        ResponseEntity<JsonNode> owes = createPayout(STORE_A);
        assertThat(owes.getBody().at("/error/code").asText()).isEqualTo("NOTHING_TO_PAY");
        assertThat(owes.getBody().at("/error/message").asText()).contains("owes");

        deliver(order(STORE_A, SELLER_A, "STRIPE_SANDBOX", "50.00", days(9)));
        int uploads = MEDIA_UPLOADS.get();
        ResponseEntity<JsonNode> badProof = post("/api/payouts/admin/payouts", ADMIN, TestUserRole.ADMIN,
                Map.of("storeId", STORE_A, "paid", Map.of("proofUrl", "https://example.com/r.png")));
        assertThat(badProof.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        ResponseEntity<JsonNode> rejected = post("/api/payouts/admin/payouts", ADMIN, TestUserRole.ADMIN,
                Map.of("storeId", STORE_A, "paid", Map.of("proofUrl", PNG + "REJECTME")));
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(rejected.getBody().at("/error/details/proofUrl").isMissingNode()).isFalse();
        assertThat(count("SELECT COUNT(*) FROM seller_payouts")).isZero();

        ResponseEntity<JsonNode> oneStep = post("/api/v1/payouts/admin/payouts", ADMIN, TestUserRole.ADMIN,
                Map.of("storeId", STORE_A, "paid", Map.of("reference", "R-9", "proofUrl", PNG)));
        assertThat(oneStep.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(oneStep.getBody().path("status").asText()).isEqualTo("PAID");
        assertThat(oneStep.getBody().at("/amount/amount").asText()).isEqualTo("45.50");
        assertThat(oneStep.getBody().path("lines")).hasSize(2);
        assertThat(MEDIA_UPLOADS.get()).isEqualTo(uploads + 1);
        assertThat(count("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'payout.paid.v1'")).isEqualTo(1);

        assertThat(post("/api/payouts/admin/payouts", ADMIN, TestUserRole.ADMIN, Map.of()).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(post("/api/payouts/admin/payouts/" + UUID.randomUUID() + "/paid", ADMIN, TestUserRole.ADMIN,
                Map.of("proofUrl", PNG)).getBody().at("/error/code").asText()).isEqualTo("PAYOUT_NOT_FOUND");
        assertThat(post("/api/payouts/admin/payouts/" + UUID.randomUUID() + "/cancel", ADMIN, TestUserRole.ADMIN,
                Map.of("reason", "Missing")).getBody().at("/error/code").asText()).isEqualTo("PAYOUT_NOT_FOUND");
    }

    @Test
    @DisplayName("Double-payment guard: two concurrent creates for one store give one payout, one line and one 409")
    void concurrentCreateProducesOnePayout() throws Exception {
        verifiedAccount(STORE_A, SELLER_A);
        UUID orderId = order(STORE_A, SELLER_A, "ABA_PAYWAY", "100.00", days(9));
        deliver(orderId);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpStatus>> results = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return HttpStatus.valueOf(createPayout(STORE_A).getStatusCode().value());
            }));
        }
        start.countDown();
        List<HttpStatus> statuses = new ArrayList<>();
        for (Future<HttpStatus> result : results) {
            statuses.add(result.get(30, TimeUnit.SECONDS));
        }
        pool.shutdown();
        assertThat(statuses).containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.CONFLICT);
        assertThat(count("SELECT COUNT(*) FROM payout_lines WHERE order_id = ? AND status = 'ACTIVE'", orderId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM seller_payouts")).isEqualTo(1);
    }

    @Test
    @DisplayName("PAYOUT-12: run-due pays due stores only on the payout day, above the minimum; dryRun writes nothing")
    void runDueHonoursScheduleAndMinimum() {
        verifiedAccount(STORE_A, SELLER_A);
        verifiedAccount(STORE_B, SELLER_B);
        deliver(order(STORE_A, SELLER_A, "ABA_PAYWAY", "100.00", days(9)));
        deliver(order(STORE_B, SELLER_B, "ABA_PAYWAY", "5.00", days(9)));

        // Thursday 23:30 in Phnom Penh: not the payout day.
        CLOCK.set(Instant.parse("2026-12-24T16:30:00Z"));
        JsonNode thursday = post("/api/payouts/admin/payouts/run-due", ADMIN, TestUserRole.ADMIN, Map.of()).getBody();
        assertThat(thursday.path("created")).isEmpty();
        assertThat(thursday.path("skipped")).hasSize(1);
        assertThat(thursday.at("/skipped/0/storeId").asText()).isEqualTo(STORE_A.toString());
        assertThat(thursday.at("/skipped/0/reason").asText()).contains("2026-12-25");

        // Friday 00:30 in Phnom Penh, still Thursday in UTC: the payout day.
        CLOCK.set(Instant.parse("2026-12-24T17:30:00Z"));
        JsonNode dry = post("/api/payouts/admin/payouts/run-due", ADMIN, TestUserRole.ADMIN, Map.of("dryRun", true)).getBody();
        assertThat(dry.path("created")).hasSize(1);
        assertThat(dry.at("/created/0/id").isNull()).isTrue();
        assertThat(dry.at("/created/0/amount").decimalValue()).isEqualByComparingTo("97.00");
        assertThat(count("SELECT COUNT(*) FROM seller_payouts")).isZero();

        JsonNode real = post("/api/v1/payouts/admin/payouts/run-due", ADMIN, TestUserRole.ADMIN, null).getBody();
        assertThat(real.path("created")).hasSize(1);
        assertThat(real.at("/created/0/storeId").asText()).isEqualTo(STORE_A.toString());
        assertThat(real.at("/created/0/amount/amount").asText()).isEqualTo("97.00");
        assertThat(real.path("skipped")).isEmpty();
        assertThat(count("SELECT COUNT(*) FROM seller_payouts WHERE store_id = ?", STORE_B)).isZero();

        JsonNode balances = get("/api/payouts/admin/balances", ADMIN, TestUserRole.ADMIN).getBody();
        assertThat(balances.path("stores")).hasSize(2);
        JsonNode rowB = balances.path("stores").get(0).path("storeId").asText().equals(STORE_B.toString())
                ? balances.path("stores").get(0) : balances.path("stores").get(1);
        assertThat(rowB.path("due").asBoolean()).isFalse();
        assertThat(rowB.path("canPay").asBoolean()).isTrue();
        assertThat(rowB.path("available").decimalValue()).isEqualByComparingTo("4.85");
        assertThat(balances.at("/totals/pendingPayouts").asInt()).isEqualTo(1);
        assertThat(balances.at("/pagination/totalPages").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("Admin balances derive every figure from ledger rows and paginate on request")
    void adminBalances() {
        verifiedAccount(STORE_A, SELLER_A);
        saveAccount(STORE_B, SELLER_B, "WING", null);
        deliver(order(STORE_A, SELLER_A, "ABA_PAYWAY", "100.00", days(9)));
        deliver(order(STORE_B, SELLER_B, "COD", "100.00", days(9)));
        deliver(order(STORE_B, SELLER_B, "ABA_PAYWAY", "10.00", days(2)));

        JsonNode all = get("/api/payouts/admin/balances", ADMIN, TestUserRole.ADMIN).getBody();
        JsonNode first = all.path("stores").get(0);
        assertThat(first.path("storeId").asText()).as("due stores first").isEqualTo(STORE_A.toString());
        assertThat(first.path("storeName").asText()).isEqualTo("Angkor Silk Studio");
        assertThat(first.path("slug").asText()).isEqualTo("angkor-silk");
        assertThat(first.path("readyOrders").asInt()).isEqualTo(1);
        assertThat(first.at("/account/accountNumber").asText()).isEqualTo("•••• 6789");
        JsonNode second = all.path("stores").get(1);
        assertThat(second.path("blockedReason").asText()).isEqualTo("Payout account not verified");
        assertThat(second.path("available").decimalValue()).isEqualByComparingTo("-3.00");
        assertThat(all.at("/totals/dueNow").decimalValue()).isEqualByComparingTo("97.00");
        assertThat(all.at("/totals/dueStores").asInt()).isEqualTo(1);
        assertThat(all.at("/totals/owedBySellers").decimalValue()).isEqualByComparingTo("3.00");
        assertThat(all.at("/totals/onHold").decimalValue()).isEqualByComparingTo("9.70");
        assertThat(all.at("/totals/accountsToVerify").asInt()).isEqualTo(1);
        assertThat(all.at("/settings/minimumPayout").decimalValue()).isEqualByComparingTo("10.00");

        JsonNode page2 = get("/api/payouts/admin/balances?page=2&limit=1", ADMIN, TestUserRole.ADMIN).getBody();
        assertThat(page2.path("stores")).hasSize(1);
        assertThat(page2.at("/stores/0/storeId").asText()).isEqualTo(STORE_B.toString());
        assertThat(page2.at("/pagination/totalPages").asInt()).isEqualTo(2);
        assertThat(get("/api/payouts/admin/balances?limit=500", ADMIN, TestUserRole.ADMIN).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(get("/api/v1/payouts/admin/balances", ADMIN, TestUserRole.ADMIN).getBody().at("/totals/dueNow/amount")
                .asText()).isEqualTo("97.00");
        assertThat(count("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = 'payout' "
                + "AND column_name IN ('balance', 'available_balance', 'running_total')"))
                .as("no stored running total").isZero();
    }

    @Test
    @DisplayName("Admin payouts list: newest first, filters, paidAllTime and clamped paging")
    void adminPayoutList() {
        verifiedAccount(STORE_A, SELLER_A);
        deliver(order(STORE_A, SELLER_A, "ABA_PAYWAY", "100.00", days(9)));
        String id = createPayout(STORE_A).getBody().path("id").asText();
        post("/api/payouts/admin/payouts/" + id + "/paid", ADMIN, TestUserRole.ADMIN, Map.of("proofUrl", PNG));

        JsonNode list = get("/api/payouts/admin/payouts?status=PAID&storeId=" + STORE_A + "&limit=500", ADMIN,
                TestUserRole.ADMIN).getBody();
        assertThat(list.path("payouts")).hasSize(1);
        assertThat(list.at("/payouts/0/hasProof").asBoolean()).isTrue();
        assertThat(list.at("/payouts/0").has("proofUrl")).isFalse();
        assertThat(list.at("/payouts/0").has("lines")).isFalse();
        assertThat(list.at("/payouts/0/orderCount").asInt()).isEqualTo(1);
        assertThat(list.path("paidAllTime").decimalValue()).isEqualByComparingTo("97.00");
        assertThat(list.at("/pagination/limit").asInt()).isEqualTo(100);
        assertThat(get("/api/payouts/admin/payouts?status=CANCELLED", ADMIN, TestUserRole.ADMIN).getBody()
                .path("payouts")).isEmpty();
        assertThat(get("/api/payouts/admin/payouts?status=bogus&storeId=nope", ADMIN, TestUserRole.ADMIN).getBody()
                .path("payouts")).hasSize(1);
        assertThat(get("/api/payouts/admin/payouts?storeId=" + STORE_B, ADMIN, TestUserRole.ADMIN).getBody()
                .path("payouts")).isEmpty();
        assertThat(get("/api/payouts/admin/payouts?page=x", ADMIN, TestUserRole.ADMIN).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(get("/api/v1/payouts/admin/payouts", ADMIN, TestUserRole.ADMIN).getBody().at("/paidAllTime/amount")
                .asText()).isEqualTo("97.00");
    }

    // ------------------------------------------------------------- accounts

    @Test
    @DisplayName("PAYOUT-11, P9-T7: accounts are masked outside the owner's summary, and an edit resets verification")
    void accountsMaskingValidationAndReview() {
        MEDIA_KINDS.clear();
        ResponseEntity<JsonNode> saved = saveAccount(STORE_A, SELLER_A, "OTHER_BANK", PNG, "Canadia Bank");
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(MEDIA_KINDS).as("a KHQR code stays an image").containsExactly("-");
        assertThat(saved.getBody().path("accountNumber").asText()).isEqualTo("•••• 6789");
        assertThat(saved.getBody().path("hasKhqr").asBoolean()).isTrue();
        assertThat(saved.getBody().path("khqrImage").isNull()).isTrue();
        assertThat(saved.getBody().path("status").asText()).isEqualTo("PENDING_VERIFICATION");
        assertThat(saved.getBody().path("bankName").asText()).isEqualTo("Canadia Bank");
        assertThat(saved.getBody().toString()).doesNotContain("data:");

        JsonNode summary = get("/api/payouts/my-stores/" + STORE_A, SELLER_A, TestUserRole.SELLER).getBody();
        assertThat(summary.at("/account/accountNumber").asText()).isEqualTo("000 123 456 789");
        assertThat(summary.at("/account/khqrImage").asText()).startsWith("https://cdn.psara.test/media/");
        String khqrUrl = summary.at("/account/khqrImage").asText();

        JsonNode queue = get("/api/payouts/admin/accounts?status=PENDING_VERIFICATION", ADMIN, TestUserRole.ADMIN).getBody();
        assertThat(queue).hasSize(1);
        assertThat(queue.get(0).path("accountNumber").asText()).isEqualTo("•••• 6789");
        assertThat(queue.get(0).path("storeName").asText()).isEqualTo("Angkor Silk Studio");
        assertThat(queue.get(0).path("storeSlug").asText()).isEqualTo("angkor-silk");
        String accountId = queue.get(0).path("id").asText();

        ResponseEntity<JsonNode> noReason = patch("/api/payouts/admin/accounts/" + accountId, ADMIN, TestUserRole.ADMIN,
                Map.of("status", "REJECTED"));
        assertThat(noReason.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(noReason.getBody().at("/error/details/reason").isMissingNode()).isFalse();
        JsonNode rejected = patch("/api/payouts/admin/accounts/" + accountId, ADMIN, TestUserRole.ADMIN,
                Map.of("status", "REJECTED", "reason", "Name does not match")).getBody();
        assertThat(rejected.path("rejectionReason").asText()).isEqualTo("Name does not match");
        JsonNode verified = patch("/api/payouts/admin/accounts/" + accountId, ADMIN, TestUserRole.ADMIN,
                Map.of("status", "VERIFIED")).getBody();
        assertThat(verified.path("status").asText()).isEqualTo("VERIFIED");
        assertThat(verified.path("rejectionReason").isNull()).isTrue();
        assertThat(verified.path("verifiedAt").asText()).isNotBlank();
        assertThat(patch("/api/payouts/admin/accounts/" + accountId, ADMIN, TestUserRole.ADMIN,
                Map.of("status", "PENDING_VERIFICATION")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(patch("/api/payouts/admin/accounts/" + UUID.randomUUID(), ADMIN, TestUserRole.ADMIN,
                Map.of("status", "VERIFIED")).getBody().at("/error/code").asText()).isEqualTo("NOT_FOUND");

        Map<String, Object> echo = accountBody("ABA", khqrUrl, null);
        JsonNode edited = put("/api/payouts/my-stores/" + STORE_A + "/account", SELLER_A, TestUserRole.SELLER, echo).getBody();
        assertThat(edited.path("status").asText()).as("edit resets verification").isEqualTo("PENDING_VERIFICATION");
        assertThat(edited.path("bankName").isNull()).isTrue();
        assertThat(edited.path("hasKhqr").asBoolean()).isTrue();
        assertThat(get("/api/payouts/admin/accounts", ADMIN, TestUserRole.ADMIN).getBody()).hasSize(1);
        assertThat(get("/api/payouts/admin/accounts?status=VERIFIED", ADMIN, TestUserRole.ADMIN).getBody()).isEmpty();
        assertThat(get("/api/payouts/admin/accounts?status=ALL&page=2&limit=1", ADMIN, TestUserRole.ADMIN).getBody()).isEmpty();
        assertThat(get("/api/payouts/admin/accounts?status=SOMETHING", ADMIN, TestUserRole.ADMIN).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(count("SELECT COUNT(*) FROM payout_audit WHERE action = 'ACCOUNT_REVIEWED'")).isEqualTo(2);
    }

    @Test
    @DisplayName("Account validation returns 422 with field details; another seller's store is 404")
    void accountValidationAndOwnership() {
        Map<String, Object> otherBank = accountBody("OTHER_BANK", null, null);
        ResponseEntity<JsonNode> missingBank = put("/api/payouts/my-stores/" + STORE_A + "/account", SELLER_A,
                TestUserRole.SELLER, otherBank);
        assertThat(missingBank.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(missingBank.getBody().at("/error/details/bankName").isMissingNode()).isFalse();

        Map<String, Object> bad = new LinkedHashMap<>();
        bad.put("method", "PAYPAL");
        bad.put("accountName", "A");
        bad.put("accountNumber", "12ab");
        bad.put("phone", "1".repeat(31));
        bad.put("khqrImage", "data:image/gif;base64,R0lGOD");
        bad.put("bankName", "b".repeat(81));
        JsonNode errors = put("/api/payouts/my-stores/" + STORE_A + "/account", SELLER_A, TestUserRole.SELLER, bad)
                .getBody().at("/error/details");
        assertThat(errors.fieldNames()).toIterable()
                .contains("method", "accountName", "accountNumber", "phone", "khqrImage", "bankName");

        Map<String, Object> echoUnknownUrl = accountBody("ABA", "https://elsewhere.test/qr.png", null);
        assertThat(put("/api/payouts/my-stores/" + STORE_A + "/account", SELLER_A, TestUserRole.SELLER, echoUnknownUrl)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<JsonNode> foreign = put("/api/payouts/my-stores/" + STORE_B + "/account", SELLER_A,
                TestUserRole.SELLER, accountBody("ABA", null, null));
        assertThat(foreign.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(foreign.getBody().at("/error/code").asText()).isEqualTo("STORE_NOT_FOUND");
        assertThat(get("/api/payouts/my-stores/" + STORE_B, SELLER_A, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/api/payouts/my-stores/" + MISSING_STORE, SELLER_A, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/api/sellers/my-stores/" + STORE_B + "/finance", SELLER_A, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/api/sellers/my-stores/" + MISSING_STORE + "/finance", SELLER_A, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/api/v1/sellers/my-stores/" + STORE_B + "/finance", SELLER_A, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(count("SELECT COUNT(*) FROM payout_accounts")).isZero();
    }

    // ------------------------------------------------------------- access

    @Test
    @DisplayName("Payout detail is for the store owner or an admin; others get 404")
    void payoutDetailOwnership() {
        verifiedAccount(STORE_A, SELLER_A);
        deliver(order(STORE_A, SELLER_A, "ABA_PAYWAY", "100.00", days(9)));
        String id = createPayout(STORE_A).getBody().path("id").asText();
        ResponseEntity<JsonNode> owner = get("/api/payouts/" + id, SELLER_A, TestUserRole.SELLER);
        assertThat(owner.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(owner.getBody().has("proofUrl")).isTrue();
        assertThat(owner.getBody().path("proofUrl").isNull()).isTrue();
        assertThat(owner.getBody().path("lines")).hasSize(1);
        assertThat(owner.getBody().at("/lines/0/releasesAt").isNull()).isTrue();
        assertThat(get("/api/v1/payouts/" + id, ADMIN, TestUserRole.ADMIN).getBody().at("/amount/amount").asText())
                .isEqualTo("97.00");
        ResponseEntity<JsonNode> other = get("/api/payouts/" + id, SELLER_B, TestUserRole.SELLER);
        assertThat(other.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(other.getBody().at("/error/code").asText()).isEqualTo("PAYOUT_NOT_FOUND");
        assertThat(get("/api/payouts/" + UUID.randomUUID(), ADMIN, TestUserRole.ADMIN).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/api/payouts/not-a-uuid", ADMIN, TestUserRole.ADMIN).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    @DisplayName("Admin routes answer 403 to sellers and 401 without a token")
    void adminRoutesNeedAdmin() {
        for (String path : List.of("/api/payouts/admin/balances", "/api/payouts/admin/accounts",
                "/api/payouts/admin/payouts", "/api/v1/payouts/admin/balances")) {
            assertThat(get(path, SELLER_A, TestUserRole.SELLER).getStatusCode()).as(path).isEqualTo(HttpStatus.FORBIDDEN);
        }
        assertThat(put("/api/payouts/admin/settings", SELLER_A, TestUserRole.SELLER, Map.of("holdDays", 1))
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(post("/api/payouts/admin/payouts/run-due", SELLER_A, TestUserRole.SELLER, Map.of()).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(client.get().uri("/api/payouts/settings").retrieve().toEntity(JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("Settings: any signed-in user reads them; admin updates are validated, audited and partial")
    void settingsReadAndUpdate() {
        JsonNode read = get("/api/payouts/settings", SELLER_A, TestUserRole.SELLER).getBody();
        assertThat(read.path("commissionRate").decimalValue()).isEqualByComparingTo("3");
        assertThat(read.path("payoutSchedule").asText()).isEqualTo("WEEKLY");
        assertThat(read.path("payoutWeekday").asInt()).isEqualTo(5);
        assertThat(read.path("holdDays").asInt()).isEqualTo(7);
        assertThat(read.path("minimumPayout").decimalValue()).isEqualByComparingTo("10");
        assertThat(get("/api/v1/payouts/settings", SELLER_A, TestUserRole.SELLER).getBody().at("/minimumPayout/amount")
                .asText()).isEqualTo("10.00");

        Map<String, Object> invalid = new LinkedHashMap<>();
        invalid.put("commissionRate", 51);
        invalid.put("payoutSchedule", "DAILY");
        invalid.put("payoutWeekday", 7);
        invalid.put("holdDays", 61);
        invalid.put("minimumPayout", -1);
        ResponseEntity<JsonNode> rejected = put("/api/payouts/admin/settings", ADMIN, TestUserRole.ADMIN, invalid);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(rejected.getBody().at("/error/details").size()).isEqualTo(5);

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("payoutSchedule", "MONTHLY");
        update.put("payoutWeekday", 1);
        update.put("holdDays", 0);
        update.put("minimumPayout", 25.5);
        JsonNode updated = put("/api/payouts/admin/settings", ADMIN, TestUserRole.ADMIN, update).getBody();
        assertThat(updated.path("payoutSchedule").asText()).isEqualTo("MONTHLY");
        assertThat(updated.path("commissionRate").decimalValue()).isEqualByComparingTo("3");
        assertThat(updated.path("nextPayoutDate").asText()).isEqualTo("2027-01-04T00:00:00.000Z");
        JsonNode v1 = put("/api/v1/payouts/admin/settings", ADMIN, TestUserRole.ADMIN, Map.of("commissionRate", 4.5)).getBody();
        assertThat(v1.at("/minimumPayout/amount").asText()).isEqualTo("25.50");
        assertThat(count("SELECT COUNT(*) FROM payout_audit WHERE action = 'SETTINGS_UPDATED'")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM outbox_events WHERE event_type = 'admin.action.performed.v1' "
                + "AND payload->>'action' = 'SETTINGS_UPDATED' AND payload->>'entityType' = 'payout-settings'"))
                .as("each change is also sent to admin-service's audit log (Q-124)").isEqualTo(2);
        assertThat(put("/api/payouts/admin/settings", ADMIN, TestUserRole.ADMIN, null).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    @DisplayName("Settings via admin-service: the internal route reads and changes them for the named admin, audited "
            + "with the admin's own address")
    void settingsThroughAdminService() {
        String token = new ServiceTokens("admin-service", SERVICE_TOKEN_SECRET, Clock.systemUTC())
                .mint("payout-service");

        ResponseEntity<JsonNode> read = client.get().uri("/internal/admin/payout-settings")
                .header(ServiceTokens.HEADER, token).retrieve().toEntity(JsonNode.class);
        assertThat(read.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(read.getBody().path("commissionRate").decimalValue()).isEqualByComparingTo("3");
        assertThat(read.getBody().path("nextPayoutDate").asText()).isEqualTo("2026-12-25T00:00:00.000Z");

        ResponseEntity<JsonNode> changed = client.put().uri("/internal/admin/payout-settings")
                .header(ServiceTokens.HEADER, token).header("X-Forwarded-For", "203.0.113.7")
                .header("User-Agent", "AdminBrowser/1.0").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("actorUserId", ADMIN.toString(), "holdDays", 3)).retrieve().toEntity(JsonNode.class);
        assertThat(changed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(changed.getBody().path("holdDays").asInt()).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM payout_audit WHERE action = 'SETTINGS_UPDATED' AND actor_id = '"
                + ADMIN + "'")).isEqualTo(1);
        JsonNode audit = EventJson.readTree(jdbc.queryForObject("SELECT payload::text FROM outbox_events "
                + "WHERE event_type = 'admin.action.performed.v1'", String.class));
        assertThat(audit.path("actorUserId").asText()).isEqualTo(ADMIN.toString());
        assertThat(audit.at("/before/holdDays").asInt()).isEqualTo(7);
        assertThat(audit.at("/after/holdDays").asInt()).isEqualTo(3);
        assertThat(audit.path("ip").asText()).isEqualTo("203.0.113.7");
        assertThat(audit.path("userAgent").asText()).isEqualTo("AdminBrowser/1.0");

        ResponseEntity<JsonNode> invalid = client.put().uri("/internal/admin/payout-settings")
                .header(ServiceTokens.HEADER, token).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("actorUserId", ADMIN.toString(), "payoutSchedule", "DAILY")).retrieve()
                .toEntity(JsonNode.class);
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(invalid.getBody().at("/error/details/payoutSchedule").asText()).isNotBlank();
        assertThat(client.put().uri("/internal/admin/payout-settings").header(ServiceTokens.HEADER, token)
                .contentType(MediaType.APPLICATION_JSON).body(Map.of("holdDays", 2)).retrieve()
                .toEntity(JsonNode.class).getStatusCode()).as("no actor").isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(client.get().uri("/internal/admin/payout-settings").retrieve().toEntity(JsonNode.class)
                .getStatusCode()).isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        assertThat(client.get().uri("/internal/admin/payout-settings")
                .headers(headers -> headers.setBearerAuth(TestJwtFactory.token(
                        new TestUserFixture(ADMIN, TestUserRole.ADMIN, 1))))
                .retrieve().toEntity(JsonNode.class).getStatusCode()).as("an admin's own token is not a service token")
                .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
    }

    // ------------------------------------------------------------- helpers

    private record Item(UUID storeId, UUID sellerUserId, String subtotal) {
    }

    private record OrderSpec(
            UUID id, String method, String paymentStatus, String channel, boolean voided, String refundStatus,
            String refundedAmount, Instant deliveredAt, List<Item> items) {
    }

    private Instant days(int ago) {
        return CLOCK.instant().minus(Duration.ofDays(ago));
    }

    private UUID order(UUID storeId, UUID sellerId, String method, String amount, Instant deliveredAt) {
        return register(new OrderSpec(UUID.randomUUID(), method, "PAID", "MARKETPLACE", false, "NONE", null, deliveredAt,
                List.of(new Item(storeId, sellerId, amount))));
    }

    private static UUID register(OrderSpec spec) {
        BigDecimal subtotal = spec.items().stream().map(item -> new BigDecimal(item.subtotal()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<Map<String, Object>> items = spec.items().stream().map(item -> {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("productId", UUID.randomUUID());
            json.put("sellerId", item.storeId());
            json.put("sellerUserId", item.sellerUserId());
            json.put("storeName", STORE_A.equals(item.storeId()) ? "Angkor Silk Studio" : "Mekong Pottery");
            json.put("price", new BigDecimal(item.subtotal()));
            json.put("quantity", 1);
            json.put("subtotal", new BigDecimal(item.subtotal()));
            return json;
        }).toList();
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("id", spec.id());
        order.put("orderNumber", "KC-" + spec.id().toString().substring(30));
        order.put("paymentMethod", spec.method());
        order.put("paymentStatus", spec.paymentStatus());
        order.put("orderStatus", "DELIVERED");
        order.put("subtotal", subtotal);
        order.put("deliveryFee", BigDecimal.ZERO);
        order.put("totalAmount", subtotal);
        order.put("items", items);
        order.put("statusHistory", List.of(
                Map.of("status", "PENDING", "at", spec.deliveredAt().minus(Duration.ofDays(3)).toString()),
                Map.of("status", "DELIVERED", "at", spec.deliveredAt().toString())));
        order.put("channel", spec.channel());
        order.put("voided", spec.voided());
        order.put("refundStatus", spec.refundStatus());
        order.put("refundedAmount", spec.refundedAmount() == null ? BigDecimal.ZERO : new BigDecimal(spec.refundedAmount()));
        ORDERS.put(spec.id(), EventJson.write(order));
        return spec.id();
    }

    private void deliver(UUID orderId) {
        deliver(orderId, UUID.randomUUID());
    }

    private void deliver(UUID orderId, UUID eventId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", orderId);
        data.put("orderNumber", "KC-1");
        data.put("buyerId", UUID.randomUUID());
        data.put("occurredAt", CLOCK.instant().toString());
        deliveredConsumer.consume(message(eventId, "order.delivered.v1", "order/" + orderId, data));
    }

    private void refund(UUID orderId, String amount) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("paymentId", UUID.randomUUID());
        data.put("orderId", orderId);
        data.put("amount", new BigDecimal(amount));
        data.put("refundedAt", CLOCK.instant().toString());
        refundedConsumer.consume(message(UUID.randomUUID(), "payment.refunded.v1", "payment/" + UUID.randomUUID(), data));
    }

    private static Message message(UUID eventId, String type, String subject, Map<String, Object> data) {
        EventEnvelope envelope = new EventEnvelope(eventId, type, "test", subject, Instant.now(), null, null, 1,
                EventJson.toData(data));
        return new Message(EventJson.writeBytes(envelope));
    }

    private static Map<String, Object> accountBody(String method, String khqrImage, String bankName) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("method", method);
        body.put("accountName", "Sok Dara");
        body.put("accountNumber", "000 123 456 789");
        body.put("phone", "+855 12 345 678");
        if (bankName != null) {
            body.put("bankName", bankName);
        }
        if (khqrImage != null) {
            body.put("khqrImage", khqrImage);
        }
        return body;
    }

    private ResponseEntity<JsonNode> saveAccount(UUID storeId, UUID owner, String method, String khqr) {
        return saveAccount(storeId, owner, method, khqr, null);
    }

    private ResponseEntity<JsonNode> saveAccount(UUID storeId, UUID owner, String method, String khqr, String bankName) {
        return put("/api/payouts/my-stores/" + storeId + "/account", owner, TestUserRole.SELLER,
                accountBody(method, khqr, bankName));
    }

    private void verifiedAccount(UUID storeId, UUID owner) {
        String accountId = saveAccount(storeId, owner, "ABA", null).getBody().path("id").asText();
        assertThat(patch("/api/payouts/admin/accounts/" + accountId, ADMIN, TestUserRole.ADMIN,
                Map.of("status", "VERIFIED")).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<JsonNode> createPayout(UUID storeId) {
        return post("/api/payouts/admin/payouts", ADMIN, TestUserRole.ADMIN, Map.of("storeId", storeId));
    }

    private ResponseEntity<JsonNode> cancel(String payoutId, String reason) {
        return post("/api/payouts/admin/payouts/" + payoutId + "/cancel", ADMIN, TestUserRole.ADMIN, Map.of("reason", reason));
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    private ResponseEntity<JsonNode> get(String path, UUID user, TestUserRole role) {
        return exchange(HttpMethod.GET, path, user, role, null);
    }

    private ResponseEntity<JsonNode> put(String path, UUID user, TestUserRole role, Object body) {
        return exchange(HttpMethod.PUT, path, user, role, body);
    }

    private ResponseEntity<JsonNode> post(String path, UUID user, TestUserRole role, Object body) {
        return exchange(HttpMethod.POST, path, user, role, body);
    }

    private ResponseEntity<JsonNode> patch(String path, UUID user, TestUserRole role, Object body) {
        return exchange(HttpMethod.PATCH, path, user, role, body);
    }

    private ResponseEntity<JsonNode> exchange(HttpMethod method, String path, UUID user, TestUserRole role, Object body) {
        RestClient.RequestBodySpec request = client.method(method).uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtFactory.token(new TestUserFixture(user, role, 1)));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        } else if (method != HttpMethod.GET) {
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
