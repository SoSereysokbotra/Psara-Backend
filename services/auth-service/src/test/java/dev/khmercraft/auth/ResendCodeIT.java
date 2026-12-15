package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code POST /auth/resend-code} (spec §20.1, §9 row 12, BR-54): always {@code 200 {message}}, a
 * fresh six-digit code that replaces the previous one, and no disclosure of whether the account
 * exists — the missing route fixed alongside P1-T16 (BUG-008).
 */
class ResendCodeIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void resendIssuesAFreshCodeThatReplacesThePreviousOne() {
        String email = uniqueEmail("resend");
        assertThat(register(email).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID userId = userId(email);
        String firstCode = latestCode(userId);

        ResponseEntity<Map> response = http.postForEntity("/auth/resend-code", emailBody(email), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsKey("message");
        assertThat(codeCount(userId)).isEqualTo(2);
        assertThat(emailEventCount(userId)).isEqualTo(2);
        String secondCode = latestCode(userId);
        assertThat(secondCode).isNotEqualTo(firstCode).matches("\\d{6}");

        // The newest code is the only one verification accepts: the earlier code is replaced.
        assertThat(verify(email, firstCode).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ResponseEntity<Map> verified = verify(email, secondCode);
        assertThat(verified.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(verified.getHeaders().get(HttpHeaders.SET_COOKIE)).hasSize(2);
    }

    @Test
    void unknownEmailAlwaysAnswersTheSameWithoutIssuingAnything() {
        String email = uniqueEmail("resend-unknown");

        ResponseEntity<Map> response = http.postForEntity("/auth/resend-code", emailBody(email), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsKey("message");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM users WHERE email = ?", Integer.class, email)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE payload ->> 'to' = ?", Integer.class, email)).isZero();
    }

    @Test
    void verifiedAccountsGetNoNewCode() {
        String email = uniqueEmail("resend-verified");
        assertThat(register(email).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID userId = userId(email);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE id = ?", userId);

        ResponseEntity<Map> response = http.postForEntity("/auth/resend-code", emailBody(email), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(codeCount(userId)).isEqualTo(1);
        assertThat(emailEventCount(userId)).isEqualTo(1);
    }

    @Test
    void validationAndAliasesFollowTheOtherPublicAuthRoutes() {
        ResponseEntity<Map> missing = http.postForEntity("/auth/resend-code", Map.of(), Map.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        Map<String, Object> unknownField = emailBody(uniqueEmail("resend-strict"));
        unknownField.put("role", "ADMIN");
        assertThat(http.postForEntity("/auth/resend-code", unknownField, Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        String email = uniqueEmail("resend-alias");
        assertThat(register(email).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(http.postForEntity("/api/auth/resend-code", emailBody(email), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(http.postForEntity("/api/v1/auth/resend-code", emailBody(email), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<Map> register(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Sokha");
        body.put("email", email);
        body.put("password", PASSWORD);
        body.put("confirmPassword", PASSWORD);
        return http.postForEntity("/auth/register", body, Map.class);
    }

    private ResponseEntity<Map> verify(String email, String code) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("code", code);
        return http.postForEntity("/auth/verify-email", body, Map.class);
    }

    private UUID userId(String email) {
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
    }

    private int codeCount(UUID userId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM email_verification_codes WHERE user_id = ?", Integer.class, userId);
    }

    private int emailEventCount(UUID userId) {
        return jdbcTemplate.queryForObject("""
                SELECT count(*) FROM outbox_events
                WHERE aggregate_id = ? AND payload ->> 'template' = 'verify-email'
                """, Integer.class, userId);
    }

    private String latestCode(UUID userId) {
        return jdbcTemplate.queryForObject("""
                SELECT payload #>> '{variables,code}' FROM outbox_events
                WHERE aggregate_id = ? AND payload ->> 'template' = 'verify-email'
                ORDER BY occurred_at DESC, id DESC LIMIT 1
                """, String.class, userId);
    }

    private static Map<String, Object> emailBody(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        return body;
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
    }
}
