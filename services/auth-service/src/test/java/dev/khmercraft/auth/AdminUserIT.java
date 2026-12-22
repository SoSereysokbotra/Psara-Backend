package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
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
 * Admin user management (spec §9 row 60, §20.13, ADMIN-1): paged search, suspension bumps the token
 * version and revokes every refresh family, reactivation restores access, the routes require ADMIN,
 * and an unknown user is {@code 404}.
 *
 * <p>The `admin_audit_log` row required by §9 row 60 lives in admin-service; every actual change appends
 * `admin.action.performed.v1` in the same transaction for it (Q-124).
 */
class AdminUserIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void listsUsersWithSearchPagingAndFilters() {
        String token = "list-" + UUID.randomUUID().toString().substring(0, 8);
        String admin = adminAccount("list-admin").access();
        for (int i = 0; i < 3; i++) {
            register(token + "-" + i + "@example.dev");
        }

        ResponseEntity<Map> firstPage = list(admin, "search=" + token + "&limit=2");
        assertThat(firstPage.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(firstPage.getBody()).containsOnlyKeys("users", "total", "page", "limit", "totalPages");
        assertThat((List<?>) firstPage.getBody().get("users")).hasSize(2);
        assertThat(firstPage.getBody().get("total")).isEqualTo(3);
        assertThat(firstPage.getBody().get("page")).isEqualTo(1);
        assertThat(firstPage.getBody().get("limit")).isEqualTo(2);
        assertThat(firstPage.getBody().get("totalPages")).isEqualTo(2);

        assertThat((List<?>) get(list(admin, "search=" + token + "&page=2&limit=2")).get("users"))
                .hasSize(1);

        // Filters combine with the search and are strict.
        assertThat(get(list(admin, "search=" + token + "&role=BUYER")).get("total")).isEqualTo(3);
        assertThat(get(list(admin, "search=" + token + "&role=ADMIN")).get("total")).isEqualTo(0);
        assertThat(get(list(admin, "search=" + token + "&status=ACTIVE")).get("total")).isEqualTo(3);
        assertThat(get(list(admin, "search=" + token + "&status=SUSPENDED")).get("total")).isEqualTo(0);

        // The list never leaks credentials or internal counters.
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> users = (List<Map<String, Object>>) firstPage.getBody().get("users");
        assertThat(users.get(0)).doesNotContainKeys("passwordHash", "tokenVersion", "failedLoginAttempts");

        // LIKE metacharacters are matched literally, not as wildcards.
        assertThat(get(list(admin, "search=%25")).get("total")).isEqualTo(0);

        // /api/v1 alias answers the same contract.
        ResponseEntity<Map> alias = http.exchange(
                "/api/v1/admin/users?search=" + token,
                HttpMethod.GET,
                new HttpEntity<>(headers(admin)),
                Map.class);
        assertThat(alias.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(alias.getBody().get("total")).isEqualTo(3);
    }

    @Test
    void suspensionBumpsTheVersionRevokesSessionsAndPublishesTheEvent() {
        String buyerEmail = uniqueEmail("suspend");
        UUID buyerId = register(buyerEmail);
        String buyerAccess = login(buyerEmail);
        String buyerRefresh = loginRefreshCookie(buyerEmail);
        AdminSession admin = adminAccount("suspend-admin");

        ResponseEntity<Map> suspended = changeStatus(admin.access(), buyerId, "SUSPENDED", "Spam");

        assertThat(suspended.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(userOf(suspended).get("status")).isEqualTo("SUSPENDED");
        assertThat(userOf(suspended).get("id")).isEqualTo(buyerId.toString());

        assertThat(jdbcTemplate.queryForObject(
                "SELECT token_version FROM users WHERE id = ?", Integer.class, buyerId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM refresh_tokens WHERE user_id = ? AND revoked_at IS NULL",
                Integer.class,
                buyerId)).isZero();

        // A live access token is stale immediately, the refresh cookie no longer rotates, and
        // logging in again is refused for an inactive account (ADMIN-1).
        ResponseEntity<Map> me = http.exchange(
                "/auth/me", HttpMethod.GET, new HttpEntity<>(headers(buyerAccess)), Map.class);
        assertThat(me.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(me)).isEqualTo("TOKEN_STALE");

        ResponseEntity<Map> refresh = http.postForEntity(
                "/auth/refresh", cookieRequest(buyerRefresh), Map.class);
        assertThat(refresh.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorCode(refresh)).isEqualTo("INVALID_REFRESH_TOKEN");

        assertThat(loginStatus(buyerEmail)).isEqualTo(HttpStatus.FORBIDDEN);

        String payload = jdbcTemplate.queryForObject("""
                SELECT payload::text FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'user.suspended.v1'
                """, String.class, buyerId);
        assertThat(payload)
                .contains(buyerId.toString())
                .contains("reason")
                .contains("Spam")
                .contains(admin.id().toString());

        String audit = jdbcTemplate.queryForObject("""
                SELECT payload::text FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'admin.action.performed.v1'
                """, String.class, admin.id());
        assertThat(audit)
                .contains("\"action\": \"USER_SUSPENDED\"")
                .contains("\"entityType\": \"user\"")
                .contains("\"entityId\": \"" + buyerId + "\"")
                .contains("\"before\": {\"status\": \"ACTIVE\"}")
                .contains("\"after\": {\"status\": \"SUSPENDED\"}")
                .contains("\"reason\": \"Spam\"")
                .contains("\"ip\": \"127.0.0.1\"");
    }

    @Test
    void reactivationBumpsAgainAndAllowsLogin() {
        String buyerEmail = uniqueEmail("reactivate");
        UUID buyerId = register(buyerEmail);
        String admin = adminAccount("reactivate-admin").access();

        assertThat(changeStatus(admin, buyerId, "SUSPENDED", null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> reactivated = changeStatus(admin, buyerId, "ACTIVE", null);

        assertThat(reactivated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(userOf(reactivated).get("status")).isEqualTo("ACTIVE");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT token_version FROM users WHERE id = ?", Integer.class, buyerId)).isEqualTo(2);
        assertThat(loginStatus(buyerEmail)).isEqualTo(HttpStatus.OK);

        // The versioned alias performs the same transition.
        assertThat(http.exchange(
                "/api/v1/admin/users/" + buyerId + "/status",
                HttpMethod.PATCH,
                json(Map.of("status", "SUSPENDED"), admin),
                Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void repeatingTheCurrentStatusChangesNothing() {
        String buyerEmail = uniqueEmail("repeat");
        UUID buyerId = register(buyerEmail);
        AdminSession adminSession = adminAccount("repeat-admin");
        String admin = adminSession.access();

        assertThat(changeStatus(admin, buyerId, "SUSPENDED", "First").getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(changeStatus(admin, buyerId, "SUSPENDED", "Again").getStatusCode())
                .isEqualTo(HttpStatus.OK);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT token_version FROM users WHERE id = ?", Integer.class, buyerId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'user.suspended.v1'
                """, Integer.class, buyerId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'admin.action.performed.v1'
                """, Integer.class, adminSession.id())).as("a repeat is not audited").isEqualTo(1);
    }

    @Test
    void onlyAdminsCanUseTheRoutes() {
        assertThat(http.getForEntity("/api/admin/users", Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        String buyerEmail = uniqueEmail("not-admin");
        UUID buyerId = register(buyerEmail);
        String buyer = login(buyerEmail);

        ResponseEntity<Map> list = http.exchange(
                "/api/admin/users", HttpMethod.GET, new HttpEntity<>(headers(buyer)), Map.class);
        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<Map> patch = changeStatus(buyer, buyerId, "SUSPENDED", null);
        assertThat(patch.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(errorCode(patch)).isEqualTo("FORBIDDEN");
    }

    @Test
    void unknownUsersAndInvalidInputAreRejected() {
        String admin = adminAccount("invalid-admin").access();

        ResponseEntity<Map> missing = changeStatus(admin, UUID.randomUUID(), "SUSPENDED", null);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(errorCode(missing)).isEqualTo("USER_NOT_FOUND");

        UUID target = register(uniqueEmail("invalid-target"));
        assertThat(changeStatus(admin, target, "DELETED", null).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        Map<String, Object> longReason = new LinkedHashMap<>();
        longReason.put("status", "SUSPENDED");
        longReason.put("reason", "x".repeat(301));
        assertThat(http.exchange(
                "/api/admin/users/" + target + "/status",
                HttpMethod.PATCH,
                json(longReason, admin),
                Map.class).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        Map<String, Object> unknownField = new LinkedHashMap<>();
        unknownField.put("status", "SUSPENDED");
        unknownField.put("actorId", UUID.randomUUID().toString());
        assertThat(http.exchange(
                "/api/admin/users/" + target + "/status",
                HttpMethod.PATCH,
                json(unknownField, admin),
                Map.class).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        assertThat(http.exchange(
                "/api/admin/users/not-a-uuid/status",
                HttpMethod.PATCH,
                json(Map.of("status", "SUSPENDED"), admin),
                Map.class).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        assertThat(list(admin, "role=OWNER").getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(list(admin, "status=DELETED").getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(list(admin, "page=0").getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(list(admin, "limit=0").getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(list(admin, "limit=101").getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    private AdminSession adminAccount(String prefix) {
        String email = uniqueEmail(prefix);
        UUID id = register(email);
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", id);
        return new AdminSession(login(email), id);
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

    private String login(String email) {
        ResponseEntity<Map> response = loginResponse(email);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return String.valueOf(response.getBody().get("accessToken"));
    }

    private HttpStatus loginStatus(String email) {
        return HttpStatus.valueOf(loginResponse(email).getStatusCode().value());
    }

    private ResponseEntity<Map> loginResponse(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", PASSWORD);
        return http.postForEntity("/auth/login", json(body), Map.class);
    }

    private String loginRefreshCookie(String email) {
        ResponseEntity<Map> response = loginResponse(email);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<String> cookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(cookies).isNotNull();
        String setCookie = cookies.stream()
                .filter(cookie -> cookie.startsWith("khmercraft_refresh="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing refresh cookie"));
        return setCookie.substring(0, setCookie.indexOf(';')).split("=", 2)[1];
    }

    private ResponseEntity<Map> list(String access, String query) {
        return http.exchange(
                "/api/admin/users?" + query, HttpMethod.GET, new HttpEntity<>(headers(access)), Map.class);
    }

    private ResponseEntity<Map> changeStatus(
            String access, UUID userId, String status, String reason) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        if (reason != null) {
            body.put("reason", reason);
        }
        return http.exchange(
                "/api/admin/users/" + userId + "/status",
                HttpMethod.PATCH,
                json(body, access),
                Map.class);
    }

    private static Map<String, Object> get(ResponseEntity<Map> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> userOf(ResponseEntity<Map> response) {
        return (Map<String, Object>) response.getBody().get("user");
    }

    private static HttpEntity<Map<String, Object>> json(Map<String, Object> body, String accessToken) {
        return new HttpEntity<>(body, headers(accessToken));
    }

    private static HttpEntity<Map<String, Object>> json(Map<String, Object> body) {
        return json(body, null);
    }

    private static HttpEntity<Void> cookieRequest(String refreshToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, "khmercraft_refresh=" + refreshToken);
        return new HttpEntity<>(headers);
    }

    private static HttpHeaders headers(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (accessToken != null) {
            headers.setBearerAuth(accessToken);
        }
        return headers;
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
    }

    @SuppressWarnings("unchecked")
    private static String errorCode(ResponseEntity<Map> response) {
        Map<String, Object> error = (Map<String, Object>) response.getBody().get("error");
        return String.valueOf(error.get("code"));
    }

    private record AdminSession(String access, UUID id) {
    }
}
