package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.security.TestJwtFactory;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** AUTH-1 (verify starts the session) and AUTH-10 (attempt-limited codes), spec §20.1, BR-54. */
class EmailVerificationIT extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    void verifiesTheEmailStartsTheSessionAndAppendsTheVerifiedEvent() throws Exception {
        String email = uniqueEmail("verify");
        UUID userId = registerAndReadUserId(email);
        String code = latestCode(userId);

        ResponseEntity<Map> response =
                http.postForEntity("/auth/verify-email", body(email, code), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("message")).isNotNull();
        assertThat(response.getBody().get("token")).isEqualTo(response.getBody().get("accessToken"));

        Map<String, Object> user = userOf(response);
        assertThat(user).containsEntry("id", userId.toString())
                .containsEntry("email", email)
                .containsEntry("role", "BUYER")
                .containsEntry("status", "ACTIVE")
                .containsEntry("emailVerified", true)
                .doesNotContainKeys("passwordHash", "password", "tokenVersion");

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT email_verified FROM users WHERE id = ?", Boolean.class, userId))
                .isTrue();

        List<String> cookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(cookies).isNotNull().hasSize(2);
        String accessCookie = cookie(cookies, "khmercraft_access");
        String refreshCookie = cookie(cookies, "khmercraft_refresh");
        assertThat(accessCookie).contains("Path=/").contains("HttpOnly").contains("SameSite=Lax");
        assertThat(refreshCookie).contains("Path=/").contains("HttpOnly").contains("SameSite=Lax");

        String token = (String) response.getBody().get("token");
        assertThat(token).isEqualTo(cookieValue(accessCookie));
        assertThat(jwtClaims(token))
                .containsEntry("iss", TestJwtFactory.ISSUER)
                .containsEntry("sub", userId.toString())
                .containsEntry("role", "BUYER")
                .containsEntry("ver", 0)
                .containsKey("jti");
        assertThat(audienceOf(token)).contains(TestJwtFactory.AUDIENCE);

        String storedHash = jdbcTemplate.queryForObject(
                "SELECT token_hash FROM refresh_tokens WHERE user_id = ?", String.class, userId);
        assertThat(storedHash).isEqualTo(sha256(cookieValue(refreshCookie)));

        Map<String, Object> verifiedEvent = jdbcTemplate.queryForMap("""
                SELECT payload ->> 'userId' AS user_id, payload ->> 'email' AS email
                FROM outbox_events WHERE aggregate_id = ? AND event_type = 'user.verified.v1'
                """, userId);
        assertThat(verifiedEvent).containsEntry("user_id", userId.toString()).containsEntry("email", email);
    }

    @Test
    void wrongCodeIsRejectedConsumesAnAttemptAndStartsNoSession() {
        String email = uniqueEmail("wrong");
        UUID userId = registerAndReadUserId(email);

        ResponseEntity<Map> response =
                http.postForEntity("/auth/verify-email", body(email, "000000"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorCode(response)).isEqualTo("INVALID_CODE");
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
        assertThat(response.getBody()).doesNotContainKeys("token", "accessToken", "user");

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT attempts FROM email_verification_codes WHERE user_id = ?", Integer.class, userId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT email_verified FROM users WHERE id = ?", Boolean.class, userId))
                .isFalse();
    }

    @Test
    void fiveWrongAttemptsBurnTheCodeEvenForTheCorrectOne() {
        String email = uniqueEmail("burn");
        UUID userId = registerAndReadUserId(email);
        String code = latestCode(userId);
        String wrongCode = code.equals("000000") ? "000001" : "000000";

        for (int attempt = 1; attempt <= 5; attempt++) {
            ResponseEntity<Map> rejected =
                    http.postForEntity("/auth/verify-email", body(email, wrongCode), Map.class);
            assertThat(rejected.getStatusCode()).as("attempt %s", attempt).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(errorCode(rejected)).isEqualTo("INVALID_CODE");
        }

        ResponseEntity<Map> withCorrectCode =
                http.postForEntity("/auth/verify-email", body(email, code), Map.class);

        assertThat(withCorrectCode.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorCode(withCorrectCode)).isEqualTo("INVALID_CODE");
        assertThat(responseCookies(withCorrectCode)).isNullOrEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT attempts FROM email_verification_codes WHERE user_id = ?", Integer.class, userId))
                .isEqualTo(5);
    }

    @Test
    void usedCodeCannotStartAnotherSession() {
        String email = uniqueEmail("replay");
        UUID userId = registerAndReadUserId(email);
        String code = latestCode(userId);
        assertThat(http.postForEntity("/auth/verify-email", body(email, code), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> replay = http.postForEntity("/auth/verify-email", body(email, code), Map.class);

        assertRejectedWithoutSession(replay);
        assertThat(sessionCount(userId)).isEqualTo(1);
        assertThat(verifiedEventCount(userId)).isEqualTo(1);
    }

    @Test
    void concurrentUseOfOneCodeStartsOneSession() throws Exception {
        String email = uniqueEmail("race");
        UUID userId = registerAndReadUserId(email);
        String code = latestCode(userId);
        Callable<HttpStatusCode> attempt = () ->
                http.postForEntity("/auth/verify-email", body(email, code), Map.class).getStatusCode();

        List<HttpStatusCode> statuses = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            for (Future<HttpStatusCode> result : executor.invokeAll(Collections.nCopies(4, attempt))) {
                statuses.add(result.get());
            }
        }

        assertThat(statuses).containsExactlyInAnyOrder(
                HttpStatus.OK, HttpStatus.BAD_REQUEST, HttpStatus.BAD_REQUEST, HttpStatus.BAD_REQUEST);
        assertThat(sessionCount(userId)).isEqualTo(1);
    }

    @Test
    void suspendedAccountGetsNoSessionFromAValidCode() {
        String email = uniqueEmail("suspended");
        UUID userId = registerAndReadUserId(email);
        String code = latestCode(userId);
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", userId);

        ResponseEntity<Map> response = http.postForEntity("/auth/verify-email", body(email, code), Map.class);

        assertRejectedWithoutSession(response);
        assertThat(sessionCount(userId)).isZero();
        assertThat(verifiedEventCount(userId)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT email_verified FROM users WHERE id = ?", Boolean.class, userId))
                .isFalse();
    }

    @Test
    void suspensionCommittedDuringVerificationIsNotOverwritten() throws Exception {
        String email = uniqueEmail("suspend-race");
        UUID userId = registerAndReadUserId(email);
        String code = latestCode(userId);

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<ResponseEntity<Map>> verification = transactionTemplate.execute(status -> {
                // Same row lock as the admin status change; verification must wait for it.
                jdbcTemplate.update(
                        "UPDATE users SET status = 'SUSPENDED', token_version = token_version + 1 WHERE id = ?", userId);
                Future<ResponseEntity<Map>> pending = executor.submit(() ->
                        http.postForEntity("/auth/verify-email", body(email, code), Map.class));
                assertThatThrownBy(() -> pending.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return pending;
            });
            assertRejectedWithoutSession(verification.get(20, TimeUnit.SECONDS));
        }

        assertThat(jdbcTemplate.queryForMap("SELECT status, token_version FROM users WHERE id = ?", userId))
                .containsEntry("status", "SUSPENDED")
                .containsEntry("token_version", 1);
        assertThat(sessionCount(userId)).isZero();
    }

    @Test
    void expiredCodeIsRejected() {
        String email = uniqueEmail("expired");
        UUID userId = registerAndReadUserId(email);
        String code = latestCode(userId);
        jdbcTemplate.update(
                "UPDATE email_verification_codes SET expires_at = now() - interval '1 second' WHERE user_id = ?",
                userId);

        ResponseEntity<Map> response =
                http.postForEntity("/auth/verify-email", body(email, code), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorCode(response)).isEqualTo("INVALID_CODE");
    }

    @Test
    void unknownEmailGetsTheSameInvalidCodeError() {
        ResponseEntity<Map> response = http.postForEntity(
                "/auth/verify-email", body(uniqueEmail("nobody"), "123456"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorCode(response)).isEqualTo("INVALID_CODE");
    }

    @Test
    void codeMustBeSixDigits() {
        String email = uniqueEmail("format");
        registerAndReadUserId(email);

        ResponseEntity<Map> response =
                http.postForEntity("/auth/verify-email", body(email, "12ab"), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(response)).isEqualTo("VALIDATION_ERROR");
        assertThat(fieldErrors(response)).containsKey("code");
    }

    @Test
    void legacyApiPrefixMountsTheSameHandler() {
        String email = uniqueEmail("legacy");
        UUID userId = registerAndReadUserId(email);

        ResponseEntity<Map> response = http.postForEntity(
                "/api/auth/verify-email", body(email, latestCode(userId)), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private static void assertRejectedWithoutSession(ResponseEntity<Map> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorCode(response)).isEqualTo("INVALID_CODE");
        assertThat(responseCookies(response)).isNullOrEmpty();
        assertThat(response.getBody()).doesNotContainKeys("token", "accessToken", "user");
    }

    private int sessionCount(UUID userId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE user_id = ?", Integer.class, userId);
    }

    private int verifiedEventCount(UUID userId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = 'user.verified.v1'",
                Integer.class, userId);
    }

    private UUID registerAndReadUserId(String email) {
        assertThat(http.postForEntity("/auth/register", registrationBody(email), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
    }

    private String latestCode(UUID userId) {
        return jdbcTemplate.queryForObject("""
                SELECT payload #>> '{variables,code}' FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'email.requested.v1'
                ORDER BY occurred_at DESC LIMIT 1
                """, String.class, userId);
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
    }

    private static Map<String, Object> registrationBody(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Sokha");
        body.put("email", email);
        body.put("password", "Secret#123");
        body.put("confirmPassword", "Secret#123");
        body.put("phone", "012345678");
        return body;
    }

    private static Map<String, Object> body(String email, String code) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("code", code);
        return body;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> userOf(ResponseEntity<Map> response) {
        return (Map<String, Object>) response.getBody().get("user");
    }

    private static List<String> responseCookies(ResponseEntity<Map> response) {
        return response.getHeaders().get(HttpHeaders.SET_COOKIE);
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

    private static Map<String, Object> jwtClaims(String token) throws Exception {
        SignedJWT jwt = SignedJWT.parse(token);
        assertThat(jwt.verify(new RSASSAVerifier(TestJwtFactory.publicJwk()))).isTrue();
        JWTClaimsSet claims = jwt.getJWTClaimsSet();
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("iss", claims.getIssuer());
        values.put("sub", claims.getSubject());
        values.put("role", claims.getStringClaim("role"));
        values.put("ver", ((Number) claims.getClaim("ver")).intValue());
        claims.getJWTID();
        values.put("jti", claims.getJWTID());
        return values;
    }

    private static List<String> audienceOf(String token) throws Exception {
        return SignedJWT.parse(token).getJWTClaimsSet().getAudience();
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
