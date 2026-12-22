package dev.khmercraft.promotion;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.khmercraft.security.ServiceTokens;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.time.Clock;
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
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** Slide counts for admin-service's overview (P12-T12): waiting for review, and approved slides running now. */
@TestPropertySource(properties = "khmercraft.promotion.payment-service-uri=http://127.0.0.1:1")
class InternalAdminPromotionIT extends AbstractIntegrationTest {

    private static final ServiceTokens ADMIN_SIDE =
            new ServiceTokens("admin-service", SERVICE_TOKEN_SECRET, Clock.systemUTC());

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbc;

    /** Before as well as after: another class's leftover slides would change the counts (failsafe order differs by OS). */
    @BeforeEach
    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM promotion_audit");
        jdbc.update("DELETE FROM promotion_slides");
    }

    @Test
    void countsPendingSlidesAndApprovedSlidesRunningNow() {
        slide("PENDING_APPROVAL", "now()", "now() + interval '5 days'");
        slide("PENDING_APPROVAL", "now() + interval '1 day'", "now() + interval '5 days'");
        slide("APPROVED", "now() - interval '1 day'", "now() + interval '5 days'");
        slide("APPROVED", "now() + interval '2 days'", "now() + interval '5 days'");
        slide("APPROVED", "now() - interval '9 days'", "now() - interval '1 day'");
        slide("PAUSED", "now() - interval '1 day'", "now() + interval '5 days'");

        ResponseEntity<JsonNode> stats = stats(ADMIN_SIDE.mint("promotion-service"));

        assertThat(stats.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(stats.getBody().toString()).isEqualTo("{\"pending\":2,\"live\":1}");
        assertThat(stats(null).getStatusCode()).isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
    }

    private void slide(String status, String start, String end) {
        jdbc.update("INSERT INTO promotion_slides (id, store_id, store_name, seller_user_id, title, target_id, target_url, "
                + "start_date, end_date, days, status) VALUES (?, gen_random_uuid(), 'Store', gen_random_uuid(), 'Slide', "
                + "'x', '/stores/x', " + start + ", " + end + ", 5, ?)", UUID.randomUUID(), status);
    }

    private ResponseEntity<JsonNode> stats(String token) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.set(ServiceTokens.HEADER, token);
        }
        return http.exchange("/internal/admin/slide-stats", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
    }
}
