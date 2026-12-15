package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** Refresh: AUTH-7 rotation, AUTH-8 reuse revokes the family, plus the documented negatives. */
class RefreshIT extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** AUTH-7: a valid cookie gets a new access token and a rotated refresh token. */
    @Test
    void validRefreshRotatesBothCookies() {
        String email = uniqueEmail("refresh");
        UUID userId = registerVerified(email);
        String firstRefresh = loginRefreshCookie(email);

        ResponseEntity<Map> response = refresh(firstRefresh);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("message")).isEqualTo("Session refreshed");
        assertThat(response.getBody()).doesNotContainKeys("token", "accessToken");

        Map<String, Object> user = userOf(response);
        assertThat(user).containsEntry("id", userId.toString())
                .containsEntry("email", email)
                .containsEntry("role", "BUYER")
                .containsEntry("emailVerified", true)
                .doesNotContainKeys("passwordHash", "tokenVersion");

        List<String> cookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(cookies).isNotNull().hasSize(2);
        String accessCookie = cookie(cookies, "khmercraft_access");
        String refreshCookie = cookie(cookies, "khmercraft_refresh");
        assertThat(accessCookie).contains("Path=/").contains("HttpOnly").contains("SameSite=Lax");
        assertThat(refreshCookie).contains("Path=/").contains("HttpOnly").contains("SameSite=Lax");

        String secondRefresh = cookieValue(refreshCookie);
        assertThat(secondRefresh).isNotEqualTo(firstRefresh);

        Map<String, Object> oldRow = jdbcTemplate.queryForMap(
                "SELECT id, revoked_at, replaced_by FROM refresh_tokens WHERE token_hash = ?",
                sha256(firstRefresh));
        assertThat(oldRow.get("revoked_at")).isNotNull();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM refresh_tokens WHERE token_hash = ? AND revoked_at IS NULL",
                        Integer.class,
                        sha256(secondRefresh)))
                .isEqualTo(1);
        assertThat(oldRow.get("replaced_by")).isNotNull();

        // The rotated-away token is rejected afterwards, and so would be a session it spawned.
        assertThat(errorCode(refresh(firstRefresh))).isEqualTo("INVALID_REFRESH_TOKEN");
    }

    /** AUTH-8: reusing an already-rotated token revokes the whole family. */
    @Test
    void reusedRefreshTokenRevokesTheFamily() {
        String email = uniqueEmail("reuse");
        registerVerified(email);
        String firstRefresh = loginRefreshCookie(email);

        String secondRefresh = cookieValue(cookie(
                refresh(firstRefresh).getHeaders().get(HttpHeaders.SET_COOKIE), "khmercraft_refresh"));

        ResponseEntity<Map> reused = refresh(firstRefresh);

        assertThat(reused.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(reused)).isEqualTo("INVALID_REFRESH_TOKEN");
        assertThat(reused.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM refresh_tokens WHERE token_hash = ? AND revoked_at IS NULL",
                        Integer.class,
                        sha256(secondRefresh)))
                .isZero();
        assertThat(errorCode(refresh(secondRefresh))).isEqualTo("INVALID_REFRESH_TOKEN");
    }

    @Test
    void missingCookieIsRejected() {
        ResponseEntity<Map> response = http.postForEntity(
                "/auth/refresh", new org.springframework.http.HttpEntity<>(new HttpHeaders()), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(response)).isEqualTo("INVALID_REFRESH_TOKEN");
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
    }

    @Test
    void unknownTokenIsRejected() {
        ResponseEntity<Map> response = refresh("not-a-real-refresh-token");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(response)).isEqualTo("INVALID_REFRESH_TOKEN");
    }

    @Test
    void expiredTokenIsRejected() {
        String email = uniqueEmail("expired");
        registerVerified(email);
        String refreshToken = loginRefreshCookie(email);
        jdbcTemplate.update(
                "UPDATE refresh_tokens SET expires_at = now() - interval '1 minute' WHERE token_hash = ?",
                sha256(refreshToken));

        ResponseEntity<Map> response = refresh(refreshToken);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(response)).isEqualTo("INVALID_REFRESH_TOKEN");
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
    }

    @Test
    void suspendedAccountCannotRefresh() {
        String email = uniqueEmail("suspended");
        UUID userId = registerVerified(email);
        String refreshToken = loginRefreshCookie(email);
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", userId);

        ResponseEntity<Map> response = refresh(refreshToken);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(response)).isEqualTo("INVALID_REFRESH_TOKEN");
    }

    @Test
    void legacyPrefixRotatesToo() {
        String email = uniqueEmail("legacy-refresh");
        registerVerified(email);
        String refreshToken = loginRefreshCookie(email);

        ResponseEntity<Map> response = http.postForEntity(
                "/api/auth/refresh", cookieRequest(refreshToken), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).hasSize(2);
    }

    private static final String PASSWORD = "Secret#123";

    private UUID registerVerified(String email) {
        assertThat(http.postForEntity("/auth/register", registrationBody(email), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        UUID userId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE id = ?", userId);
        return userId;
    }

    private String loginRefreshCookie(String email) {
        ResponseEntity<Map> login = http.postForEntity(
                "/auth/login", loginBody(email), Map.class);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        return cookieValue(cookie(login.getHeaders().get(HttpHeaders.SET_COOKIE), "khmercraft_refresh"));
    }

    private ResponseEntity<Map> refresh(String refreshToken) {
        return http.postForEntity("/auth/refresh", cookieRequest(refreshToken), Map.class);
    }

    private static org.springframework.http.HttpEntity<Void> cookieRequest(String refreshToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, "khmercraft_refresh=" + refreshToken);
        return new org.springframework.http.HttpEntity<>(headers);
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
    }

    private static Map<String, Object> registrationBody(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Sokha");
        body.put("email", email);
        body.put("password", PASSWORD);
        body.put("confirmPassword", PASSWORD);
        body.put("phone", "012345678");
        return body;
    }

    private static Map<String, Object> loginBody(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", PASSWORD);
        return body;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> userOf(ResponseEntity<Map> response) {
        return (Map<String, Object>) response.getBody().get("user");
    }

    private static String cookie(List<String> cookies, String name) {
        assertThat(cookies).isNotNull();
        return cookies.stream()
                .filter(cookie -> cookie.startsWith(name + "="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing cookie " + name));
    }

    private static String cookieValue(String setCookieHeader) {
        return setCookieHeader.substring(0, setCookieHeader.indexOf(';')).split("=", 2)[1];
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    @SuppressWarnings("unchecked")
    private static String errorCode(ResponseEntity<Map> response) {
        assertThat(response.getBody()).isNotNull();
        Map<String, Object> error = (Map<String, Object>) response.getBody().get("error");
        return String.valueOf(error.get("code"));
    }
}
