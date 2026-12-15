package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code POST /auth/register-seller} (spec §20.1, §9 row 6). Proves the role and session halves of
 * AUTH-12; its store-row half needs store-service and is re-asserted in P3 (Q-26).
 */
@ExtendWith(OutputCaptureExtension.class)
class SellerRegistrationIT extends AbstractIntegrationTest {

    private static final String PATH = "/auth/register-seller";
    private static final String PASSWORD = "Secret#123";
    private static final String WRONG_PASSWORD = "Wrong#1234";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Test
    void createsTheSellerStartsTheSessionAndPublishesTheStoreIntent() {
        String email = uniqueEmail("seller");

        ResponseEntity<JsonNode> response = post(PATH, body(email));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode json = response.getBody();
        assertThat(json.path("message").asText()).isEqualTo("Seller account created successfully");
        assertThat(json.path("user").path("role").asText()).isEqualTo("SELLER");
        assertThat(json.path("user").path("emailVerified").asBoolean()).isFalse();
        assertThat(json.path("token").asText()).isNotBlank().isEqualTo(json.path("accessToken").asText());
        assertThat(json.path("store").path("storeName").asText()).isEqualTo("Angkor Silk Studio");
        assertThat(json.path("store").path("slug").asText()).isEqualTo("angkor-silk-studio");
        assertSessionCookies(response);

        // The session works straight away and carries the seller role.
        ResponseEntity<JsonNode> me = me(json.path("accessToken").asText());
        assertThat(me.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(me.getBody().path("user").path("role").asText()).isEqualTo("SELLER");

        UUID userId = UUID.fromString(json.path("user").path("id").asText());
        assertThat(sellerEvent(userId))
                .containsEntry("email", email)
                .containsEntry("role", "SELLER")
                .containsEntry("store_id", json.path("store").path("id").asText())
                .containsEntry("slug", "angkor-silk-studio")
                .containsEntry("store_name", "Angkor Silk Studio")
                .containsEntry("category", "Weaving")
                .containsEntry("description", "Handwoven silk");
        assertThat(count("SELECT count(*) FROM outbox_events WHERE aggregate_id = ?"
                + " AND event_type = 'email.requested.v1'", userId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM email_verification_codes WHERE user_id = ?", userId)).isEqualTo(1);
    }

    @Test
    void upgradesAnActiveBuyerInPlaceWhenThePasswordMatches() {
        String email = uniqueEmail("upgrade");
        UUID userId = registerBuyer(email);
        Map<String, Object> request = body("  " + email.toUpperCase() + " ");
        request.put("name", "Another Name");

        ResponseEntity<JsonNode> response = post(PATH, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode user = response.getBody().path("user");
        assertThat(user.path("id").asText()).isEqualTo(userId.toString());
        assertThat(user.path("role").asText()).isEqualTo("SELLER");
        assertThat(user.path("name").asText()).isEqualTo("Sokha");
        assertSessionCookies(response);
        assertThat(role(userId)).isEqualTo("SELLER");
        assertThat(sellerEvent(userId)).containsEntry("role", "SELLER");
        // The buyer's own registration already asked for verification; an upgrade does not repeat it.
        assertThat(count("SELECT count(*) FROM outbox_events WHERE aggregate_id = ?"
                + " AND event_type = 'email.requested.v1'", userId)).isEqualTo(1);
    }

    @Test
    void aWrongPasswordForAnExistingBuyerIsRejectedAndChangesNothing() {
        String email = uniqueEmail("wrong");
        UUID userId = registerBuyer(email);

        ResponseEntity<JsonNode> response = post(PATH, withPassword(email, WRONG_PASSWORD));

        assertRejected(response, HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS");
        assertThat(role(userId)).isEqualTo("BUYER");
        assertThat(sellerEvents(userId)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT failed_login_attempts FROM users WHERE id = ?", Integer.class, userId)).isEqualTo(1);
    }

    /** BR-51: this route must not offer password guesses that login would have stopped. */
    @Test
    void wrongPasswordsHereLockTheAccountForLoginToo() {
        String email = uniqueEmail("lock");
        UUID userId = registerBuyer(email);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE id = ?", userId);
        for (int attempt = 0; attempt < 5; attempt++) {
            assertRejected(post(PATH, withPassword(email, WRONG_PASSWORD)),
                    HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS");
        }

        assertRejected(post(PATH, body(email)), HttpStatus.LOCKED, "ACCOUNT_LOCKED");
        assertRejected(post("/auth/login", Map.of("email", email, "password", PASSWORD)),
                HttpStatus.LOCKED, "ACCOUNT_LOCKED");
        assertThat(role(userId)).isEqualTo("BUYER");
    }

    @Test
    void anEmailOwnedByAnyOtherAccountIsInUse() {
        String seller = uniqueEmail("taken");
        assertThat(post(PATH, body(seller)).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertRejected(post(PATH, body(seller)), HttpStatus.CONFLICT, "EMAIL_IN_USE");

        String admin = uniqueEmail("admin");
        UUID adminId = registerBuyer(admin);
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE id = ?", adminId);
        assertRejected(post(PATH, body(admin)), HttpStatus.CONFLICT, "EMAIL_IN_USE");
        assertThat(role(adminId)).isEqualTo("ADMIN");

        String suspended = uniqueEmail("suspended");
        UUID suspendedId = registerBuyer(suspended);
        jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", suspendedId);
        assertRejected(post(PATH, body(suspended)), HttpStatus.CONFLICT, "EMAIL_IN_USE");
        assertThat(role(suspendedId)).isEqualTo("BUYER");
    }

    /**
     * The duplicate appears after the existence check: another transaction holds the email,
     * uncommitted, until this request is waiting on the unique index. The database error is logged,
     * but without the email address (A-16, BUG-009).
     */
    @Test
    void losingTheRaceForANewEmailIsAConflictNotAServerError(CapturedOutput output) throws Exception {
        String email = uniqueEmail("race");
        try (Connection winner = dataSource.getConnection()) {
            winner.setAutoCommit(false);
            try (PreparedStatement insert = winner.prepareStatement(
                    "INSERT INTO users (id, name, email, password_hash, role) VALUES (?, 'Winner', ?, 'x', 'BUYER')")) {
                insert.setObject(1, UUID.randomUUID());
                insert.setString(2, email);
                insert.executeUpdate();
            }
            CompletableFuture<ResponseEntity<JsonNode>> loser =
                    CompletableFuture.supplyAsync(() -> post(PATH, body(email)));
            try {
                awaitBlockedInsert();
            } finally {
                winner.commit();
                winner.setAutoCommit(true);
            }

            assertRejected(loser.get(30, TimeUnit.SECONDS), HttpStatus.CONFLICT, "EMAIL_IN_USE");
        }
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM users WHERE email = ?", Integer.class, email)).isEqualTo(1);
        assertThat(output.getAll()).contains("duplicate key value violates unique constraint").doesNotContain(email);
    }

    @Test
    void storeFieldsAreValidatedAfterTrimming() {
        assertInvalid("storeName", " a ");
        assertInvalid("storeName", "a".repeat(121));
        assertInvalid("storeName", null);
        assertInvalid("category", " b ");
        assertInvalid("category", "b".repeat(81));
        assertInvalid("description", "c".repeat(2001));
        assertInvalid("confirmPassword", "Different#123");
        assertInvalid("password", "alllowercase1");
        assertInvalid("name", " x ");

        Map<String, Object> unknown = body(uniqueEmail("strict"));
        unknown.put("subscriptionPlan", "PREMIUM");
        assertRejected(post(PATH, unknown), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
    }

    @Test
    void optionalFieldsMayBeAbsentAndEveryPrefixIsServed() {
        for (String prefix : List.of("/api/auth", "/api/v1/auth")) {
            Map<String, Object> request = body(uniqueEmail("prefix"));
            request.remove("phone");
            request.remove("description");

            ResponseEntity<JsonNode> response = post(prefix + "/register-seller", request);

            assertThat(response.getStatusCode()).as(prefix).isEqualTo(HttpStatus.CREATED);
            assertThat(response.getBody().path("user").path("phone").isNull()).isTrue();
        }
    }

    private void assertInvalid(String field, String value) {
        String email = uniqueEmail("invalid");
        Map<String, Object> request = body(email);
        request.put(field, value);

        ResponseEntity<JsonNode> response = post(PATH, request);

        assertRejected(response, HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertThat(response.getBody().path("error").path("details").has(field)).as(field).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM users WHERE email = ?", Integer.class, email)).isZero();
    }

    private static void assertRejected(ResponseEntity<JsonNode> response, HttpStatus status, String code) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getBody().path("error").path("code").asText()).isEqualTo(code);
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNullOrEmpty();
    }

    private static void assertSessionCookies(ResponseEntity<JsonNode> response) {
        List<String> cookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(cookies).hasSize(2).allMatch(cookie -> cookie.contains("HttpOnly"));
        assertThat(cookies).anyMatch(cookie -> cookie.startsWith("khmercraft_access="));
        assertThat(cookies).anyMatch(cookie -> cookie.startsWith("khmercraft_refresh="));
    }

    private void awaitBlockedInsert() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline) {
            Integer blocked = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE wait_event_type = 'Lock' AND query ILIKE 'insert into%users%'
                    """, Integer.class);
            if (blocked != null && blocked > 0) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("The request never blocked on the unique email index");
    }

    private UUID registerBuyer(String email) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", "Sokha");
        request.put("email", email);
        request.put("password", PASSWORD);
        request.put("confirmPassword", PASSWORD);
        assertThat(post("/auth/register", request).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
    }

    private ResponseEntity<JsonNode> me(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        return http.exchange("/auth/me", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
    }

    private Map<String, Object> sellerEvent(UUID userId) {
        return jdbcTemplate.queryForMap("""
                SELECT payload ->> 'email' AS email, payload ->> 'role' AS role,
                       payload -> 'sellerIntent' ->> 'storeId' AS store_id,
                       payload -> 'sellerIntent' ->> 'slug' AS slug,
                       payload -> 'sellerIntent' ->> 'storeName' AS store_name,
                       payload -> 'sellerIntent' ->> 'category' AS category,
                       payload -> 'sellerIntent' ->> 'description' AS description
                FROM outbox_events
                WHERE aggregate_id = ? AND event_type = 'user.registered.v1'
                  AND jsonb_exists(payload, 'sellerIntent')
                """, userId);
    }

    private int sellerEvents(UUID userId) {
        return count("SELECT count(*) FROM outbox_events WHERE aggregate_id = ?"
                + " AND event_type = 'user.registered.v1' AND jsonb_exists(payload, 'sellerIntent')", userId);
    }

    private int count(String sql, UUID userId) {
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class, userId);
        return count == null ? 0 : count;
    }

    private String role(UUID userId) {
        return jdbcTemplate.queryForObject("SELECT role FROM users WHERE id = ?", String.class, userId);
    }

    private ResponseEntity<JsonNode> post(String path, Map<String, Object> request) {
        return http.postForEntity(path, request, JsonNode.class);
    }

    private static Map<String, Object> withPassword(String email, String password) {
        Map<String, Object> request = body(email);
        request.put("password", password);
        request.put("confirmPassword", password);
        return request;
    }

    private static Map<String, Object> body(String email) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", "Sokha");
        request.put("email", email);
        request.put("password", PASSWORD);
        request.put("confirmPassword", PASSWORD);
        request.put("phone", "012345678");
        request.put("storeName", " Angkor Silk Studio ");
        request.put("category", "Weaving");
        request.put("description", "Handwoven silk");
        return request;
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
    }
}
