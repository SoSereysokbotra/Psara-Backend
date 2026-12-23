package dev.khmercraft.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.EventJson;
import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.payment.payway.PaywaySigner;
import dev.khmercraft.payment.service.PaymentApplicationService;
import dev.khmercraft.payment.service.PaymentExpiryAndReconciliationService;
import dev.khmercraft.payment.service.PaymentExpiryAndReconciliationService.ReconciliationReport;
import dev.khmercraft.security.ServiceTokens;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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

class PaymentFlowIT extends AbstractIntegrationTest {

    private static final UUID BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000101");
    private static final UUID OTHER_BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000102");
    private static final UUID ADMIN = UUID.fromString("018f0000-0000-7000-8000-000000000999");
    private static final UUID ORDER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000501");
    private static final UUID PAID_ORDER_ID = UUID.fromString("018f0000-0000-7000-8000-000000000502");
    private static final String PAYWAY_KEY = "test-payway-secret-key";

    private static final String PAID = "{\"status\":{\"code\":\"00\"},\"data\":{\"payment_status_code\":0}}";

    private static HttpServer upstream;
    private static final AtomicReference<String> purchaseStatusCode = new AtomicReference<>("00");
    private static final AtomicReference<String> checkStatusJson = new AtomicReference<>(
            "{\"status\":{\"code\":\"00\"},\"data\":{\"payment_status_code\":0}}");
    private static final AtomicInteger markPaidCalls = new AtomicInteger();

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private PaymentApplicationService paymentService;

    @Autowired
    private PaymentExpiryAndReconciliationService expiryAndReconciliation;

    @Autowired
    private MeterRegistry meterRegistry;

    @BeforeAll
    static void startMockUpstreams() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress(0), 0);
        upstream.createContext("/api/payment-gateway/v1/payments/purchase", exchange -> {
            String code = purchaseStatusCode.get();
            if (!"00".equals(code)) {
                respond(exchange, 200, "{\"status\":{\"code\":\"" + code + "\",\"message\":\"Rejected\"}}");
                return;
            }
            respond(exchange, 200, """
                    {"status":{"code":"00","message":"Success"},
                     "qrImage":"data:image/png;base64,iVBOR",
                     "qrString":"000201010212",
                     "abapay_deeplink":"abapay://pay/123",
                     "app_store":"https://apps.apple.com/aba",
                     "play_store":"https://play.google.com/aba"}
                    """);
        });
        upstream.createContext("/api/payment-gateway/v1/payments/check-transaction-2",
                exchange -> respond(exchange, 200, checkStatusJson.get()));
        upstream.createContext("/internal/orders/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (path.endsWith("/mark-paid")) {
                markPaidCalls.incrementAndGet();
                respond(exchange, 200, "{\"id\":\"" + ORDER_ID + "\"}");
                return;
            }
            if (path.endsWith(PAID_ORDER_ID.toString())) {
                respond(exchange, 200, """
                        {"id":"%s","orderNumber":"KC-261221-PAID01","buyerId":"%s","buyerName":"Sokha Chan",
                         "buyerPhone":"+85512345678","paymentMethod":"ABA_PAYWAY","paymentStatus":"PAID",
                         "orderStatus":"PENDING","totalAmount":42.00,
                         "items":[{"productName":"Silk Krama","quantity":1,"price":42.00}]}
                        """.formatted(PAID_ORDER_ID, BUYER));
                return;
            }
            respond(exchange, 200, """
                    {"id":"%s","orderNumber":"KC-261221-ABC123","buyerId":"%s","buyerName":"Sokha Chan",
                     "buyerPhone":"+85512345678","paymentMethod":"ABA_PAYWAY","paymentStatus":"PENDING",
                     "orderStatus":"PENDING","totalAmount":42.00,
                     "items":[{"productName":"Silk Krama","quantity":1,"price":42.00}]}
                    """.formatted(ORDER_ID, BUYER));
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
    static void upstreamProps(DynamicPropertyRegistry registry) {
        String baseUrl = "http://localhost:" + upstream.getAddress().getPort();
        registry.add("khmercraft.payment.payway.enabled", () -> "true");
        registry.add("khmercraft.payment.payway.base-url", () -> baseUrl);
        registry.add("khmercraft.payment.payway.merchant-id", () -> "ec_khmercraft");
        registry.add("khmercraft.payment.payway.api-key", () -> PAYWAY_KEY);
        registry.add("khmercraft.payment.order-uri", () -> baseUrl);
        registry.add("khmercraft.payment.store-uri", () -> baseUrl);
    }

    @BeforeEach
    void resetState() {
        purchaseStatusCode.set("00");
        checkStatusJson.set("{\"status\":{\"code\":\"00\"},\"data\":{\"payment_status_code\":0}}");
        markPaidCalls.set(0);
        cleanDb();
    }

    @AfterEach
    void cleanDb() {
        jdbcTemplate.update("DELETE FROM processed_events");
        jdbcTemplate.update("DELETE FROM outbox_events");
        jdbcTemplate.update("DELETE FROM refunds");
        jdbcTemplate.update("DELETE FROM pos_khqr_transactions");
        jdbcTemplate.update("DELETE FROM payway_transactions");
        jdbcTemplate.update("DELETE FROM payment_attempts");
        jdbcTemplate.update("DELETE FROM payment_intents");
    }

    @Test
    void checkoutSettlesIdempotentlyAcrossCallbackStormAndRefundsWork() {
        // PAY-2: already paid order -> 409 ORDER_NOT_PAYABLE.
        ResponseEntity<JsonNode> paidReject = call(
                HttpMethod.POST, "/api/payments/aba-payway/checkout",
                Map.of("orderId", PAID_ORDER_ID), BUYER, TestUserRole.BUYER);
        assertThat(paidReject.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(paidReject.getBody().at("/error/code").asText()).isEqualTo("ORDER_NOT_PAYABLE");

        // Foreign buyer -> 404 ORDER_NOT_FOUND.
        assertThat(call(HttpMethod.POST, "/api/payments/aba-payway/checkout",
                Map.of("orderId", ORDER_ID), OTHER_BUYER, TestUserRole.BUYER).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        // PAY-1: valid checkout returns QR payload (no checkoutUrl).
        ResponseEntity<JsonNode> checkout = call(
                HttpMethod.POST, "/api/payments/aba-payway/checkout",
                Map.of("orderId", ORDER_ID), BUYER, TestUserRole.BUYER);
        assertThat(checkout.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode qr = checkout.getBody();
        String tranId = qr.path("tranId").asText();
        assertThat(tranId).matches("^KC[A-Z0-9]{1,18}$");
        assertThat(qr.path("currency").asText()).isEqualTo("USD");
        assertThat(qr.path("amount").decimalValue()).isEqualByComparingTo("42.00");
        assertThat(qr.path("qrString").asText()).isEqualTo("000201010212");
        assertThat(qr.has("checkoutUrl")).isFalse();

        // Status code 6 from PayWay lookup -> PENDING (never cancels order).
        checkStatusJson.set("{\"status\":{\"code\":\"6\",\"message\":\"Not found yet\"}}");
        ResponseEntity<JsonNode> pendingStatus = call(
                HttpMethod.GET, "/api/payments/aba-payway/status/" + ORDER_ID, null, BUYER, TestUserRole.BUYER);
        assertThat(pendingStatus.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pendingStatus.getBody().path("paid").asBoolean()).isFalse();

        // Status code 3 (DECLINED) from PayWay lookup -> FAILED + payment.failed.v1.
        checkStatusJson.set("{\"status\":{\"code\":\"00\"},\"data\":{\"payment_status_code\":3}}");
        ResponseEntity<JsonNode> declinedStatus = call(
                HttpMethod.GET, "/api/payments/aba-payway/status/" + ORDER_ID, null, BUYER, TestUserRole.BUYER);
        assertThat(declinedStatus.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(declinedStatus.getBody().path("paymentStatus").asText()).isEqualTo("FAILED");
        assertThat(declinedStatus.getBody().path("paid").asBoolean()).isFalse();
        jdbcTemplate.update("UPDATE payment_intents SET status = 'PENDING' WHERE order_id = ?", ORDER_ID);
        jdbcTemplate.update("UPDATE payway_transactions SET status = 'PENDING' WHERE tran_id = ?", tranId);
        jdbcTemplate.update("DELETE FROM outbox_events WHERE event_type = 'payment.failed.v1'");

        // PAY-5: bad signature -> 400 SIGNATURE_INVALID, order untouched.
        ResponseEntity<JsonNode> badSig = http.postForEntity(
                "/api/payments/aba-payway/callback",
                Map.of("tran_id", tranId, "status", "0", "hash", "tampered"),
                JsonNode.class);
        assertThat(badSig.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badSig.getBody().at("/error/code").asText()).isEqualTo("SIGNATURE_INVALID");

        // Unknown tran_id on public webhook -> 200 {received:true} with no side effect.
        ResponseEntity<JsonNode> unknownCb = http.postForEntity(
                "/api/payments/aba-payway/callback",
                Map.of("tran_id", "KCUNKNOWN999", "status", "0"),
                JsonNode.class);
        assertThat(unknownCb.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(unknownCb.getBody().path("received").asBoolean()).isTrue();

        // PAY-3 & PAY-4: valid callback storm (5x) settles once and emits 1 payment.succeeded.v1 event.
        checkStatusJson.set("{\"status\":{\"code\":\"00\"},\"data\":{\"payment_status_code\":0}}");
        String validHash = PaywaySigner.hmacSha512Base64(tranId + "0", PAYWAY_KEY);
        for (int i = 0; i < 5; i++) {
            ResponseEntity<JsonNode> cb = http.postForEntity(
                    "/api/payments/aba-payway/callback",
                    Map.of("tran_id", tranId, "status", "0", "hash", validHash),
                    JsonNode.class);
            assertThat(cb.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(cb.getBody().path("received").asBoolean()).isTrue();
        }
        assertThat(markPaidCalls.get()).isEqualTo(1);
        Integer succeededOutbox = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE event_type = 'payment.succeeded.v1'", Integer.class);
        assertThat(succeededOutbox).isEqualTo(1);

        // Daily reconciliation with matching provider statement -> diffAmount == 0.00.
        ReconciliationReport report = expiryAndReconciliation.reconcile(
                Instant.now().minus(Duration.ofHours(1)),
                Instant.now().plus(Duration.ofHours(1)),
                Map.of(tranId, new BigDecimal("42.00")));
        assertThat(report.matchedCount()).isEqualTo(1);
        assertThat(report.mismatchedCount()).isZero();
        assertThat(report.diffAmount()).isEqualByComparingTo("0.00");
        assertThat(meterRegistry.get("payment_settlement_diff_amount").gauge().value()).isEqualTo(0.0);

        // Reconciliation mismatch when provider has extra/missing amounts.
        ReconciliationReport mismatch = expiryAndReconciliation.reconcile(
                Instant.now().minus(Duration.ofHours(1)),
                Instant.now().plus(Duration.ofHours(1)),
                Map.of(tranId, new BigDecimal("40.00"), "KCEXTRA", new BigDecimal("5.00")));
        assertThat(mismatch.mismatchedCount()).isEqualTo(2);
        assertThat(mismatch.diffAmount()).isEqualByComparingTo("3.00");

        // Payment detail & refund checks.
        UUID paymentId = jdbcTemplate.queryForObject(
                "SELECT id FROM payment_intents WHERE order_id = ?", UUID.class, ORDER_ID);
        assertThat(call(HttpMethod.GET, "/api/payments/" + paymentId, null, OTHER_BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/payments/" + paymentId, null, BUYER, TestUserRole.BUYER)
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        // Over-refund -> 422; valid partial refund -> 200 + payment.refunded.v1.
        assertThat(call(HttpMethod.POST, "/api/payments/" + paymentId + "/refund",
                Map.of("amount", 99.00, "reason", "Too much"), ADMIN, TestUserRole.ADMIN).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.POST, "/api/payments/" + paymentId + "/refund",
                Map.of("amount", 10.00, "reason", "Partial"), ADMIN, TestUserRole.ADMIN).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        Integer refundedOutbox = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE event_type = 'payment.refunded.v1'", Integer.class);
        assertThat(refundedOutbox).isEqualTo(1);
    }

    @Test
    void concurrentSettleProducesSingleEventAndExpiryPublishesFailed() throws Exception {
        ResponseEntity<JsonNode> internal = callInternal(
                "/internal/payments",
                Map.of("orderId", ORDER_ID, "orderNumber", "KC-261221-INT001",
                        "buyerId", BUYER, "amount", new BigDecimal("25.00")));
        assertThat(internal.getStatusCode()).isEqualTo(HttpStatus.OK);
        String tranId = internal.getBody().path("tranId").asText();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Void> settleTask = () -> {
                ready.countDown();
                go.await();
                paymentService.settleByTranId(tranId, "{\"concurrent\":true}");
                return null;
            };
            Future<Void> f1 = pool.submit(settleTask);
            Future<Void> f2 = pool.submit(settleTask);
            ready.await();
            go.countDown();
            f1.get();
            f2.get();
        } finally {
            pool.shutdownNow();
        }

        Integer succeededOutbox = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE event_type = 'payment.succeeded.v1'", Integer.class);
        assertThat(succeededOutbox).isEqualTo(1);

        // Stale PENDING intent expires and emits payment.failed.v1.
        UUID staleOrder = UUID.randomUUID();
        UUID staleIntent = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO payment_intents (id, order_id, buyer_id, idempotency_key, amount, currency, method, status, expires_at)
                VALUES (?, ?, ?, ?, 15.00, 'USD', 'ABA_PAYWAY', 'PENDING', now() - interval '5 minutes')
                """, staleIntent, staleOrder, BUYER, "order:" + staleOrder);

        int expired = expiryAndReconciliation.expireStaleIntents();
        assertThat(expired).isEqualTo(1);
        Integer failedOutbox = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE event_type = 'payment.failed.v1'", Integer.class);
        assertThat(failedOutbox).isEqualTo(1);

        // order.cancelled.v1 consumer marks a pending intent FAILED idempotently.
        UUID cancelOrder = UUID.randomUUID();
        UUID cancelIntent = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO payment_intents (id, order_id, buyer_id, idempotency_key, amount, currency, method, status)
                VALUES (?, ?, ?, ?, 15.00, 'USD', 'ABA_PAYWAY', 'PENDING')
                """, cancelIntent, cancelOrder, BUYER, "order:" + cancelOrder);

        EventEnvelope envelope = new EventEnvelope(
                UUID.randomUUID(), "order.cancelled.v1", "order-service", "order/" + cancelOrder,
                Instant.now(), null, null, 1, EventJson.toData(Map.of("orderId", cancelOrder)));
        Message msg = MessageBuilder.withBody(EventJson.write(envelope).getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .build();
        rabbitTemplate.send(EventTopology.EVENTS_EXCHANGE, "order.cancelled.v1", msg);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            String status = jdbcTemplate.queryForObject(
                    "SELECT status FROM payment_intents WHERE id = ?", String.class, cancelIntent);
            assertThat(status).isEqualTo("FAILED");
        });
    }

    @Test
    void slidePaymentSettlesOnceAndPublishesSlideIdWithoutOrderId() {
        UUID slideId = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        Map<String, Object> body = Map.of("slideId", slideId, "sellerUserId", seller,
                "amount", new BigDecimal("9.00"), "title", "Silk week");

        ResponseEntity<JsonNode> invalid = callInternal("/internal/payments/slides",
                Map.of("slideId", slideId, "sellerUserId", seller, "amount", BigDecimal.ZERO));
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // A declined first attempt leaves the intent retryable.
        ResponseEntity<JsonNode> first = callInternal("/internal/payments/slides", body);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody().has("qrImage")).as("A-15: no base64 QR image").isFalse();
        paymentService.markFailedByTranId(first.getBody().path("tranId").asText(), "declined");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM payment_intents WHERE promotion_slide_id = ?", String.class, slideId))
                .isEqualTo("FAILED");

        ResponseEntity<JsonNode> second = callInternal("/internal/payments/slides", body);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode qr = second.getBody();
        assertThat(qr.path("paymentId").asText()).isEqualTo(first.getBody().path("paymentId").asText());
        assertThat(qr.path("amount").decimalValue()).isEqualByComparingTo("9.00");
        assertThat(qr.path("qrString").asText()).isEqualTo("000201010212");
        String tranId = qr.path("tranId").asText();

        paymentService.settleByTranId(tranId, "{}");
        paymentService.settleByTranId(tranId, "{}");

        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM payment_intents WHERE promotion_slide_id = ?", Integer.class, slideId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM payment_intents WHERE promotion_slide_id = ?", String.class, slideId))
                .isEqualTo("PAID");
        List<String> payloads = jdbcTemplate.queryForList(
                "SELECT payload::text FROM outbox_events WHERE event_type = 'payment.succeeded.v1'", String.class);
        assertThat(payloads).hasSize(1);
        assertThat(payloads.get(0)).contains(slideId.toString()).doesNotContain("orderId");

        ResponseEntity<JsonNode> again = callInternal("/internal/payments/slides", body);
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(again.getBody().at("/error/code").asText()).isEqualTo("ALREADY_PAID");
    }

    @Test
    void posKhqrRecordsBakongConfirmsByHandAndScopesByStore() {
        UUID store = UUID.randomUUID();
        UUID otherStore = UUID.randomUUID();
        Map<String, Object> bakong = Map.of("storeId", store, "mode", "BAKONG",
                "tranId", "POS-BK-001", "amount", new BigDecimal("12.50"), "qrString", "00020101021229");

        ResponseEntity<JsonNode> invalid = callInternal(HttpMethod.POST, "/internal/payments/pos-khqr",
                Map.of("storeId", store, "mode", "CARD", "amount", new BigDecimal("1.00")));
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        ResponseEntity<JsonNode> noQr = callInternal(HttpMethod.POST, "/internal/payments/pos-khqr",
                Map.of("storeId", store, "mode", "BAKONG", "amount", new BigDecimal("1.00")));
        assertThat(noQr.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<JsonNode> created = callInternal(HttpMethod.POST, "/internal/payments/pos-khqr", bakong);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody().path("status").asText()).isEqualTo("PENDING");
        assertThat(created.getBody().path("amount").decimalValue()).isEqualByComparingTo("12.50");
        assertThat(created.getBody().has("qrImage")).as("A-15").isFalse();

        assertThat(callInternal(HttpMethod.GET, "/internal/payments/pos-khqr/POS-BK-001?storeId=" + otherStore, null)
                .getStatusCode()).as("A-7: another store's KHQR").isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(callInternal(HttpMethod.POST, "/internal/payments/pos-khqr/POS-BK-001/confirm",
                Map.of("storeId", otherStore, "source", "MANUAL")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(callInternal(HttpMethod.POST, "/internal/payments/pos-khqr/POS-BK-001/confirm",
                Map.of("storeId", store, "source", "GATEWAY")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        ResponseEntity<JsonNode> pending = callInternal(HttpMethod.GET, "/internal/payments/pos-khqr/POS-BK-001?storeId=" + store, null);
        assertThat(pending.getBody().path("status").asText()).as("Bakong is never checked with PayWay").isEqualTo("PENDING");

        ResponseEntity<JsonNode> confirmed = callInternal(HttpMethod.POST, "/internal/payments/pos-khqr/POS-BK-001/confirm",
                Map.of("storeId", store, "source", "MANUAL"));
        assertThat(confirmed.getBody().path("status").asText()).isEqualTo("PAID");
        assertThat(callInternal(HttpMethod.POST, "/internal/payments/pos-khqr/POS-BK-001/confirm",
                Map.of("storeId", store, "source", "SIMULATED")).getBody().path("status").asText())
                .as("idempotent").isEqualTo("PAID");
        assertThat(jdbcTemplate.queryForObject("SELECT confirmed_by FROM pos_khqr_transactions WHERE tran_id = 'POS-BK-001'",
                String.class)).isEqualTo("MANUAL");

        jdbcTemplate.update("UPDATE pos_khqr_transactions SET status = 'EXPIRED', confirmed_by = NULL, paid_at = NULL");
        ResponseEntity<JsonNode> expired = callInternal(HttpMethod.POST, "/internal/payments/pos-khqr/POS-BK-001/confirm",
                Map.of("storeId", store, "source", "MANUAL"));
        assertThat(expired.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(expired.getBody().at("/error/code").asText()).isEqualTo("KHQR_EXPIRED");
    }

    @Test
    void posKhqrPaywayIsSettledByPaywayNotByHand() {
        UUID store = UUID.randomUUID();
        Map<String, Object> payway = Map.of("storeId", store, "mode", "PAYWAY", "amount", new BigDecimal("8.00"),
                "label", "In-Store POS Sale");

        checkStatusJson.set("{\"status\":{\"code\":\"00\"},\"data\":{\"payment_status_code\":2}}");
        ResponseEntity<JsonNode> created = callInternal(HttpMethod.POST, "/internal/payments/pos-khqr", payway);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        String tranId = created.getBody().path("tranId").asText();
        assertThat(created.getBody().path("qrString").asText()).isEqualTo("000201010212");
        assertThat(created.getBody().path("deeplink").asText()).isEqualTo("abapay://pay/123");
        assertThat(created.getBody().path("mode").asText()).isEqualTo("PAYWAY");

        ResponseEntity<JsonNode> manual = callInternal(HttpMethod.POST, "/internal/payments/pos-khqr/" + tranId + "/confirm",
                Map.of("storeId", store, "source", "MANUAL"));
        assertThat(manual.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(manual.getBody().at("/error/code").asText()).isEqualTo("ILLEGAL_TRANSITION");

        String path = "/internal/payments/pos-khqr/" + tranId + "?storeId=" + store;
        assertThat(callInternal(HttpMethod.GET, path, null).getBody().path("status").asText()).isEqualTo("PENDING");

        checkStatusJson.set("{\"status\":{\"code\":\"00\"},\"data\":{\"payment_status_code\":0}}");
        ResponseEntity<JsonNode> paid = callInternal(HttpMethod.GET, path, null);
        assertThat(paid.getBody().path("status").asText()).isEqualTo("PAID");
        assertThat(paid.getBody().path("paidAt").isNull()).isFalse();
        assertThat(jdbcTemplate.queryForObject("SELECT confirmed_by FROM pos_khqr_transactions WHERE tran_id = ?",
                String.class, tranId)).isEqualTo("GATEWAY");

        // A declined or abandoned PayWay KHQR expires.
        ResponseEntity<JsonNode> second = callInternal(HttpMethod.POST, "/internal/payments/pos-khqr", payway);
        checkStatusJson.set("{\"status\":{\"code\":\"00\"},\"data\":{\"payment_status_code\":3}}");
        assertThat(callInternal(HttpMethod.GET, "/internal/payments/pos-khqr/" + second.getBody().path("tranId").asText()
                + "?storeId=" + store, null).getBody().path("status").asText()).isEqualTo("EXPIRED");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM outbox_events", Integer.class))
                .as("POS KHQR publishes nothing; pos-service owns the sale").isZero();
    }

    @Test
    void callbackIsCheckedAgainstAbasHeaderSignatureAndSurvivesALookupOutage() {
        String tranId = checkoutOrder();
        // As ABA sends it: no hash in the body, the signature over the values in the order of their keys.
        Map<String, Object> body = Map.of("tran_id", tranId, "apv", "654321", "status", "0");
        String signature = PaywaySigner.hmacSha512Base64("654321" + "0" + tranId, PAYWAY_KEY);

        ResponseEntity<JsonNode> forged = callback(Map.of("tran_id", tranId, "apv", "654322", "status", "0"), signature);
        assertThat(forged.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(forged.getBody().at("/error/code").asText()).isEqualTo("SIGNATURE_INVALID");
        assertThat(intentStatus()).isEqualTo("PENDING");

        // PayWay takes the payment but its lookup fails: still 200 (§20.5), and nothing is settled or lost.
        checkStatusJson.set("{\"status\":{\"code\":\"99\",\"message\":\"Unavailable\"}}");
        assertThat(callback(body, signature).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(intentStatus()).isEqualTo("PENDING");

        checkStatusJson.set(PAID);
        assertThat(callback(body, signature).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(intentStatus()).isEqualTo("PAID");
        assertThat(eventCount("payment.succeeded.v1")).isEqualTo(1);
    }

    @Test
    void anOrderPaidWithoutACallbackIsSettledInsteadOfCancelled() {
        String tranId = checkoutOrder();
        jdbcTemplate.update("UPDATE payment_intents SET expires_at = now() - interval '5 minutes'");

        // PayWay cannot be asked: nobody knows whether the buyer paid, so the order must not be cancelled.
        checkStatusJson.set("{\"status\":{\"code\":\"99\",\"message\":\"Unavailable\"}}");
        assertThat(expiryAndReconciliation.expireStaleIntents()).isZero();
        assertThat(intentStatus()).isEqualTo("PENDING");

        checkStatusJson.set(PAID);
        assertThat(expiryAndReconciliation.expireStaleIntents()).isZero();
        assertThat(intentStatus()).isEqualTo("PAID");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM payway_transactions WHERE tran_id = ?", String.class, tranId))
                .isEqualTo("PAID");
        assertThat(eventCount("payment.succeeded.v1")).isEqualTo(1);
        assertThat(eventCount("payment.failed.v1")).isZero();
        assertThat(markPaidCalls.get()).isEqualTo(1);
    }

    @Test
    void anUnpaidOrderExpiresAfterPaywayWasAsked() {
        checkoutOrder();
        checkStatusJson.set("{\"status\":{\"code\":\"00\"},\"data\":{\"payment_status_code\":2}}");

        jdbcTemplate.update("UPDATE payment_intents SET expires_at = now() - interval '1 minute'");
        assertThat(expiryAndReconciliation.expireStaleIntents()).as("a last-second payment may still arrive").isZero();

        jdbcTemplate.update("UPDATE payment_intents SET expires_at = now() - interval '5 minutes'");
        assertThat(expiryAndReconciliation.expireStaleIntents()).isEqualTo(1);
        assertThat(intentStatus()).isEqualTo("EXPIRED");
        assertThat(eventCount("payment.failed.v1")).isEqualTo(1);
    }

    private String checkoutOrder() {
        return call(HttpMethod.POST, "/api/payments/aba-payway/checkout", Map.of("orderId", ORDER_ID), BUYER, TestUserRole.BUYER)
                .getBody().path("tranId").asText();
    }

    private ResponseEntity<JsonNode> callback(Map<String, Object> body, String signature) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-PayWay-HMAC-SHA512", signature);
        return http.exchange("/api/payments/aba-payway/callback", HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private String intentStatus() {
        return jdbcTemplate.queryForObject("SELECT status FROM payment_intents WHERE order_id = ?", String.class, ORDER_ID);
    }

    private Integer eventCount(String type) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type = ?", Integer.class, type);
    }

    private ResponseEntity<JsonNode> call(
            HttpMethod method, String path, Object body, UUID userId, TestUserRole role) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(userId, role, 1)));
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> callInternal(String path, Object body) {
        return callInternal(HttpMethod.POST, path, body);
    }

    private ResponseEntity<JsonNode> callInternal(HttpMethod method, String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(ServiceTokens.HEADER,
                new ServiceTokens("order-service", SERVICE_TOKEN_SECRET, Clock.systemUTC()).mint("payment-service"));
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
