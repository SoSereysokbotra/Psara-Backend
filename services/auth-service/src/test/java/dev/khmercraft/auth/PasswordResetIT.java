package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Forgot/reset password (spec §9 rows 4/5/9/10, §20.1, BR-53, BR-55): AUTH-11 enumeration and timing
 * safety, single-use 30-minute tokens, and the reset side effects behind AUTH-9 ({@code token_version}
 * bump, every refresh family revoked).
 */
class PasswordResetIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";
    private static final String NEW_PASSWORD = "Fresh#4567";
    private static final String FORGOT_MESSAGE =
            "If an account exists for that email, a password reset link has been sent";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void forgotPasswordForAKnownEmailIssuesAHashedTokenAndAnEmail() {
        String email = uniqueEmail("forgot");
        UUID userId = registerVerified(email);

        ResponseEntity<Map> response = forgot("/auth", email);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsOnlyKeys("message");
        assertThat(response.getBody().get("message")).isEqualTo(FORGOT_MESSAGE);

        Map<String, Object> mail = jdbcTemplate.queryForMap("""
                SELECT payload ->> 'template' AS template, payload ->> 'to' AS recipient,
                       payload #>> '{variables,resetUrl}' AS reset_url,
                       payload #>> '{variables,expiresInMinutes}' AS minutes
                FROM outbox_events WHERE aggregate_id = ? AND event_type = 'email.requested.v1'
                  AND payload ->> 'template' = 'password-reset'
                """, userId);
        assertThat(mail.get("template")).isEqualTo("password-reset");
        assertThat(mail.get("recipient")).isEqualTo(email);
        assertThat(mail.get("minutes")).isEqualTo("30");
        String resetUrl = (String) mail.get("reset_url");
        assertThat(resetUrl).startsWith("http://localhost:4200/reset-password?token=");

        String token = tokenFrom(resetUrl);
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT token_hash, expires_at, used_at FROM password_reset_tokens WHERE user_id = ?", userId);
        assertThat(row.get("token_hash")).isEqualTo(sha256(token)).isNotEqualTo(token);
        assertThat(row.get("used_at")).isNull();
        Instant expiresAt = ((java.sql.Timestamp) row.get("expires_at")).toInstant();
        assertThat(Duration.between(Instant.now(), expiresAt))
                .isGreaterThan(Duration.ofMinutes(29))
                .isLessThanOrEqualTo(Duration.ofMinutes(30));
    }

    /** AUTH-11: unknown email — the same 200 body, no token, no email, no timing difference. */
    @Test
    void forgotPasswordForAnUnknownEmailIsIndistinguishable() {
        String known = uniqueEmail("known");
        registerVerified(known);
        String unknown = uniqueEmail("nobody");
        forgot("/auth", uniqueEmail("warmup"));
        forgot("/auth", known);

        List<Long> knownMillis = new ArrayList<>();
        List<Long> unknownMillis = new ArrayList<>();
        ResponseEntity<Map> knownResponse = null;
        ResponseEntity<Map> unknownResponse = null;
        for (int i = 0; i < 3; i++) {
            long started = System.nanoTime();
            knownResponse = forgot("/auth", known);
            knownMillis.add(Duration.ofNanos(System.nanoTime() - started).toMillis());
            started = System.nanoTime();
            unknownResponse = forgot("/auth", unknown);
            unknownMillis.add(Duration.ofNanos(System.nanoTime() - started).toMillis());
        }

        assertThat(unknownResponse.getStatusCode()).isEqualTo(knownResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(unknownResponse.getBody()).isEqualTo(knownResponse.getBody());
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM outbox_events WHERE event_type = 'email.requested.v1' AND payload ->> 'to' = ?",
                        Integer.class, unknown))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM users WHERE email = ?", Integer.class, unknown))
                .isZero();

        // Both paths are padded to the same floor, so neither is measurably faster.
        assertThat(knownMillis).allSatisfy(ms -> assertThat(ms).isGreaterThanOrEqualTo(250L));
        assertThat(unknownMillis).allSatisfy(ms -> assertThat(ms).isGreaterThanOrEqualTo(250L));
        assertThat(Math.abs(median(knownMillis) - median(unknownMillis))).isLessThan(100L);
    }

    @Test
    void resetChangesThePasswordBumpsTheVersionAndRevokesEverySession() {
        String email = uniqueEmail("reset");
        UUID userId = registerVerified(email);
        String phoneRefresh = loginRefreshCookie(email, PASSWORD);
        String laptopRefresh = loginRefreshCookie(email, PASSWORD);
        int versionBefore = tokenVersion(userId);
        String olderToken = requestToken(email, userId);
        String token = requestToken(email, userId);

        ResponseEntity<Map> response = reset("/auth", token, NEW_PASSWORD, NEW_PASSWORD);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsOnlyKeys("message");
        assertThat(response.getBody().get("message")).isEqualTo("Password reset successfully");
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();

        // BR-53 / AUTH-9 precondition: live access tokens carry the old ver and are now stale.
        assertThat(tokenVersion(userId)).isEqualTo(versionBefore + 1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL",
                        Integer.class, userId))
                .isZero();
        assertThat(refresh(phoneRefresh).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(refresh(laptopRefresh).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        assertThat(login(email, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(login(email, NEW_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);

        // Every outstanding token is spent once the password has changed (spec §8.5).
        assertThat(errorCode(reset("/auth", olderToken, "Other#9876", "Other#9876")))
                .isEqualTo("INVALID_RESET_TOKEN");
        Map<String, Object> event = jdbcTemplate.queryForMap("""
                SELECT payload ->> 'userId' AS user_id, payload ->> 'email' AS email
                FROM outbox_events WHERE aggregate_id = ? AND event_type = 'user.password.changed.v1'
                """, userId);
        assertThat(event).containsEntry("user_id", userId.toString()).containsEntry("email", email);
    }

    /** BR-55: single use. */
    @Test
    void aSpentTokenCannotBeUsedAgain() {
        String email = uniqueEmail("single-use");
        UUID userId = registerVerified(email);
        String token = requestToken(email, userId);
        assertThat(reset("/auth", token, NEW_PASSWORD, NEW_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> again = reset("/auth", token, "Again#4567", "Again#4567");

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorCode(again)).isEqualTo("INVALID_RESET_TOKEN");
        assertThat(login(email, NEW_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /** BR-55: 30-minute validity. */
    @Test
    void anExpiredTokenIsRejectedAndChangesNothing() {
        String email = uniqueEmail("expired-reset");
        UUID userId = registerVerified(email);
        String token = requestToken(email, userId);
        jdbcTemplate.update(
                "UPDATE password_reset_tokens SET expires_at = now() - interval '1 minute' WHERE user_id = ?", userId);
        int versionBefore = tokenVersion(userId);

        ResponseEntity<Map> response = reset("/auth", token, NEW_PASSWORD, NEW_PASSWORD);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorCode(response)).isEqualTo("INVALID_RESET_TOKEN");
        assertThat(tokenVersion(userId)).isEqualTo(versionBefore);
        assertThat(login(email, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void anUnknownTokenIsRejected() {
        ResponseEntity<Map> response = reset("/auth", "not-a-real-reset-token", NEW_PASSWORD, NEW_PASSWORD);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorCode(response)).isEqualTo("INVALID_RESET_TOKEN");
    }

    /** One user's reset never touches another user's password or sessions. */
    @Test
    void aResetOnlyAffectsTheTokenOwner() {
        String email = uniqueEmail("owner");
        UUID userId = registerVerified(email);
        String otherEmail = uniqueEmail("bystander");
        UUID otherId = registerVerified(otherEmail);
        String otherRefresh = loginRefreshCookie(otherEmail, PASSWORD);
        int otherVersion = tokenVersion(otherId);
        String token = requestToken(email, userId);

        assertThat(reset("/auth", token, NEW_PASSWORD, NEW_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(tokenVersion(otherId)).isEqualTo(otherVersion);
        assertThat(refresh(otherRefresh).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(login(otherEmail, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void invalidBodiesAreValidationErrors() {
        String email = uniqueEmail("validation");
        UUID userId = registerVerified(email);
        String token = requestToken(email, userId);

        ResponseEntity<Map> weak = reset("/auth", token, "alllowercase1", "alllowercase1");
        assertThat(weak.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(fieldErrors(weak)).containsKey("password");

        ResponseEntity<Map> mismatch = reset("/auth", token, NEW_PASSWORD, "Different#123");
        assertThat(mismatch.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(fieldErrors(mismatch)).containsKey("confirmPassword");

        ResponseEntity<Map> missingToken = reset("/auth", "", NEW_PASSWORD, NEW_PASSWORD);
        assertThat(missingToken.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(fieldErrors(missingToken)).containsKey("token");

        ResponseEntity<Map> badEmail = forgot("/auth", "not-an-email");
        assertThat(badEmail.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(fieldErrors(badEmail)).containsKey("email");

        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("email", email);
        extra.put("role", "ADMIN");
        ResponseEntity<Map> unknownField = http.postForEntity("/auth/forgot-password", json(extra), Map.class);
        assertThat(unknownField.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(unknownField)).isEqualTo("VALIDATION_ERROR");

        // None of the rejected attempts spent the token.
        assertThat(reset("/auth", token, NEW_PASSWORD, NEW_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void legacyAndVersionedPrefixesWork() {
        String email = uniqueEmail("prefix-reset");
        UUID userId = registerVerified(email);

        assertThat(forgot("/api/auth", email).getStatusCode()).isEqualTo(HttpStatus.OK);
        String token = latestToken(userId);
        assertThat(forgot("/api/v1/auth", uniqueEmail("prefix-unknown")).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(reset("/api/v1/auth", token, NEW_PASSWORD, NEW_PASSWORD).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(login(email, NEW_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private UUID registerVerified(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Sokha");
        body.put("email", email);
        body.put("password", PASSWORD);
        body.put("confirmPassword", PASSWORD);
        assertThat(http.postForEntity("/auth/register", body, Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        UUID userId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE id = ?", userId);
        return userId;
    }

    private String requestToken(String email, UUID userId) {
        assertThat(forgot("/auth", email).getStatusCode()).isEqualTo(HttpStatus.OK);
        return latestToken(userId);
    }

    private String latestToken(UUID userId) {
        String resetUrl = jdbcTemplate.queryForObject("""
                SELECT payload #>> '{variables,resetUrl}' FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'email.requested.v1'
                  AND payload ->> 'template' = 'password-reset'
                ORDER BY id DESC LIMIT 1
                """, String.class, userId);
        return tokenFrom(resetUrl);
    }

    private ResponseEntity<Map> forgot(String prefix, String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        return http.postForEntity(prefix + "/forgot-password", json(body), Map.class);
    }

    private ResponseEntity<Map> reset(String prefix, String token, String password, String confirmPassword) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("token", token);
        body.put("password", password);
        body.put("confirmPassword", confirmPassword);
        return http.postForEntity(prefix + "/reset-password", json(body), Map.class);
    }

    private ResponseEntity<Map> login(String email, String password) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", password);
        return http.postForEntity("/auth/login", json(body), Map.class);
    }

    private String loginRefreshCookie(String email, String password) {
        ResponseEntity<Map> response = login(email, password);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        String header = response.getHeaders().get(HttpHeaders.SET_COOKIE).stream()
                .filter(cookie -> cookie.startsWith("khmercraft_refresh="))
                .findFirst()
                .orElseThrow();
        return header.substring(0, header.indexOf(';')).split("=", 2)[1];
    }

    private ResponseEntity<Map> refresh(String refreshToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, "khmercraft_refresh=" + refreshToken);
        return http.postForEntity("/auth/refresh", new HttpEntity<>(headers), Map.class);
    }

    private int tokenVersion(UUID userId) {
        return jdbcTemplate.queryForObject("SELECT token_version FROM users WHERE id = ?", Integer.class, userId);
    }

    private static HttpEntity<Map<String, Object>> json(Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, headers);
    }

    private static String tokenFrom(String resetUrl) {
        return URLDecoder.decode(resetUrl.substring(resetUrl.indexOf("token=") + "token=".length()),
                StandardCharsets.UTF_8);
    }

    private static long median(List<Long> values) {
        List<Long> sorted = values.stream().sorted().toList();
        return sorted.get(sorted.size() / 2);
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fieldErrors(ResponseEntity<Map> response) {
        Map<String, Object> error = (Map<String, Object>) response.getBody().get("error");
        Object details = error.get("details");
        return details == null ? Map.of() : (Map<String, Object>) details;
    }
}
