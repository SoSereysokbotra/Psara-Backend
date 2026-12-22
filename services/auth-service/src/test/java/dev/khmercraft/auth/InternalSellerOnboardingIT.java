package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.security.ServiceTokens;
import dev.khmercraft.security.TokenClaims;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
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
 * BUG-043, Q-126: {@code POST /internal/users/{id}/seller-onboarding}, which store-service calls before it creates a
 * store. Its answer must keep the shape of {@code contracts/fixtures/internal/seller-onboarding-response.json}, the
 * fixture store-service's tests are served.
 */
class InternalSellerOnboardingIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ServiceTokens STORE_SIDE =
            new ServiceTokens("store-service", SERVICE_TOKEN_SECRET, Clock.systemUTC());
    private static final ServiceTokens ADMIN_SIDE =
            new ServiceTokens("admin-service", SERVICE_TOKEN_SECRET, Clock.systemUTC());

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void aVerifiedBuyerOpeningAStoreWithAPlanBecomesASellerWithANewSession() throws IOException {
        UUID id = register(true);

        ResponseEntity<JsonNode> promoted = onboard(id, Map.of("promoteToSeller", true), STORE_SIDE);
        assertThat(promoted.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = promoted.getBody();
        assertThat(fieldNames(body)).as("the shared fixture's fields").containsExactlyElementsOf(fieldNames(fixture()));
        assertThat(body.path("roleChanged").asBoolean()).isTrue();
        assertThat(body.path("setCookies")).hasSize(2);
        assertThat(body.path("setCookies").get(0).asText()).startsWith(TokenClaims.ACCESS_TOKEN_COOKIE + "=")
                .contains("HttpOnly");
        assertThat(body.path("setCookies").get(1).asText()).startsWith(TokenClaims.REFRESH_TOKEN_COOKIE + "=");
        assertThat(jdbcTemplate.queryForObject("SELECT role FROM users WHERE id = ?", String.class, id)).isEqualTo("SELLER");
        assertThat(jdbcTemplate.queryForMap("SELECT user_agent, ip FROM refresh_tokens WHERE user_id = ?", id))
                .as("the browser's address and agent, as store-service forwarded them")
                .containsEntry("user_agent", "Store-Browser/1.0").containsEntry("ip", "203.0.113.7");

        String access = body.path("setCookies").get(0).asText();
        String token = access.substring(access.indexOf('=') + 1, access.indexOf(';'));
        HttpHeaders bearer = new HttpHeaders();
        bearer.setBearerAuth(token);
        ResponseEntity<JsonNode> me = http.exchange("/auth/me", HttpMethod.GET, new HttpEntity<>(bearer), JsonNode.class);
        assertThat(me.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(me.getBody().toString()).contains("SELLER");

        ResponseEntity<JsonNode> again = onboard(id, Map.of("promoteToSeller", true), STORE_SIDE);
        assertThat(again.getBody().path("roleChanged").asBoolean()).as("already a seller").isFalse();
        assertThat(again.getBody().path("setCookies")).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM refresh_tokens WHERE user_id = ?", Long.class, id))
                .isEqualTo(1);
    }

    @Test
    void withoutAPlanOrPaymentMethodTheRoleStays() {
        UUID id = register(true);
        ResponseEntity<JsonNode> answer = onboard(id, Map.of("promoteToSeller", false), STORE_SIDE);
        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(answer.getBody().path("roleChanged").asBoolean()).isFalse();
        assertThat(answer.getBody().path("setCookies")).isEmpty();
        assertThat(jdbcTemplate.queryForObject("SELECT role FROM users WHERE id = ?", String.class, id)).isEqualTo("BUYER");
    }

    @Test
    void anUnverifiedInactiveOrUnknownAccountIsRefused() {
        UUID unverified = register(false);
        assertRefused(onboard(unverified, Map.of("promoteToSeller", true), STORE_SIDE), HttpStatus.FORBIDDEN,
                "EMAIL_NOT_VERIFIED");

        UUID suspended = register(true);
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", suspended);
        assertRefused(onboard(suspended, Map.of("promoteToSeller", true), STORE_SIDE), HttpStatus.FORBIDDEN,
                "ACCOUNT_INACTIVE");

        assertRefused(onboard(UUID.randomUUID(), Map.of("promoteToSeller", true), STORE_SIDE), HttpStatus.NOT_FOUND,
                "USER_NOT_FOUND");
        assertThat(jdbcTemplate.queryForObject("SELECT role FROM users WHERE id = ?", String.class, unverified))
                .isEqualTo("BUYER");
    }

    @Test
    void aMissingFlagIsRefused() {
        UUID id = register(true);
        assertRefused(onboard(id, Map.of(), STORE_SIDE), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
    }

    @Test
    void onlyStoreServiceGetsIn() {
        UUID id = register(true);
        assertRefused(onboard(id, Map.of("promoteToSeller", true), ADMIN_SIDE), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertThat(onboard(id, Map.of("promoteToSeller", true), null).getStatusCode())
                .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        ServiceTokens forged = new ServiceTokens("store-service", "not-the-shared-secret-at-all-000000", Clock.systemUTC());
        assertThat(onboard(id, Map.of("promoteToSeller", true), forged).getStatusCode())
                .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        assertThat(jdbcTemplate.queryForObject("SELECT role FROM users WHERE id = ?", String.class, id)).isEqualTo("BUYER");
    }

    private ResponseEntity<JsonNode> onboard(UUID id, Map<String, Object> body, ServiceTokens caller) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Forwarded-For", "203.0.113.7");
        headers.set(HttpHeaders.USER_AGENT, "Store-Browser/1.0");
        if (caller != null) {
            headers.set(ServiceTokens.HEADER, caller.mint("auth-service"));
        }
        return http.exchange("/internal/users/" + id + "/seller-onboarding", HttpMethod.POST,
                new HttpEntity<>(body, headers), JsonNode.class);
    }

    private static void assertRefused(ResponseEntity<JsonNode> response, HttpStatus status, String code) {
        assertThat(response.getStatusCode()).as(String.valueOf(response.getBody())).isEqualTo(status);
        assertThat(response.getBody().at("/error/code").asText()).isEqualTo(code);
    }

    private UUID register(boolean verified) {
        String email = "onboard-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Sokha");
        body.put("email", email);
        body.put("password", PASSWORD);
        body.put("confirmPassword", PASSWORD);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        assertThat(http.postForEntity("/auth/register", new HttpEntity<>(body, headers), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        UUID id = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        jdbcTemplate.update("UPDATE users SET email_verified = ? WHERE id = ?", verified, id);
        jdbcTemplate.update("DELETE FROM refresh_tokens WHERE user_id = ?", id);
        return id;
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static JsonNode fixture() throws IOException {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.isDirectory(directory.resolve("contracts"))) {
            directory = directory.getParent();
        }
        return JSON.readTree(Files.readString(
                directory.resolve("contracts/fixtures/internal/seller-onboarding-response.json")));
    }
}
