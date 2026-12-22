package dev.khmercraft.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.khmercraft.messaging.EventJson;
import dev.khmercraft.security.ServiceTokens;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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

/** Subscription figures admin-service composes (P12-T12): revenue, month series, prices and per-store payments. */
class InternalAdminPaymentIT extends AbstractIntegrationTest {

    private static final ServiceTokens ADMIN_SIDE =
            new ServiceTokens("admin-service", SERVICE_TOKEN_SECRET, Clock.systemUTC());
    private static final UUID SILK = UUID.randomUUID();
    private static final UUID CLAY = UUID.randomUUID();

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbc;

    /** Before as well as after: another class's leftovers would change the totals (failsafe order differs by OS). */
    @BeforeEach
    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM payway_transactions");
        jdbc.update("DELETE FROM subscription_payments");
        jdbc.update("DELETE FROM outbox_events");
        jdbc.update("UPDATE plan_prices SET amount = CASE plan WHEN 'STANDARD' THEN 12.00 ELSE 29.00 END");
    }

    @Test
    void planPricesAreReadAndChangedForTheNamedAdminWithAnAuditEvent() {
        String token = ADMIN_SIDE.mint("payment-service");
        UUID admin = UUID.randomUUID();

        JsonNode read = call(HttpMethod.GET, "/internal/admin/plan-prices", null, token).getBody();
        assertThat(read.at("/planPrices/STANDARD").decimalValue()).isEqualByComparingTo("12.00");
        assertThat(read.at("/planPrices/PREMIUM").decimalValue()).isEqualByComparingTo("29.00");

        HttpHeaders origin = new HttpHeaders();
        origin.set("X-Forwarded-For", "203.0.113.7");
        origin.set(HttpHeaders.USER_AGENT, "AdminBrowser/1.0");
        ResponseEntity<JsonNode> changed = call(HttpMethod.PUT, "/internal/admin/plan-prices",
                Map.of("actorUserId", admin, "planPrices", Map.of("STANDARD", 15.005)), token, origin);
        assertThat(changed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(changed.getBody().at("/planPrices/STANDARD").decimalValue()).isEqualByComparingTo("15.01");
        assertThat(jdbc.queryForObject("SELECT amount FROM plan_prices WHERE plan = 'STANDARD'", BigDecimal.class))
                .isEqualByComparingTo("15.01");
        JsonNode audit = EventJson.readTree(jdbc.queryForObject(
                "SELECT payload::text FROM outbox_events WHERE event_type = 'admin.action.performed.v1' "
                        + "AND aggregate_id = ?", String.class, admin));
        assertThat(audit.path("action").asText()).isEqualTo("PLAN_PRICES_UPDATED");
        assertThat(audit.path("entityType").asText()).isEqualTo("plan-prices");
        assertThat(audit.at("/before/STANDARD").asText()).isEqualTo("12.00");
        assertThat(audit.at("/after/STANDARD").asText()).isEqualTo("15.01");
        assertThat(audit.at("/after/PREMIUM").asText()).isEqualTo("29.00");
        assertThat(audit.path("ip").asText()).isEqualTo("203.0.113.7");
        assertThat(audit.path("userAgent").asText()).isEqualTo("AdminBrowser/1.0");

        // The same prices again change nothing and are not audited.
        call(HttpMethod.PUT, "/internal/admin/plan-prices",
                Map.of("actorUserId", admin, "planPrices", Map.of("STANDARD", 15.01)), token);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type = "
                + "'admin.action.performed.v1'", Long.class)).isEqualTo(1);

        ResponseEntity<JsonNode> invalid = call(HttpMethod.PUT, "/internal/admin/plan-prices",
                Map.of("actorUserId", admin, "planPrices", Map.of("STARTER", 5, "PREMIUM", 10001)), token);
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(invalid.getBody().at("/error/details/planPrices.STARTER").asText()).isNotBlank();
        assertThat(invalid.getBody().at("/error/details/planPrices.PREMIUM").asText()).isNotBlank();
        assertThat(call(HttpMethod.PUT, "/internal/admin/plan-prices", Map.of("planPrices", Map.of("STANDARD", 13)),
                token).getStatusCode()).as("no actor").isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/internal/admin/plan-prices", null, null).getStatusCode())
                .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
    }

    @Test
    void statsSumPaidRevenueCountPendingAndFailedAndSplitMonthsInTheMarketZone() {
        payment(SILK, "PAID", "12.00", "2026-10-31T17:30:00Z", "2026-10-31T17:30:00Z");
        payment(SILK, "PAID", "29.00", "2026-06-10T00:00:00Z", "2026-06-10T00:00:00Z");
        payment(CLAY, "PENDING", "12.00", "2026-11-10T00:00:00Z", null);
        payment(CLAY, "FAILED", "12.00", "2026-11-11T00:00:00Z", null);
        payment(CLAY, "FAILED", "12.00", "2026-10-01T00:00:00Z", null);

        JsonNode stats = call(HttpMethod.GET,
                "/internal/admin/subscription-stats?since=2026-10-31T17:00:00Z&seriesFrom=2026-05-31T17:00:00Z",
                null, ADMIN_SIDE.mint("payment-service")).getBody();

        assertThat(stats.path("allTime").decimalValue()).isEqualByComparingTo("41.00");
        assertThat(stats.path("thisMonth").decimalValue()).isEqualByComparingTo("12.00");
        assertThat(stats.path("pendingPayments").asLong()).isEqualTo(1);
        assertThat(stats.path("failedThisMonth").asLong()).isEqualTo(1);
        assertThat(stats.path("perMonth").findValuesAsText("month")).containsExactly("2026-06", "2026-11");
        assertThat(stats.at("/perMonth/1/total").decimalValue()).isEqualByComparingTo("12.00");
        assertThat(stats.at("/prices/STANDARD").decimalValue()).isEqualByComparingTo("12.00");
        assertThat(stats.at("/prices/PREMIUM").decimalValue()).isEqualByComparingTo("29.00");
    }

    @Test
    void perStorePaymentsTotalThePaidOnesAndNameTheNewestAttempt() {
        payment(SILK, "PAID", "12.00", "2026-09-01T00:00:00Z", "2026-09-01T00:05:00Z");
        payment(SILK, "PAID", "12.00", "2026-10-01T00:00:00Z", "2026-10-01T00:05:00Z");
        payment(SILK, "FAILED", "12.00", "2026-11-01T00:00:00Z", null);
        String token = ADMIN_SIDE.mint("payment-service");

        JsonNode answer = byStore(List.of(SILK, CLAY), token).getBody();
        assertThat(answer.at("/prices/PREMIUM").decimalValue()).isEqualByComparingTo("29.00");
        JsonNode stores = answer.path("stores");
        assertThat(stores).hasSize(1);
        JsonNode silk = stores.get(0);
        assertThat(silk.path("storeId").asText()).isEqualTo(SILK.toString());
        assertThat(silk.path("totalPaid").decimalValue()).isEqualByComparingTo("24.00");
        assertThat(silk.path("paidCount").asLong()).isEqualTo(2);
        assertThat(silk.path("lastPaidAt").asText()).startsWith("2026-10-01T00:05");
        assertThat(silk.path("lastAttemptStatus").asText()).isEqualTo("FAILED");
        assertThat(silk.path("lastAttemptAt").asText()).startsWith("2026-11-01");

        assertThat(byStore(List.of(), token).getBody().path("stores")).isEmpty();
        List<UUID> tooMany = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            tooMany.add(UUID.randomUUID());
        }
        assertThat(byStore(tooMany, token).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(byStore(List.of(SILK), null).getStatusCode())
                .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
    }

    private void payment(UUID store, String status, String amount, String createdAt, String paidAt) {
        jdbc.update("INSERT INTO subscription_payments (id, store_id, user_id, plan, amount, status, tran_id, paid_at, "
                + "created_at) VALUES (gen_random_uuid(), ?, gen_random_uuid(), 'STANDARD', ?::numeric, ?, ?, "
                + "?::timestamptz, ?::timestamptz)", store, amount, status,
                UUID.randomUUID().toString().substring(0, 18), paidAt, createdAt);
    }

    private ResponseEntity<JsonNode> byStore(List<UUID> stores, String token) {
        return call(HttpMethod.POST, "/internal/admin/subscription-stats/by-store", Map.of("storeIds", stores), token);
    }

    private ResponseEntity<JsonNode> call(HttpMethod method, String path, Object body, String token) {
        return call(method, path, body, token, new HttpHeaders());
    }

    private ResponseEntity<JsonNode> call(HttpMethod method, String path, Object body, String token,
            HttpHeaders headers) {
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.set(ServiceTokens.HEADER, token);
        }
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }
}
