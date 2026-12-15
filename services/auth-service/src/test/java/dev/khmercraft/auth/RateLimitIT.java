package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.auth.service.RateLimiter;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * Redis-backed credential rate limits (spec §8.6, SECURITY_ARCHITECTURE §5, SEC-2): login per
 * IP+email, registration per IP, password reset/resend per IP+email; {@code 429 RATE_LIMITED} with a
 * {@code Retry-After}; and the BR-51 lockout still answering {@code 423} at the budget edge.
 */
@TestPropertySource(properties = {
        "khmercraft.security.rate-limit.login-limit=5",
        "khmercraft.security.rate-limit.registration-limit=2",
        "khmercraft.security.rate-limit.password-limit=2"
})
class RateLimitIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redis;

    @BeforeEach
    void clearBudgets() {
        Set<String> keys = redis.keys(RateLimiter.KEY_PREFIX + "*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    @Test
    void loginIsLimitedPerIpAndEmailAndStoresItsWindowInRedis() {
        String email = uniqueEmail("rate-login");
        String other = uniqueEmail("rate-other");
        registerVerified(email);
        registerVerified(other);

        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThat(login(email, PASSWORD).getStatusCode()).as("attempt %s", attempt).isEqualTo(HttpStatus.OK);
        }

        ResponseEntity<Map> limited = login(email, PASSWORD);

        assertThat(limited.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(errorCode(limited)).isEqualTo("RATE_LIMITED");
        String retryAfter = limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER);
        assertThat(retryAfter).isNotNull();
        assertThat(Long.parseLong(retryAfter)).isBetween(1L, 15L * 60L);
        assertThat(limited.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();

        Set<String> keys = redis.keys(RateLimiter.KEY_PREFIX + "login:*");
        assertThat(keys).hasSize(1);
        String key = keys.iterator().next();
        assertThat(key).doesNotContain(email);
        assertThat(redis.getExpire(key, TimeUnit.SECONDS)).isPositive().isLessThanOrEqualTo(15L * 60L);

        // A different email from the same address has its own budget.
        assertThat(login(other, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    /** AUTH-4: the database lockout answers 423 even when the login budget is spent. */
    @Test
    void lockoutTakesPrecedenceOverTheLoginRateLimit() {
        String email = uniqueEmail("rate-lock");
        registerVerified(email);

        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThat(login(email, "Wrong#1234").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        ResponseEntity<Map> locked = login(email, PASSWORD);

        assertThat(locked.getStatusCode()).isEqualTo(HttpStatus.LOCKED);
        assertThat(errorCode(locked)).isEqualTo("ACCOUNT_LOCKED");
    }

    @Test
    void registrationIsLimitedPerIpWithTheVersionedEnvelope() {
        assertThat(register(uniqueEmail("rate-reg-1")).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(register(uniqueEmail("rate-reg-2")).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<Map> limited = http.postForEntity(
                "/api/v1/auth/register", registrationBody(uniqueEmail("rate-reg-3")), Map.class);

        assertThat(limited.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(limited.getHeaders().getContentType().toString()).startsWith("application/problem+json");
        assertThat(String.valueOf(limited.getBody().get("code"))).isEqualTo("RATE_LIMITED");
        String retryAfter = limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER);
        assertThat(Long.parseLong(retryAfter)).isBetween(1L, 60L * 60L);
    }

    @Test
    void passwordResetAndResendShareTheIpAndEmailBudget() {
        String email = uniqueEmail("rate-reset");
        String other = uniqueEmail("rate-reset-other");

        assertThat(forgot(email).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(forgot(email).getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> limitedForgot = forgot(email);
        assertThat(limitedForgot.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(errorCode(limitedForgot)).isEqualTo("RATE_LIMITED");
        assertThat(limitedForgot.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNotNull();

        // Resend-code belongs to the same documented "password reset / resend" group.
        ResponseEntity<Map> limitedResend = http.postForEntity(
                "/auth/resend-code", emailBody(email), Map.class);
        assertThat(limitedResend.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(errorCode(limitedResend)).isEqualTo("RATE_LIMITED");

        // A different address is unaffected.
        assertThat(forgot(other).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<Map> login(String email, String password) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", password);
        return http.postForEntity("/auth/login", body, Map.class);
    }

    private ResponseEntity<Map> register(String email) {
        return http.postForEntity("/auth/register", registrationBody(email), Map.class);
    }

    private ResponseEntity<Map> forgot(String email) {
        return http.postForEntity("/auth/forgot-password", emailBody(email), Map.class);
    }

    private void registerVerified(String email) {
        assertThat(register(email).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID userId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE id = ?", userId);
    }

    private static Map<String, Object> emailBody(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        return body;
    }

    private static Map<String, Object> registrationBody(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Sokha");
        body.put("email", email);
        body.put("password", PASSWORD);
        body.put("confirmPassword", PASSWORD);
        return body;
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
