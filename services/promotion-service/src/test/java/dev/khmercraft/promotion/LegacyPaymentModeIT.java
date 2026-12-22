package dev.khmercraft.promotion;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.util.UUID;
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
import org.springframework.test.context.TestPropertySource;

/**
 * The non-production legacy shortcut (Q-09): {@code pay} marks the slide paid without charging.
 * Only with {@code khmercraft.promotion.slide-payment=LEGACY_NO_CHARGE}; production uses PAYWAY.
 */
@TestPropertySource(properties = {
    "khmercraft.promotion.slide-payment=LEGACY_NO_CHARGE",
    "khmercraft.promotion.payment-service-uri=http://127.0.0.1:1",
})
class LegacyPaymentModeIT extends AbstractIntegrationTest {

    private static final UUID SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000b11");
    private static final UUID OTHER_SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000b12");

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("LEGACY_NO_CHARGE: pay flips isPaid and stamps paidAt, as legacy did, without calling payment-service")
    void legacyPayMarksPaidWithoutCharging() {
        UUID slide = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO promotion_slides (id, store_id, store_name, seller_user_id, title, target_id, target_url,
                start_date, end_date, days, free_days, billable_days, daily_rate, total_price, is_paid, status)
                VALUES (?, ?, 'Store', ?, 'Paid slide', 'x', '/stores/x', now(), now() + interval '10 days', 10, 7, 3, 3,
                9.00, FALSE, 'PENDING_APPROVAL')
                """, slide, UUID.randomUUID(), SELLER);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(SELLER, TestUserRole.SELLER, 1)));
        ResponseEntity<JsonNode> paid = http.exchange("/api/promotions/slides/" + slide + "/pay", HttpMethod.POST,
                new HttpEntity<>(null, headers), JsonNode.class);

        assertThat(paid.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(paid.getBody().path("isPaid").asBoolean()).isTrue();
        assertThat(paid.getBody().has("paidAt")).isTrue();
        assertThat(paid.getBody().has("payment")).isFalse();

        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(OTHER_SELLER, TestUserRole.SELLER, 1)));
        assertThat(http.exchange("/api/promotions/slides/" + slide + "/pay", HttpMethod.POST,
                new HttpEntity<>(null, headers), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
