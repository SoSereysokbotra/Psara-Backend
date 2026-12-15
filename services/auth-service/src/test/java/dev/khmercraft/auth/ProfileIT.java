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
 * Profile (spec §9 row 36, §20.1 {@code GET /auth/me}, §20.16 {@code PATCH /api/auth/me}): the safe
 * projection, optional-field update, {@code user.profile.updated.v1}, validation and tenant scoping.
 */
class ProfileIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void getReturnsTheSafeUserProjection() {
        String email = uniqueEmail("me");
        UUID userId = register(email);
        String access = login(email);

        ResponseEntity<Map> response = get("/auth/me", access);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> user = user(response);
        assertThat(user).containsOnlyKeys(
                "id", "name", "email", "phone", "role", "status", "emailVerified", "locale", "avatarMediaId");
        assertThat(user.get("id")).isEqualTo(userId.toString());
        assertThat(user.get("name")).isEqualTo("Sokha");
        assertThat(user.get("email")).isEqualTo(email);
        assertThat(user.get("role")).isEqualTo("BUYER");
        assertThat(user.get("status")).isEqualTo("ACTIVE");
        assertThat(user.get("emailVerified")).isEqualTo(true);
        assertThat(user.get("locale")).isEqualTo("en");
        assertThat(user.get("avatarMediaId")).isNull();
        assertThat(user).doesNotContainKeys("passwordHash", "tokenVersion");
    }

    @Test
    void updateChangesOnlyTheProvidedFieldsAndPublishesTheEvent() {
        String email = uniqueEmail("update");
        UUID userId = register(email);
        String access = login(email);
        UUID avatarId = UUID.randomUUID();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "  Sokha Chan  ");
        body.put("phone", "  +85512345678 ");
        body.put("locale", "km");
        body.put("avatarMediaId", avatarId.toString());

        ResponseEntity<Map> response = patch("/api/auth/me", access, body);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> user = user(response);
        assertThat(user.get("name")).isEqualTo("Sokha Chan");
        assertThat(user.get("phone")).isEqualTo("+85512345678");
        assertThat(user.get("locale")).isEqualTo("km");
        assertThat(user.get("avatarMediaId")).isEqualTo(avatarId.toString());
        assertThat(user.get("email")).as("email is not editable here").isEqualTo(email);

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT name, phone, locale, avatar_media_id FROM users WHERE id = ?", userId);
        assertThat(row.get("name")).isEqualTo("Sokha Chan");
        assertThat(row.get("phone")).isEqualTo("+85512345678");
        assertThat(row.get("locale")).isEqualTo("km");
        assertThat(row.get("avatar_media_id")).isEqualTo(avatarId);

        String changed = jdbcTemplate.queryForObject("""
                SELECT payload::text FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'user.profile.updated.v1'
                """, String.class, userId);
        assertThat(changed)
                .contains(userId.toString())
                .contains("name")
                .contains("phone")
                .contains("locale")
                .contains("avatarMediaId");
    }

    @Test
    void anOmittedFieldKeepsItsStoredValue() {
        String email = uniqueEmail("partial");
        register(email);
        String access = login(email);
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("name", "Sokha Chan");
        first.put("phone", "+85512345678");
        patch("/api/auth/me", access, first);

        Map<String, Object> second = new LinkedHashMap<>();
        second.put("locale", "km");
        ResponseEntity<Map> response = patch("/api/auth/me", access, second);

        Map<String, Object> user = user(response);
        assertThat(user.get("name")).isEqualTo("Sokha Chan");
        assertThat(user.get("phone")).isEqualTo("+85512345678");
        assertThat(user.get("locale")).isEqualTo("km");
    }

    @Test
    void validationAndUnknownFieldsAreRejected() {
        String email = uniqueEmail("invalid");
        register(email);
        String access = login(email);

        assertThat(patch("/api/auth/me", access, Map.of("name", "A")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(patch("/api/auth/me", access, Map.of("phone", "123")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(patch("/api/auth/me", access, Map.of("locale", "fr")).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        Map<String, Object> emailChange = new LinkedHashMap<>();
        emailChange.put("email", "other@example.dev");
        ResponseEntity<Map> unknown = patch("/api/auth/me", access, emailChange);
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(unknown)).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void anotherUserCannotChangeThisProfile() {
        String first = uniqueEmail("owner");
        String second = uniqueEmail("other");
        UUID firstId = register(first);
        register(second);
        String firstAccess = login(first);
        String secondAccess = login(second);

        patch("/api/auth/me", secondAccess, Map.of("name", "Second User"));

        Map<String, Object> firstRow = jdbcTemplate.queryForMap(
                "SELECT name FROM users WHERE id = ?", firstId);
        assertThat(firstRow.get("name")).isEqualTo("Sokha");
        assertThat(user(patch("/api/auth/me", firstAccess, Map.of("name", "First User"))).get("name"))
                .isEqualTo("First User");
    }

    @Test
    void anonymousCallersAreUnauthorizedAndEveryPrefixWorks() {
        assertThat(get("/auth/me", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(patch("/auth/me", null, Map.of("name", "Anonymous")).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        for (String prefix : List.of("/auth", "/api/auth", "/api/v1/auth")) {
            String email = uniqueEmail("prefix");
            register(email);
            String access = login(email);
            assertThat(get(prefix + "/me", access).getStatusCode()).as(prefix).isEqualTo(HttpStatus.OK);
            assertThat(patch(prefix + "/me", access, Map.of("name", "Prefix User")).getStatusCode())
                    .as(prefix)
                    .isEqualTo(HttpStatus.OK);
        }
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
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", PASSWORD);
        ResponseEntity<Map> response = http.postForEntity("/auth/login", json(body), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return String.valueOf(response.getBody().get("accessToken"));
    }

    private ResponseEntity<Map> get(String path, String accessToken) {
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(accessToken)), Map.class);
    }

    private ResponseEntity<Map> patch(String path, String accessToken, Map<String, Object> body) {
        return http.exchange(path, HttpMethod.PATCH, json(body, accessToken), Map.class);
    }

    private static HttpEntity<Map<String, Object>> json(Map<String, Object> body) {
        return json(body, null);
    }

    private static HttpEntity<Map<String, Object>> json(Map<String, Object> body, String accessToken) {
        return new HttpEntity<>(body, headers(accessToken));
    }

    private static HttpHeaders headers(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (accessToken != null) {
            headers.setBearerAuth(accessToken);
        }
        return headers;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> user(ResponseEntity<Map> response) {
        assertThat(response.getBody()).isNotNull();
        return (Map<String, Object>) response.getBody().get("user");
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
    }

    @SuppressWarnings("unchecked")
    private static String errorCode(ResponseEntity<Map> response) {
        Map<String, Object> error = (Map<String, Object>) response.getBody().get("error");
        return String.valueOf(error.get("code"));
    }
}
