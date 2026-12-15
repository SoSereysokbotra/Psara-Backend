package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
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

/**
 * Per-request token checks in auth-service (P1-T10): {@code ver} against {@code token_version}
 * ({@code 401 TOKEN_STALE}, AUTH-9 / BR-53) and the logout {@code jti} denylist, on the authenticated
 * {@code PATCH /auth/change-password}; public routes keep working with a stale token.
 */
class AccessTokenStatusIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** AUTH-9 through the reset path: every token from before the reset is stale. */
    @Test
    void aPasswordResetMakesEarlierAccessTokensStale() {
        String email = uniqueEmail("reset-stale");
        UUID userId = register(email);
        String access = loginAccessToken(email, PASSWORD);
        resetPassword(email, userId, "Fresh#4567");

        ResponseEntity<Map> response = changePassword(access, "Fresh#4567", "Other#7654");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(response)).isEqualTo("TOKEN_STALE");
    }

    /** BR-53: a version bump by any cause (suspension in T14) invalidates the token immediately. */
    @Test
    void aBumpedTokenVersionIsStaleOnTheVersionedPathToo() {
        String email = uniqueEmail("bump");
        UUID userId = register(email);
        String access = loginAccessToken(email, PASSWORD);
        jdbcTemplate.update("UPDATE users SET token_version = token_version + 1 WHERE id = ?", userId);

        ResponseEntity<Map> response = http.exchange(
                "/api/v1/auth/change-password", HttpMethod.PATCH,
                json(changeBody(PASSWORD, "Fresh#4567"), access), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getHeaders().getContentType().toString()).startsWith("application/problem+json");
        assertThat(String.valueOf(response.getBody().get("code"))).isEqualTo("TOKEN_STALE");
    }

    /** P1-T7's denylist is now enforced: a logged-out access token no longer authenticates. */
    @Test
    void aLoggedOutAccessTokenIsRejected() {
        String email = uniqueEmail("logged-out");
        UUID userId = register(email);
        String access = loginAccessToken(email, PASSWORD);
        HttpHeaders logoutHeaders = new HttpHeaders();
        logoutHeaders.setBearerAuth(access);
        assertThat(http.postForEntity("/auth/logout", new HttpEntity<>(logoutHeaders), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> response = changePassword(access, PASSWORD, "Fresh#4567");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(response)).isEqualTo("INVALID_CREDENTIALS");
        assertThat(jdbcTemplate.queryForObject("SELECT token_version FROM users WHERE id = ?", Integer.class, userId))
                .isZero();
    }

    @Test
    void aTokenForADeletedAccountIsStale() {
        String email = uniqueEmail("deleted");
        UUID userId = register(email);
        String access = loginAccessToken(email, PASSWORD);
        jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);

        ResponseEntity<Map> response = changePassword(access, PASSWORD, "Fresh#4567");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(response)).isEqualTo("TOKEN_STALE");
    }

    /** A stale cookie left in the browser must not block signing in again (permissive, Q-27). */
    @Test
    void aStaleTokenDoesNotBreakPublicRoutes() {
        String email = uniqueEmail("public-stale");
        UUID userId = register(email);
        String access = loginAccessToken(email, PASSWORD);
        jdbcTemplate.update("UPDATE users SET token_version = token_version + 1 WHERE id = ?", userId);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, "khmercraft_access=" + access);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", PASSWORD);
        ResponseEntity<Map> login = http.postForEntity("/auth/login", new HttpEntity<>(body, headers), Map.class);

        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aCurrentTokenIsAccepted() {
        String email = uniqueEmail("current");
        register(email);
        String access = loginAccessToken(email, PASSWORD);

        assertThat(changePassword(access, PASSWORD, "Fresh#4567").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private UUID register(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Sokha");
        body.put("email", email);
        body.put("password", PASSWORD);
        body.put("confirmPassword", PASSWORD);
        assertThat(http.postForEntity("/auth/register", json(body, null), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        UUID userId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE id = ?", userId);
        return userId;
    }

    private String loginAccessToken(String email, String password) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", password);
        ResponseEntity<Map> response = http.postForEntity("/auth/login", json(body, null), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return String.valueOf(response.getBody().get("accessToken"));
    }

    private void resetPassword(String email, UUID userId, String newPassword) {
        Map<String, Object> forgot = new LinkedHashMap<>();
        forgot.put("email", email);
        assertThat(http.postForEntity("/auth/forgot-password", json(forgot, null), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        String resetUrl = jdbcTemplate.queryForObject("""
                SELECT payload #>> '{variables,resetUrl}' FROM outbox_events
                WHERE aggregate_id = ? AND payload ->> 'template' = 'password-reset'
                """, String.class, userId);
        Map<String, Object> reset = new LinkedHashMap<>();
        reset.put("token", URLDecoder.decode(resetUrl.substring(resetUrl.indexOf("token=") + 6), StandardCharsets.UTF_8));
        reset.put("password", newPassword);
        reset.put("confirmPassword", newPassword);
        assertThat(http.postForEntity("/auth/reset-password", json(reset, null), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<Map> changePassword(String access, String current, String next) {
        return http.exchange("/auth/change-password", HttpMethod.PATCH, json(changeBody(current, next), access), Map.class);
    }

    private static Map<String, Object> changeBody(String current, String next) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("currentPassword", current);
        body.put("newPassword", next);
        body.put("confirmPassword", next);
        return body;
    }

    private static HttpEntity<Map<String, Object>> json(Map<String, Object> body, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (accessToken != null) {
            headers.setBearerAuth(accessToken);
        }
        return new HttpEntity<>(body, headers);
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
    }

    @SuppressWarnings("unchecked")
    private static String errorCode(ResponseEntity<Map> response) {
        assertThat(response.getBody()).isNotNull();
        Map<String, Object> error = (Map<String, Object>) response.getBody().get("error");
        return String.valueOf(error.get("code"));
    }
}
