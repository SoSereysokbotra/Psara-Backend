package dev.khmercraft.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.payment.service.PaymentExpiryAndReconciliationService;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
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

class SubscriptionFlowIT extends AbstractIntegrationTest {

    private static final UUID SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000401");
    private static final UUID OTHER_SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000402");
    private static final UUID ADMIN = UUID.fromString("018f0000-0000-7000-8000-000000000999");
    private static final UUID STORE_ID = UUID.fromString("018f0000-0000-7000-8000-000000000301");

    private static HttpServer upstream;
    private static final AtomicInteger paymentStatusCode = new AtomicInteger();

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PaymentExpiryAndReconciliationService expiry;

    @BeforeAll
    static void startMockUpstreams() throws IOException {
        upstream = HttpServer.create(new InetSocketAddress(0), 0);
        upstream.createContext("/api/payment-gateway/v1/payments/purchase", exchange -> respond(exchange, 200, """
                {"status":{"code":"00","message":"Success"},
                 "qrImage":"data:image/png;base64,iVBOR",
                 "qrString":"000201010212",
                 "abapay_deeplink":"abapay://pay/sub"}
                """));
        upstream.createContext("/api/payment-gateway/v1/payments/check-transaction-2", exchange -> respond(exchange, 200,
                "{\"status\":{\"code\":\"00\"},\"data\":{\"payment_status_code\":" + paymentStatusCode.get() + "}}"));
        upstream.createContext("/internal/stores/", exchange -> respond(exchange, 200, """
                {"id":"%s","name":"Angkor Silk Studio","slug":"angkor-silk","ownerId":"%s"}
                """.formatted(STORE_ID, SELLER)));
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
        registry.add("khmercraft.payment.payway.api-key", () -> "test-payway-secret-key");
        registry.add("khmercraft.payment.order-uri", () -> baseUrl);
        registry.add("khmercraft.payment.store-uri", () -> baseUrl);
    }

    @AfterEach
    void cleanDb() {
        paymentStatusCode.set(0);
        jdbcTemplate.update("DELETE FROM outbox_events");
        jdbcTemplate.update("DELETE FROM payway_transactions");
        jdbcTemplate.update("DELETE FROM subscription_payments");
        jdbcTemplate.update("DELETE FROM store_subscriptions");
    }

    @Test
    void subscriptionCheckoutRenewalEntitlementDowngradeAndDevGatingWork() {
        // PAY-7: server prices 12.00 / 29.00, 30 days.
        ResponseEntity<JsonNode> plans = call(
                HttpMethod.GET, "/api/subscriptions/plans", null, SELLER, TestUserRole.SELLER);
        assertThat(plans.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(plans.getBody().at("/plans/0/amount").decimalValue()).isEqualByComparingTo("12.00");
        assertThat(plans.getBody().at("/plans/1/amount").decimalValue()).isEqualByComparingTo("29.00");

        // Foreign seller -> 404 STORE_NOT_FOUND.
        assertThat(call(HttpMethod.POST, "/api/subscriptions/checkout",
                Map.of("storeId", STORE_ID, "plan", "STANDARD"), OTHER_SELLER, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        // Checkout STANDARD (12.00).
        ResponseEntity<JsonNode> checkout1 = call(
                HttpMethod.POST, "/api/subscriptions/checkout",
                Map.of("storeId", STORE_ID, "plan", "STANDARD"), SELLER, TestUserRole.SELLER);
        assertThat(checkout1.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(checkout1.getBody().path("amount").decimalValue()).isEqualByComparingTo("12.00");
        assertThat(checkout1.getBody().path("planLabel").asText()).isEqualTo("Growth");
        UUID paymentId1 = UUID.fromString(checkout1.getBody().path("paymentId").asText());

        // PAY-8: poll settles PAID, activates STANDARD + expiresAt, emits subscription.paid.v1.
        ResponseEntity<JsonNode> status1 = call(
                HttpMethod.GET, "/api/subscriptions/payments/" + paymentId1 + "/status",
                null, SELLER, TestUserRole.SELLER);
        assertThat(status1.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(status1.getBody().path("status").asText()).isEqualTo("PAID");

        ResponseEntity<JsonNode> sub1 = call(
                HttpMethod.GET, "/api/subscriptions/" + STORE_ID, null, SELLER, TestUserRole.SELLER);
        assertThat(sub1.getBody().path("effectivePlan").asText()).isEqualTo("STANDARD");
        assertThat(sub1.getBody().path("active").asBoolean()).isTrue();
        Instant firstExpiry = Instant.parse(sub1.getBody().path("expiresAt").asText());

        // PAY-10: renewal adds 30 days to existing expiry.
        ResponseEntity<JsonNode> checkout2 = call(
                HttpMethod.POST, "/api/subscriptions/checkout",
                Map.of("storeId", STORE_ID, "plan", "PREMIUM"), SELLER, TestUserRole.SELLER);
        UUID paymentId2 = UUID.fromString(checkout2.getBody().path("paymentId").asText());
        call(HttpMethod.GET, "/api/subscriptions/payments/" + paymentId2 + "/status",
                null, SELLER, TestUserRole.SELLER);

        ResponseEntity<JsonNode> sub2 = call(
                HttpMethod.GET, "/api/subscriptions/" + STORE_ID, null, SELLER, TestUserRole.SELLER);
        assertThat(sub2.getBody().path("effectivePlan").asText()).isEqualTo("PREMIUM");
        Instant secondExpiry = Instant.parse(sub2.getBody().path("expiresAt").asText());
        assertThat(secondExpiry).isAfter(firstExpiry.plusSeconds(29 * 86400L));

        // Billing history & admin view.
        assertThat(call(HttpMethod.GET, "/api/subscriptions/" + STORE_ID + "/payments",
                null, SELLER, TestUserRole.SELLER).getBody().path("total").asInt()).isEqualTo(2);
        assertThat(call(HttpMethod.GET, "/api/admin/subscription-payments",
                null, ADMIN, TestUserRole.ADMIN).getBody().path("total").asInt()).isEqualTo(2);

        // PAY-9: lapsed store reads STARTER without a scheduler.
        jdbcTemplate.update(
                "UPDATE store_subscriptions SET expires_at = now() - interval '1 day' WHERE store_id = ?", STORE_ID);
        ResponseEntity<JsonNode> lapsed = call(
                HttpMethod.GET, "/api/subscriptions/" + STORE_ID, null, SELLER, TestUserRole.SELLER);
        assertThat(lapsed.getBody().path("effectivePlan").asText()).isEqualTo("STARTER");
        assertThat(lapsed.getBody().path("active").asBoolean()).isFalse();

        // Upgrade to paid plan via /upgrade -> 400 PAYMENT_REQUIRED; STARTER downgrade -> 200.
        assertThat(call(HttpMethod.POST, "/api/subscriptions/upgrade",
                Map.of("storeId", STORE_ID, "plan", "PREMIUM"), SELLER, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/subscriptions/upgrade",
                Map.of("storeId", STORE_ID, "plan", "STARTER"), SELLER, TestUserRole.SELLER).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        // Dev-only simulate endpoint is absent (404) under test profile.
        assertThat(call(HttpMethod.POST, "/api/subscriptions/payments/" + paymentId1 + "/simulate",
                null, SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void aPlanPaidWithoutACallbackIsGrantedAndAnAbandonedOneEnds() {
        checkoutPlan("STANDARD");
        assertThat(expiry.expireStaleSubscriptionPayments()).as("the QR can still be paid").isZero();

        jdbcTemplate.update("UPDATE subscription_payments SET created_at = now() - interval '40 minutes'");
        assertThat(expiry.expireStaleSubscriptionPayments()).isZero();
        assertThat(effectivePlan()).isEqualTo("STANDARD");

        checkoutPlan("PREMIUM");
        paymentStatusCode.set(2);
        jdbcTemplate.update("UPDATE subscription_payments SET created_at = now() - interval '40 minutes' WHERE status = 'PENDING'");
        assertThat(expiry.expireStaleSubscriptionPayments()).isEqualTo(1);
        assertThat(expiry.expireStaleSubscriptionPayments()).as("asked only once").isZero();
        assertThat(effectivePlan()).as("an abandoned QR grants nothing (BR-32)").isEqualTo("STANDARD");
    }

    private void checkoutPlan(String plan) {
        assertThat(call(HttpMethod.POST, "/api/subscriptions/checkout", Map.of("storeId", STORE_ID, "plan", plan),
                SELLER, TestUserRole.SELLER).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private String effectivePlan() {
        return call(HttpMethod.GET, "/api/subscriptions/" + STORE_ID, null, SELLER, TestUserRole.SELLER)
                .getBody().path("effectivePlan").asText();
    }

    private ResponseEntity<JsonNode> call(
            HttpMethod method, String path, Object body, UUID userId, TestUserRole role) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(userId, role, 1)));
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
