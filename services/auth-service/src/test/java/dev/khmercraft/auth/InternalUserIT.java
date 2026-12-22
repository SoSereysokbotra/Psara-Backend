package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.security.ServiceTokens;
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

/** §20.17 {@code GET /internal/users/{id}}: a user's contact details, for another service only. */
class InternalUserIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ServiceTokens NOTIFICATION_SIDE =
            new ServiceTokens("notification-service", SERVICE_TOKEN_SECRET, Clock.systemUTC());
    private static final ServiceTokens ADMIN_SIDE =
            new ServiceTokens("admin-service", SERVICE_TOKEN_SECRET, Clock.systemUTC());

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void anotherServiceReadsAUsersContactDetails() throws IOException {
        String email = "internal-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
        UUID id = register(email);
        jdbcTemplate.update("UPDATE users SET phone = '+85512345678' WHERE id = ?", id);

        ResponseEntity<JsonNode> found = lookup(id, NOTIFICATION_SIDE.mint("auth-service"));
        assertThat(found.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = found.getBody();
        assertThat(body.path("id").asText()).isEqualTo(id.toString());
        assertThat(body.path("name").asText()).isEqualTo("Sokha");
        assertThat(body.path("email").asText()).isEqualTo(email);
        assertThat(body.path("phone").asText()).isEqualTo("+85512345678");
        assertThat(body.path("role").asText()).isEqualTo("BUYER");
        assertThat(body.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(fieldNames(body)).as("the shared fixture's fields, and nothing internal")
                .containsExactlyElementsOf(fieldNames(fixture()));

        ResponseEntity<JsonNode> unknown = lookup(UUID.randomUUID(), NOTIFICATION_SIDE.mint("auth-service"));
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(unknown.getBody().at("/error/code").asText()).isEqualTo("USER_NOT_FOUND");
    }

    @Test
    void onlyAServiceGetsIn() {
        UUID id = register("internal-denied-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev");
        assertThat(lookup(id, null).getStatusCode()).isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
        ServiceTokens forged = new ServiceTokens("notification-service", "not-the-shared-secret-at-all-000000", Clock.systemUTC());
        assertThat(lookup(id, forged.mint("auth-service")).getStatusCode())
                .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
    }

    @Test
    void adminServiceReadsABatchSearchesOwnersAndCountsAccounts() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        UUID first = register("batch-" + tag + "-a@example.dev");
        UUID second = register("batch-" + tag + "-b@example.dev");
        String token = ADMIN_SIDE.mint("auth-service");

        ResponseEntity<JsonNode> batch = call(HttpMethod.POST, "/internal/users/batch",
                Map.of("ids", List.of(first, second, UUID.randomUUID())), token);
        assertThat(batch.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(batch.getBody().path("users")).hasSize(2);
        assertThat(batch.getBody().path("users").get(0).path("createdAt").asText()).isNotBlank();
        assertThat(batch.getBody().toString()).doesNotContain("password").doesNotContain("tokenVersion");

        List<UUID> tooMany = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            tooMany.add(UUID.randomUUID());
        }
        assertThat(call(HttpMethod.POST, "/internal/users/batch", Map.of("ids", tooMany), token).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        JsonNode ids = call(HttpMethod.GET, "/internal/users/ids?q=BATCH-" + tag, null, token).getBody();
        assertThat(ids.path("ids").toString()).contains(first.toString()).contains(second.toString());
        assertThat(call(HttpMethod.GET, "/internal/users/ids?q=%25", null, token).getBody().path("ids"))
                .as("a wildcard is a literal, not match-everything").isEmpty();
        assertThat(call(HttpMethod.GET, "/internal/users/ids?q=", null, token).getBody().path("ids")).isEmpty();

        jdbcTemplate.update("UPDATE users SET role = 'SELLER', status = 'SUSPENDED' WHERE id = ?", second);
        JsonNode stats = call(HttpMethod.GET, "/internal/admin/user-stats?since=2000-01-01T00:00:00Z", null, token)
                .getBody();
        long sellers = jdbcTemplate.queryForObject("SELECT count(*) FROM users WHERE role = 'SELLER'", Long.class);
        long buyers = jdbcTemplate.queryForObject("SELECT count(*) FROM users WHERE role = 'BUYER'", Long.class);
        long suspended = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM users WHERE role = 'SELLER' AND status = 'SUSPENDED'", Long.class);
        assertThat(stats.path("sellerAccounts").asLong()).isEqualTo(sellers);
        assertThat(stats.path("sellersSince").asLong()).isEqualTo(sellers);
        assertThat(stats.path("suspendedSellers").asLong()).isEqualTo(suspended).isPositive();
        assertThat(stats.path("buyerAccounts").asLong()).isEqualTo(buyers);
        assertThat(call(HttpMethod.GET, "/internal/admin/user-stats?since=2999-01-01T00:00:00Z", null, token)
                .getBody().path("buyersSince").asLong()).isZero();
        assertThat(call(HttpMethod.GET, "/internal/admin/user-stats?since=2000-01-01T00:00:00Z", null, null)
                .getStatusCode()).isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
    }

    private ResponseEntity<JsonNode> call(HttpMethod method, String path, Object body, String serviceToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (serviceToken != null) {
            headers.set(ServiceTokens.HEADER, serviceToken);
        }
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> lookup(UUID id, String serviceToken) {
        HttpHeaders headers = new HttpHeaders();
        if (serviceToken != null) {
            headers.set(ServiceTokens.HEADER, serviceToken);
        }
        return http.exchange("/internal/users/" + id, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
    }

    private UUID register(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Sokha");
        body.put("email", email);
        body.put("password", PASSWORD);
        body.put("confirmPassword", PASSWORD);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        assertThat(http.postForEntity("/auth/register", new HttpEntity<>(body, headers), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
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
        return JSON.readTree(Files.readString(directory.resolve("contracts/fixtures/internal/user-response.json")));
    }
}
