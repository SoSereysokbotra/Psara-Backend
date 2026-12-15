package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jwt.SignedJWT;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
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
 * Change password (spec §9 row 38, §19.5, §20.1): current-password check, reuse of the current or 3
 * previous passwords rejected (Q-47), other sessions revoked while the caller continues, and AUTH-9
 * (a token minted before the change is {@code 401 TOKEN_STALE}).
 */
class ChangePasswordIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void changeKeepsTheCallerSignedInAndRevokesEveryOtherSession() throws Exception {
        String email = uniqueEmail("change");
        UUID userId = register(email);
        Session laptop = login(email, PASSWORD);
        Session phone = login(email, PASSWORD);
        String bystanderEmail = uniqueEmail("bystander");
        UUID bystanderId = register(bystanderEmail);
        Session bystander = login(bystanderEmail, PASSWORD);
        int versionBefore = tokenVersion(userId);

        ResponseEntity<Map> response = change("/auth", laptop.accessToken(), PASSWORD, "Fresh#4567", "Fresh#4567");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsOnlyKeys("message");
        assertThat(response.getBody().get("message")).isEqualTo("Password changed successfully");

        // BR-53: version bumped; the caller continues on fresh cookies carrying the new version.
        assertThat(tokenVersion(userId)).isEqualTo(versionBefore + 1);
        List<String> cookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(cookies).hasSize(2);
        String newAccess = cookieValue(cookies, "khmercraft_access");
        String newRefresh = cookieValue(cookies, "khmercraft_refresh");
        assertThat(((Number) SignedJWT.parse(newAccess).getJWTClaimsSet().getClaim("ver")).intValue())
                .isEqualTo(versionBefore + 1);
        assertThat(refresh(newRefresh).getStatusCode()).isEqualTo(HttpStatus.OK);

        // Every earlier session of this user is gone, the bystander's is not.
        assertThat(refresh(laptop.refreshToken()).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(refresh(phone.refreshToken()).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(refresh(bystander.refreshToken()).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(tokenVersion(bystanderId)).isZero();

        assertThat(login(email, PASSWORD).status()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(login(email, "Fresh#4567").status()).isEqualTo(HttpStatus.OK);
        assertThat(historyCount(userId)).isEqualTo(1);
        Map<String, Object> event = jdbcTemplate.queryForMap("""
                SELECT payload ->> 'userId' AS user_id, payload ->> 'email' AS email
                FROM outbox_events WHERE aggregate_id = ? AND event_type = 'user.password.changed.v1'
                """, userId);
        assertThat(event).containsEntry("user_id", userId.toString()).containsEntry("email", email);
    }

    /** AUTH-9: once the password changed, an access token issued before is stale. */
    @Test
    void anAccessTokenFromBeforeTheChangeIsStale() {
        String email = uniqueEmail("stale");
        register(email);
        Session laptop = login(email, PASSWORD);
        Session phone = login(email, PASSWORD);
        assertThat(change("/auth", laptop.accessToken(), PASSWORD, "Fresh#4567", "Fresh#4567").getStatusCode())
                .isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> response = change("/auth", phone.accessToken(), "Fresh#4567", "Other#7654", "Other#7654");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(response)).isEqualTo("TOKEN_STALE");
    }

    @Test
    void aWrongCurrentPasswordIsRejectedAndChangesNothing() {
        String email = uniqueEmail("wrong");
        UUID userId = register(email);
        Session session = login(email, PASSWORD);

        ResponseEntity<Map> response = change("/auth", session.accessToken(), "Wrong#1234", "Fresh#4567", "Fresh#4567");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorCode(response)).isEqualTo("WRONG_PASSWORD");
        assertThat(tokenVersion(userId)).isZero();
        assertThat(refresh(session.refreshToken()).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /** §19.5: the new password must differ from the current one. */
    @Test
    void theNewPasswordMustDifferFromTheCurrentOne() {
        String email = uniqueEmail("same");
        register(email);
        Session session = login(email, PASSWORD);

        ResponseEntity<Map> response = change("/auth", session.accessToken(), PASSWORD, PASSWORD, PASSWORD);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(fieldErrors(response)).containsKey("newPassword");
    }

    /** §9 row 38 / Q-47: the current password and the 3 before it cannot be reused; older ones can. */
    @Test
    void theLastPasswordsCannotBeReusedButOlderOnesCan() {
        String email = uniqueEmail("reuse");
        UUID userId = register(email);
        String access = login(email, PASSWORD).accessToken();
        // PASSWORD -> P1 -> P2 -> P3 -> P4: history keeps P1, P2, P3 (PASSWORD falls out).
        String current = PASSWORD;
        for (String next : List.of("Pass#0001", "Pass#0002", "Pass#0003", "Pass#0004")) {
            ResponseEntity<Map> changed = change("/auth", access, current, next, next);
            assertThat(changed.getStatusCode()).as(next).isEqualTo(HttpStatus.OK);
            access = cookieValue(changed.getHeaders().get(HttpHeaders.SET_COOKIE), "khmercraft_access");
            current = next;
        }
        assertThat(historyCount(userId)).isEqualTo(3);

        for (String recent : List.of("Pass#0001", "Pass#0002", "Pass#0003")) {
            ResponseEntity<Map> rejected = change("/auth", access, current, recent, recent);
            assertThat(rejected.getStatusCode()).as(recent).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(fieldErrors(rejected)).as(recent).containsKey("newPassword");
        }

        ResponseEntity<Map> oldest = change("/auth", access, current, PASSWORD, PASSWORD);
        assertThat(oldest.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(historyCount(userId)).isEqualTo(3);
    }

    /** A reset also feeds the history, so the reset-from password counts as recent afterwards. */
    @Test
    void aResetRecordsTheOutgoingPassword() {
        String email = uniqueEmail("reset-history");
        UUID userId = register(email);
        Map<String, Object> forgot = new LinkedHashMap<>();
        forgot.put("email", email);
        assertThat(http.postForEntity("/auth/forgot-password", json(forgot), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        String resetUrl = jdbcTemplate.queryForObject("""
                SELECT payload #>> '{variables,resetUrl}' FROM outbox_events
                WHERE aggregate_id = ? AND payload ->> 'template' = 'password-reset'
                """, String.class, userId);
        Map<String, Object> reset = new LinkedHashMap<>();
        reset.put("token", java.net.URLDecoder.decode(
                resetUrl.substring(resetUrl.indexOf("token=") + 6), StandardCharsets.UTF_8));
        reset.put("password", "Reset#4567");
        reset.put("confirmPassword", "Reset#4567");
        assertThat(http.postForEntity("/auth/reset-password", json(reset), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(historyCount(userId)).isEqualTo(1);

        String access = login(email, "Reset#4567").accessToken();
        ResponseEntity<Map> response = change("/auth", access, "Reset#4567", PASSWORD, PASSWORD);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(fieldErrors(response)).containsKey("newPassword");
    }

    @Test
    void anonymousCallersAreUnauthorizedAndAdminsForbidden() {
        ResponseEntity<Map> anonymous = change("/auth", null, PASSWORD, "Fresh#4567", "Fresh#4567");
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String email = uniqueEmail("admin");
        UUID adminId = register(email);
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", adminId);
        String adminAccess = login(email, PASSWORD).accessToken();

        ResponseEntity<Map> admin = change("/auth", adminAccess, PASSWORD, "Fresh#4567", "Fresh#4567");
        assertThat(admin.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(errorCode(admin)).isEqualTo("FORBIDDEN");
        assertThat(tokenVersion(adminId)).isZero();
    }

    @Test
    void invalidBodiesAreValidationErrors() {
        String email = uniqueEmail("validation");
        UUID userId = register(email);
        String access = login(email, PASSWORD).accessToken();

        ResponseEntity<Map> weak = change("/auth", access, PASSWORD, "alllowercase1", "alllowercase1");
        assertThat(weak.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(fieldErrors(weak)).containsKey("newPassword");

        ResponseEntity<Map> mismatch = change("/auth", access, PASSWORD, "Fresh#4567", "Fresh#9999");
        assertThat(mismatch.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(fieldErrors(mismatch)).containsKey("confirmPassword");

        Map<String, Object> extra = body(PASSWORD, "Fresh#4567", "Fresh#4567");
        extra.put("role", "ADMIN");
        ResponseEntity<Map> unknownField = http.exchange(
                "/auth/change-password", HttpMethod.PATCH, json(extra, access), Map.class);
        assertThat(unknownField.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(unknownField)).isEqualTo("VALIDATION_ERROR");

        assertThat(tokenVersion(userId)).isZero();
    }

    @Test
    void legacyAndVersionedPrefixesWork() {
        for (String prefix : List.of("/api/auth", "/api/v1/auth")) {
            String email = uniqueEmail("prefix-change");
            register(email);
            String access = login(email, PASSWORD).accessToken();

            assertThat(change(prefix, access, PASSWORD, "Fresh#4567", "Fresh#4567").getStatusCode())
                    .as(prefix).isEqualTo(HttpStatus.OK);
        }
    }

    private record Session(HttpStatus status, String accessToken, String refreshToken) {
    }

    private UUID register(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Sokha");
        body.put("email", email);
        body.put("password", PASSWORD);
        body.put("confirmPassword", PASSWORD);
        assertThat(http.postForEntity("/auth/register", json(body), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        UUID userId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE id = ?", userId);
        return userId;
    }

    private Session login(String email, String password) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", password);
        ResponseEntity<Map> response = http.postForEntity("/auth/login", json(body), Map.class);
        if (response.getStatusCode() != HttpStatus.OK) {
            return new Session((HttpStatus) response.getStatusCode(), null, null);
        }
        return new Session(
                HttpStatus.OK,
                String.valueOf(response.getBody().get("accessToken")),
                cookieValue(response.getHeaders().get(HttpHeaders.SET_COOKIE), "khmercraft_refresh"));
    }

    private ResponseEntity<Map> change(
            String prefix, String accessToken, String current, String next, String confirm) {
        return http.exchange(
                prefix + "/change-password", HttpMethod.PATCH, json(body(current, next, confirm), accessToken), Map.class);
    }

    private ResponseEntity<Map> refresh(String refreshToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, "khmercraft_refresh=" + refreshToken);
        return http.postForEntity("/auth/refresh", new HttpEntity<>(headers), Map.class);
    }

    private int tokenVersion(UUID userId) {
        return jdbcTemplate.queryForObject("SELECT token_version FROM users WHERE id = ?", Integer.class, userId);
    }

    private int historyCount(UUID userId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM password_history WHERE user_id = ?", Integer.class, userId);
    }

    private static Map<String, Object> body(String current, String next, String confirm) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("currentPassword", current);
        body.put("newPassword", next);
        body.put("confirmPassword", confirm);
        return body;
    }

    private static HttpEntity<Map<String, Object>> json(Map<String, Object> body) {
        return json(body, null);
    }

    private static HttpEntity<Map<String, Object>> json(Map<String, Object> body, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (accessToken != null) {
            headers.setBearerAuth(accessToken);
        }
        return new HttpEntity<>(body, headers);
    }

    private static String cookieValue(List<String> setCookieHeaders, String name) {
        assertThat(setCookieHeaders).isNotNull();
        String header = setCookieHeaders.stream()
                .filter(cookie -> cookie.startsWith(name + "="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing cookie " + name));
        return header.substring(0, header.indexOf(';')).split("=", 2)[1];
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fieldErrors(ResponseEntity<Map> response) {
        Map<String, Object> error = (Map<String, Object>) response.getBody().get("error");
        Object details = error.get("details");
        return details == null ? Map.of() : (Map<String, Object>) details;
    }
}
