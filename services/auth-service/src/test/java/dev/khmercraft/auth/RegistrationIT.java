package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** AUTH-1 (no session on register), AUTH-2 (case-insensitive duplicate) and AUTH-3 (weak password), spec §20.1. */
class RegistrationIT extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void registersAnUnverifiedBuyerIssuesTheCodeAndAppendsBothEvents() {
        String email = uniqueEmail("buyer");

        ResponseEntity<Map> response = http.postForEntity("/auth/register", body(email), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("email")).isEqualTo(email);
        assertThat(response.getBody().get("message")).isNotNull();
        // AUTH-1: registration must not start a session.
        assertThat(response.getBody()).doesNotContainKeys("token", "accessToken", "user");
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();

        UUID userId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE email = ?", UUID.class, email);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT role FROM users WHERE id = ?", String.class, userId))
                .isEqualTo("BUYER");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT email_verified FROM users WHERE id = ?", Boolean.class, userId))
                .isFalse();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT password_hash FROM users WHERE id = ?", String.class, userId))
                .startsWith("$2")
                .isNotEqualTo("Secret#123");

        String codeHash = jdbcTemplate.queryForObject(
                "SELECT code_hash FROM email_verification_codes WHERE user_id = ?", String.class, userId);
        assertThat(codeHash).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT expires_at > now() + interval '9 minutes'
                   AND expires_at < now() + interval '11 minutes'
                FROM email_verification_codes WHERE user_id = ?
                """, Boolean.class, userId)).isTrue();

        Map<String, Object> registered = jdbcTemplate.queryForMap("""
                SELECT payload ->> 'email' AS email, payload ->> 'role' AS role,
                       payload ->> 'name' AS name, payload ->> 'locale' AS locale
                FROM outbox_events WHERE aggregate_id = ? AND event_type = 'user.registered.v1'
                """, userId);
        assertThat(registered).containsEntry("email", email)
                .containsEntry("role", "BUYER")
                .containsEntry("name", "Sokha")
                .containsEntry("locale", "en");

        Map<String, Object> requested = jdbcTemplate.queryForMap("""
                SELECT payload ->> 'template' AS template, payload ->> 'to' AS to
                FROM outbox_events WHERE aggregate_id = ? AND event_type = 'email.requested.v1'
                """, userId);
        assertThat(requested).containsEntry("template", "verify-email").containsEntry("to", email);
    }

    @Test
    void duplicateEmailWithDifferentCaseReturnsEmailInUse() {
        String email = uniqueEmail("dupe");
        assertThat(http.postForEntity("/auth/register", body(email), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        ResponseEntity<Map> response =
                http.postForEntity("/auth/register", body(email.toUpperCase()), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(errorCode(response)).isEqualTo("EMAIL_IN_USE");
    }

    @Test
    void trimsAndLowerCasesTheStoredEmail() {
        String email = uniqueEmail("normalise");

        ResponseEntity<Map> response =
                http.postForEntity("/auth/register", body("  " + email.toUpperCase() + " "), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().get("email")).isEqualTo(email);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM users WHERE email = ?", Integer.class, email))
                .isEqualTo(1);
    }

    /** AUTH-3 (no digit) and the rest of BR-50: no upper-case letter, no lower-case letter, too short. */
    @ParameterizedTest
    @ValueSource(strings = {"NoDigitHere#", "alllowercase1", "ALLUPPERCASE1", "Short#1"})
    void weakPasswordIsRejectedWithValidationError(String password) {
        Map<String, Object> body = body(uniqueEmail("weak"));
        body.put("password", password);
        body.put("confirmPassword", password);

        ResponseEntity<Map> response = http.postForEntity("/auth/register", body, Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(response)).isEqualTo("VALIDATION_ERROR");
        assertThat(fieldErrors(response)).containsKey("password");
    }

    @Test
    void mismatchedConfirmationIsRejectedOnConfirmPassword() {
        Map<String, Object> body = body(uniqueEmail("mismatch"));
        body.put("confirmPassword", "Different#123");

        ResponseEntity<Map> response = http.postForEntity("/auth/register", body, Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(fieldErrors(response)).containsKey("confirmPassword");
    }

    @Test
    void unknownFieldIsRejectedByTheStrictSchema() {
        Map<String, Object> body = body(uniqueEmail("strict"));
        body.put("role", "ADMIN");

        ResponseEntity<Map> response = http.postForEntity("/auth/register", body, Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(response)).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void legacyApiPrefixMountsTheSameHandler() {
        ResponseEntity<Map> response =
                http.postForEntity("/api/auth/register", body(uniqueEmail("legacy")), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
    }

    private static Map<String, Object> body(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Sokha");
        body.put("email", email);
        body.put("password", "Secret#123");
        body.put("confirmPassword", "Secret#123");
        body.put("phone", "012345678");
        return body;
    }

    @SuppressWarnings("unchecked")
    private static String errorCode(ResponseEntity<Map> response) {
        assertThat(response.getBody()).isNotNull();
        Map<String, Object> error = (Map<String, Object>) response.getBody().get("error");
        return String.valueOf(error.get("code"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fieldErrors(ResponseEntity<Map> response) {
        Map<String, Object> error = (Map<String, Object>) response.getBody().get("error");
        Object details = error.get("details");
        return details == null ? Map.of() : (Map<String, Object>) details;
    }

}
