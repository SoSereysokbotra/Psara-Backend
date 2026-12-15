package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.khmercraft.auth.service.AccessTokenDenylist;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.ParseException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Logout (spec §9 row 3, §19.6, §20.1): {@code 200 {message}}, both cookies cleared, the presented
 * refresh family revoked, the access {@code jti} denylisted until expiry; public and idempotent.
 */
class LogoutIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private AccessTokenDenylist denylist;

    @Test
    void logoutRevokesRefreshDenylistsAccessAndClearsCookies() throws ParseException {
        String email = uniqueEmail("logout");
        registerVerified(email);
        Session session = login(email);

        ResponseEntity<Map> response = logout(session.refreshToken(), session.accessToken(), Carrier.BEARER);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsOnlyKeys("message");
        assertThat(response.getBody().get("message")).isEqualTo("Logged out successfully");
        assertCookiesCleared(response);

        assertThat(revokedAt(session.refreshToken())).isNotNull();
        assertThat(errorCode(refresh(session.refreshToken()))).isEqualTo("INVALID_REFRESH_TOKEN");

        JWTClaimsSet claims = SignedJWT.parse(session.accessToken()).getJWTClaimsSet();
        String key = AccessTokenDenylist.KEY_PREFIX + claims.getJWTID();
        assertThat(redis.hasKey(key)).isTrue();
        assertThat(redis.getExpire(key)).isPositive().isLessThanOrEqualTo(900L);
        assertThat(redis.opsForValue().get(key)).doesNotContain(session.accessToken());
        assertThat(denylist.isDenied(claims.getJWTID())).isTrue();
    }

    @Test
    void accessCookieIsDenylistedLikeABearerToken() throws ParseException {
        String email = uniqueEmail("logout-cookie");
        registerVerified(email);
        Session session = login(email);

        ResponseEntity<Map> response = logout(session.refreshToken(), session.accessToken(), Carrier.COOKIE);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(denylist.isDenied(SignedJWT.parse(session.accessToken()).getJWTClaimsSet().getJWTID()))
                .isTrue();
    }

    /** "Revoke the whole refresh-token family": a rotated-away token still takes its successors down. */
    @Test
    void logoutWithAnOlderFamilyTokenRevokesItsSuccessors() {
        String email = uniqueEmail("logout-family");
        registerVerified(email);
        Session session = login(email);
        String rotated = cookieValue(cookie(
                refresh(session.refreshToken()).getHeaders().get(HttpHeaders.SET_COOKIE), "khmercraft_refresh"));
        assertThat(revokedAt(rotated)).isNull();

        ResponseEntity<Map> response = logout(session.refreshToken(), null, Carrier.NONE);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(revokedAt(rotated)).isNotNull();
        assertThat(errorCode(refresh(rotated))).isEqualTo("INVALID_REFRESH_TOKEN");
    }

    /** Parallel sessions are separate families: logging one device out leaves the other signed in. */
    @Test
    void logoutLeavesOtherSessionsAndOtherUsersUntouched() {
        String email = uniqueEmail("logout-device");
        registerVerified(email);
        Session phone = login(email);
        Session laptop = login(email);
        String otherEmail = uniqueEmail("logout-other");
        registerVerified(otherEmail);
        Session otherUser = login(otherEmail);

        assertThat(logout(phone.refreshToken(), phone.accessToken(), Carrier.BEARER).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        assertThat(revokedAt(laptop.refreshToken())).isNull();
        assertThat(revokedAt(otherUser.refreshToken())).isNull();
        assertThat(refresh(laptop.refreshToken()).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(refresh(otherUser.refreshToken()).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void logoutIsIdempotent() {
        String email = uniqueEmail("logout-twice");
        registerVerified(email);
        Session session = login(email);

        ResponseEntity<Map> first = logout(session.refreshToken(), session.accessToken(), Carrier.BEARER);
        Object firstRevokedAt = revokedAt(session.refreshToken());
        ResponseEntity<Map> second = logout(session.refreshToken(), session.accessToken(), Carrier.BEARER);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertCookiesCleared(second);
        assertThat(revokedAt(session.refreshToken())).isEqualTo(firstRevokedAt);
    }

    /** Public endpoint negative case (A-19): no credentials at all is still a clean, cleared logout. */
    @Test
    void logoutWithoutAnyTokenStillClearsCookies() {
        ResponseEntity<Map> response = logout(null, null, Carrier.NONE);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsEntry("message", "Logged out successfully");
        assertCookiesCleared(response);
    }

    /** Unknown refresh value and a forged access token change nothing and are not errors. */
    @Test
    void unknownRefreshAndInvalidAccessTokenChangeNothing() {
        Long denylistedBefore = denylistSize();

        ResponseEntity<Map> response = logout("not-a-real-refresh-token", "not.a.jwt", Carrier.BEARER);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertCookiesCleared(response);
        assertThat(denylistSize()).isEqualTo(denylistedBefore);
    }

    @Test
    void legacyAndVersionedPrefixesLogOutToo() {
        for (String prefix : List.of("/api/auth", "/api/v1/auth")) {
            String email = uniqueEmail("logout-prefix");
            registerVerified(email);
            Session session = login(email);

            ResponseEntity<Map> response = http.postForEntity(
                    prefix + "/logout",
                    request(session.refreshToken(), session.accessToken(), Carrier.BEARER),
                    Map.class);

            assertThat(response.getStatusCode()).as(prefix).isEqualTo(HttpStatus.OK);
            assertCookiesCleared(response);
            assertThat(revokedAt(session.refreshToken())).as(prefix).isNotNull();
        }
    }

    private enum Carrier { NONE, BEARER, COOKIE }

    private record Session(String accessToken, String refreshToken) {
    }

    private void registerVerified(String email) {
        assertThat(http.postForEntity("/auth/register", registrationBody(email), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE email = ?", email);
    }

    private Session login(String email) {
        ResponseEntity<Map> login = http.postForEntity("/auth/login", loginBody(email), Map.class);
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<String> cookies = login.getHeaders().get(HttpHeaders.SET_COOKIE);
        return new Session(
                String.valueOf(login.getBody().get("accessToken")),
                cookieValue(cookie(cookies, "khmercraft_refresh")));
    }

    private ResponseEntity<Map> logout(String refreshToken, String accessToken, Carrier carrier) {
        return http.postForEntity("/auth/logout", request(refreshToken, accessToken, carrier), Map.class);
    }

    private ResponseEntity<Map> refresh(String refreshToken) {
        return http.postForEntity("/auth/refresh", request(refreshToken, null, Carrier.NONE), Map.class);
    }

    private static HttpEntity<Void> request(String refreshToken, String accessToken, Carrier carrier) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        StringBuilder cookieHeader = new StringBuilder();
        if (refreshToken != null) {
            cookieHeader.append("khmercraft_refresh=").append(refreshToken);
        }
        if (accessToken != null && carrier == Carrier.COOKIE) {
            if (!cookieHeader.isEmpty()) {
                cookieHeader.append("; ");
            }
            cookieHeader.append("khmercraft_access=").append(accessToken);
        }
        if (!cookieHeader.isEmpty()) {
            headers.add(HttpHeaders.COOKIE, cookieHeader.toString());
        }
        if (accessToken != null && carrier == Carrier.BEARER) {
            headers.setBearerAuth(accessToken);
        }
        return new HttpEntity<>(headers);
    }

    private static void assertCookiesCleared(ResponseEntity<Map> response) {
        List<String> cookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(cookies).isNotNull().hasSize(2);
        for (String name : List.of("khmercraft_access", "khmercraft_refresh")) {
            String header = cookie(cookies, name);
            assertThat(header).startsWith(name + "=;")
                    .contains("Max-Age=0")
                    .contains("Path=/")
                    .contains("HttpOnly")
                    .contains("SameSite=Lax");
        }
    }

    private Object revokedAt(String refreshToken) {
        return jdbcTemplate.queryForObject(
                "SELECT revoked_at FROM refresh_tokens WHERE token_hash = ?", Object.class, sha256(refreshToken));
    }

    private Long denylistSize() {
        return (long) redis.keys(AccessTokenDenylist.KEY_PREFIX + "*").size();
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
