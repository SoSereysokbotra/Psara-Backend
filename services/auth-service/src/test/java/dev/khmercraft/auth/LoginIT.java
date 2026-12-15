package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.security.TestJwtFactory;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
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
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** Login: §19.6 auth success, AUTH-4 lockout, AUTH-5 suspension, AUTH-6 role mismatch. */
class LoginIT extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void loginReturnsTheAuthSuccessBodyAndStartsTheSession() throws Exception {
        String email = uniqueEmail("login");
        UUID userId = registerVerified(email);

        ResponseEntity<Map> response = http.postForEntity("/auth/login", loginBody(email, PASSWORD, null), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("message")).isEqualTo("Signed in successfully");
        assertThat(response.getBody().get("token")).isEqualTo(response.getBody().get("accessToken"));

        Map<String, Object> user = userOf(response);
        assertThat(user).containsEntry("id", userId.toString())
                .containsEntry("email", email)
                .containsEntry("role", "BUYER")
                .containsEntry("status", "ACTIVE")
                .containsEntry("emailVerified", true)
                .doesNotContainKeys("passwordHash", "password", "tokenVersion");

        List<String> cookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(cookies).isNotNull().hasSize(2);
        String accessCookie = cookie(cookies, "khmercraft_access");
        String refreshCookie = cookie(cookies, "khmercraft_refresh");
        assertThat(accessCookie).contains("Path=/").contains("HttpOnly").contains("SameSite=Lax");
        assertThat(refreshCookie).contains("Path=/").contains("HttpOnly").contains("SameSite=Lax");

        String token = (String) response.getBody().get("token");
        assertThat(token).isEqualTo(cookieValue(accessCookie));
        JWTClaimsSet claims = claimsOf(token);
        assertThat(claims.getIssuer()).isEqualTo(TestJwtFactory.ISSUER);
        assertThat(claims.getSubject()).isEqualTo(userId.toString());
        assertThat(claims.getStringClaim("role")).isEqualTo("BUYER");
        assertThat(((Number) claims.getClaim("ver")).intValue()).isZero();
        assertThat(claims.getJWTID()).isNotBlank();
        assertThat(claims.getAudience()).contains(TestJwtFactory.AUDIENCE);

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT token_hash FROM refresh_tokens WHERE user_id = ?", String.class, userId))
                .isEqualTo(sha256(cookieValue(refreshCookie)));
    }

    @Test
    void wrongPasswordIsRejectedAndCountsAFailure() {
        String email = uniqueEmail("wrong");
        UUID userId = registerVerified(email);

        ResponseEntity<Map> response =
                http.postForEntity("/auth/login", loginBody(email, "Wrong#1234", null), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(response)).isEqualTo("INVALID_CREDENTIALS");
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
        assertThat(response.getBody()).doesNotContainKeys("token", "accessToken", "user");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failed_login_attempts FROM users WHERE id = ?", Integer.class, userId))
                .isEqualTo(1);
    }

    @Test
    void unknownEmailGetsTheSameInvalidCredentialsError() {
        ResponseEntity<Map> response = http.postForEntity(
                "/auth/login", loginBody(uniqueEmail("nobody"), PASSWORD, null), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(response)).isEqualTo("INVALID_CREDENTIALS");
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
    }

    /** AUTH-4: five wrong passwords, then the correct one is locked out with 423. */
    @Test
    void fiveFailuresLockTheAccountEvenForTheCorrectPassword() {
        String email = uniqueEmail("lock");
        UUID userId = registerVerified(email);

        for (int attempt = 1; attempt <= 5; attempt++) {
            ResponseEntity<Map> rejected =
                    http.postForEntity("/auth/login", loginBody(email, "Wrong#1234", null), Map.class);
            assertThat(rejected.getStatusCode()).as("attempt %s", attempt).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(errorCode(rejected)).isEqualTo("INVALID_CREDENTIALS");
        }

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failed_login_attempts FROM users WHERE id = ?", Integer.class, userId))
                .isZero();
        Instant lockedUntil = jdbcTemplate.queryForObject(
                "SELECT locked_until FROM users WHERE id = ?", Instant.class, userId);
        assertThat(lockedUntil).isAfter(Instant.now());

        ResponseEntity<Map> locked =
                http.postForEntity("/auth/login", loginBody(email, PASSWORD, null), Map.class);

        assertThat(locked.getStatusCode()).isEqualTo(HttpStatus.LOCKED);
        assertThat(errorCode(locked)).isEqualTo("ACCOUNT_LOCKED");
        assertThat(locked.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
    }

    @Test
    void expiredLockAllowsTheCorrectPasswordAgain() {
        String email = uniqueEmail("unlock");
        UUID userId = registerVerified(email);
        jdbcTemplate.update(
                "UPDATE users SET failed_login_attempts = 4, locked_until = now() - interval '1 minute'"
                        + " WHERE id = ?",
                userId);

        ResponseEntity<Map> response = http.postForEntity("/auth/login", loginBody(email, PASSWORD, null), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failed_login_attempts FROM users WHERE id = ?", Integer.class, userId))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT locked_until FROM users WHERE id = ?", Instant.class, userId))
                .isNull();
    }

    @Test
    void successfulLoginResetsTheFailureBudget() {
        String email = uniqueEmail("reset");
        UUID userId = registerVerified(email);
        for (int attempt = 0; attempt < 4; attempt++) {
            http.postForEntity("/auth/login", loginBody(email, "Wrong#1234", null), Map.class);
        }

        ResponseEntity<Map> response = http.postForEntity("/auth/login", loginBody(email, PASSWORD, null), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failed_login_attempts FROM users WHERE id = ?", Integer.class, userId))
                .isZero();
    }

    /** AUTH-5: a suspended account is refused with 403, even with the right password. */
    @Test
    void suspendedUserIsRefused() {
        String email = uniqueEmail("suspended");
        UUID userId = registerVerified(email);
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", userId);

        ResponseEntity<Map> response = http.postForEntity("/auth/login", loginBody(email, PASSWORD, null), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(errorCode(response)).isEqualTo("ACCOUNT_INACTIVE");
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
    }

    @Test
    void unverifiedUserIsRefused() {
        String email = uniqueEmail("unverified");
        assertThat(http.postForEntity("/auth/register", registrationBody(email), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        ResponseEntity<Map> response = http.postForEntity("/auth/login", loginBody(email, PASSWORD, null), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(errorCode(response)).isEqualTo("EMAIL_NOT_VERIFIED");
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
    }

    /** AUTH-6: a role mismatch is 401, indistinguishable from a wrong password. */
    @Test
    void expectedRoleMismatchIsInvalidCredentials() {
        String email = uniqueEmail("role");
        registerVerified(email);

        ResponseEntity<Map> response =
                http.postForEntity("/auth/login", loginBody(email, PASSWORD, "SELLER"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(response)).isEqualTo("INVALID_CREDENTIALS");
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
    }

    @Test
    void matchingExpectedRoleIsAccepted() {
        String email = uniqueEmail("rolematch");
        registerVerified(email);

        ResponseEntity<Map> response =
                http.postForEntity("/auth/login", loginBody(email, PASSWORD, "BUYER"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void invalidExpectedRoleAndMissingPasswordAreValidationErrors() {
        String email = uniqueEmail("validation");
        registerVerified(email);

        ResponseEntity<Map> badRole =
                http.postForEntity("/auth/login", loginBody(email, PASSWORD, "OWNER"), Map.class);
        assertThat(badRole.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(badRole)).isEqualTo("VALIDATION_ERROR");
        assertThat(fieldErrors(badRole)).containsKey("expectedRole");

        Map<String, Object> missingPassword = new LinkedHashMap<>();
        missingPassword.put("email", email);
        ResponseEntity<Map> noPassword = http.postForEntity("/auth/login", missingPassword, Map.class);
        assertThat(noPassword.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(fieldErrors(noPassword)).containsKey("password");
    }

    @Test
    void legacyApiPrefixMountsTheSameHandler() {
        String email = uniqueEmail("legacy");
        registerVerified(email);

        ResponseEntity<Map> response =
                http.postForEntity("/api/auth/login", loginBody(email, PASSWORD, null), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private static final String PASSWORD = "Secret#123";

    private UUID registerVerified(String email) {
        assertThat(http.postForEntity("/auth/register", registrationBody(email), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        UUID userId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE id = ?", userId);
        return userId;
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

    private static Map<String, Object> loginBody(String email, String password, String expectedRole) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", password);
        if (expectedRole != null) {
            body.put("expectedRole", expectedRole);
        }
        return body;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> userOf(ResponseEntity<Map> response) {
        return (Map<String, Object>) response.getBody().get("user");
    }

    private static String cookie(List<String> cookies, String name) {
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

    private static JWTClaimsSet claimsOf(String token) throws Exception {
        SignedJWT jwt = SignedJWT.parse(token);
        assertThat(jwt.verify(new RSASSAVerifier(TestJwtFactory.publicJwk()))).isTrue();
        return jwt.getJWTClaimsSet();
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
