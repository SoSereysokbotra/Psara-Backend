package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
 * Golden response fixtures for every auth response shape (API_CONTRACT_STRATEGY §8, §5): the
 * committed JSON in {@code contracts/fixtures/auth} is compared field by field with the live
 * response, so a renamed, removed or newly added field fails loudly instead of silently changing the
 * contract the Angular client reads.
 *
 * <p>The comparison pins key sets at every level and JSON types; values (ids, tokens, timestamps)
 * are placeholders in the fixtures and deliberately not compared.
 */
class AuthResponseContractIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";
    private static final String PHONE = "+85512345678";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void registrationResponseShape() throws IOException {
        ResponseEntity<JsonNode> response = post("/auth/register", registerBody(uniqueEmail("shape-register")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertMatches("register-response.json", response.getBody());
    }

    @Test
    void sellerRegistrationResponseShape() throws IOException {
        Map<String, Object> body = registerBody(uniqueEmail("shape-seller"));
        body.put("storeName", "Angkor Silk Studio");
        body.put("category", "Weaving");

        ResponseEntity<JsonNode> response = post("/auth/register-seller", body);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertMatches("register-seller-response.json", response.getBody());
    }

    @Test
    void sessionAndProfileResponseShapes() throws IOException {
        String email = uniqueEmail("shape-session");
        register(email);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE email = ?", email);

        ResponseEntity<JsonNode> login = post("/auth/login", loginBody(email));
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertMatches("session-response.json", login.getBody());
        String token = login.getBody().path("accessToken").asText();

        ResponseEntity<JsonNode> refreshed = exchange(
                HttpMethod.POST, "/auth/refresh", null, cookieHeaders(refreshCookie(login)));
        assertThat(refreshed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertMatches("refresh-response.json", refreshed.getBody());

        ResponseEntity<JsonNode> profile = get("/auth/me", bearer(token));
        assertThat(profile.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertMatches("user-response.json", profile.getBody());

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "Sokha Chan");
        ResponseEntity<JsonNode> patched =
                exchange(HttpMethod.PATCH, "/api/auth/me", update, bearer(token));
        assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertMatches("user-response.json", patched.getBody());

        ResponseEntity<JsonNode> logout = exchange(
                HttpMethod.POST, "/auth/logout", null, cookieHeaders(refreshCookie(refreshed)));
        assertThat(logout.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertMatches("message-response.json", logout.getBody());
    }

    @Test
    void addressResponseShapes() throws IOException {
        String token = verifiedBuyer("shape-address");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("label", "Home");
        body.put("fullName", "Sokha Chan");
        body.put("phone", PHONE);
        body.put("province", "Phnom Penh");
        body.put("city", "Chamkar Mon");
        body.put("address", "12 Street 240");

        ResponseEntity<JsonNode> created =
                exchange(HttpMethod.POST, "/api/addresses", body, bearer(token));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertMatches("address-response.json", created.getBody());

        ResponseEntity<JsonNode> list = get("/api/addresses", bearer(token));
        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertMatches("addresses-response.json", list.getBody());
    }

    @Test
    void wishlistResponseShapes() throws IOException {
        String token = verifiedBuyer("shape-wishlist");
        String productId = UUID.randomUUID().toString();

        ResponseEntity<JsonNode> added = exchange(
                HttpMethod.POST, "/api/wishlist", Map.of("productId", productId), bearer(token));
        assertThat(added.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertMatches("wishlist-add-response.json", added.getBody());

        ResponseEntity<JsonNode> list = get("/api/wishlist", bearer(token));
        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertMatches("wishlist-response.json", list.getBody());

        ResponseEntity<JsonNode> merged = exchange(
                HttpMethod.POST,
                "/api/wishlist/merge",
                Map.of("productIds", List.of(productId, UUID.randomUUID().toString())),
                bearer(token));
        assertThat(merged.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertMatches("wishlist-merge-response.json", merged.getBody());
    }

    @Test
    void adminResponseShapes() throws IOException {
        String buyerEmail = uniqueEmail("shape-admin-target");
        register(buyerEmail);
        UUID buyerId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE email = ?", UUID.class, buyerEmail);

        String adminEmail = uniqueEmail("shape-admin");
        register(adminEmail);
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN', email_verified = true WHERE email = ?", adminEmail);
        ResponseEntity<JsonNode> adminLogin = post("/auth/login", loginBody(adminEmail));
        assertThat(adminLogin.getStatusCode()).isEqualTo(HttpStatus.OK);
        String token = adminLogin.getBody().path("accessToken").asText();

        ResponseEntity<JsonNode> list = get("/api/v1/admin/users?limit=1", bearer(token));
        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertMatches("admin-user-list-response.json", list.getBody());

        ResponseEntity<JsonNode> changed = exchange(
                HttpMethod.PATCH,
                "/api/v1/admin/users/" + buyerId + "/status",
                Map.of("status", "SUSPENDED", "reason", "Contract fixture"),
                bearer(token));
        assertThat(changed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertMatches("user-response.json", changed.getBody());
    }

    @Test
    void errorEnvelopeShapes() throws IOException {
        ResponseEntity<JsonNode> legacy = post("/auth/login", loginBody("unknown@example.dev"));
        assertThat(legacy.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertMediaType(legacy, MediaType.APPLICATION_JSON);
        assertMatches("error-legacy.json", legacy.getBody());

        ResponseEntity<JsonNode> problem = http.getForEntity("/api/v1/wishlist", JsonNode.class);
        assertThat(problem.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertMediaType(problem, MediaType.APPLICATION_PROBLEM_JSON);
        assertMatches("error-problem.json", problem.getBody());
    }

    @Test
    void jwksResponseShape() throws IOException {
        ResponseEntity<JsonNode> response = http.getForEntity("/.well-known/jwks.json", JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertMatches("jwks-response.json", response.getBody());
    }

    /** The media type is the contract; the writer may add a charset parameter to it. */
    private static void assertMediaType(ResponseEntity<JsonNode> response, MediaType expected) {
        MediaType actual = response.getHeaders().getContentType();
        assertThat(actual).isNotNull();
        assertThat(actual.equalsTypeAndSubtype(expected))
                .as("expected media type %s but was %s", expected, actual)
                .isTrue();
    }

    private void assertMatches(String fixtureName, JsonNode actual) throws IOException {
        JsonNode expected = JSON.readTree(Files.readString(fixtures().resolve(fixtureName), StandardCharsets.UTF_8));
        assertShape(expected, actual, "$");
    }

    private static void assertShape(JsonNode expected, JsonNode actual, String path) {
        if (expected.isNull()) {
            return; // A null placeholder accepts any type, including null.
        }
        if (expected.isObject()) {
            assertThat(actual != null && actual.isObject())
                    .as("%s must be an object", path)
                    .isTrue();
            assertThat(toList(actual.fieldNames()))
                    .as("%s must carry exactly the documented fields", path)
                    .containsExactlyInAnyOrderElementsOf(toList(expected.fieldNames()));
            expected.fieldNames().forEachRemaining(
                    field -> assertShape(expected.get(field), actual.get(field), path + "." + field));
            return;
        }
        if (expected.isArray()) {
            assertThat(actual != null && actual.isArray())
                    .as("%s must be an array", path)
                    .isTrue();
            if (expected.size() > 0) {
                // The first fixture element describes every live element.
                actual.forEach(element -> assertShape(expected.get(0), element, path + "[]"));
            }
            return;
        }
        assertThat(actual).as("%s must be present", path).isNotNull();
        if (expected.isTextual()) {
            assertThat(actual.isTextual()).as("%s must be a string", path).isTrue();
        } else if (expected.isBoolean()) {
            assertThat(actual.isBoolean()).as("%s must be a boolean", path).isTrue();
        } else if (expected.isNumber()) {
            assertThat(actual.isNumber()).as("%s must be a number", path).isTrue();
        } else {
            throw new AssertionError("Unsupported fixture value at " + path + ": " + expected);
        }
    }

    private static List<String> toList(java.util.Iterator<String> fields) {
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        fields.forEachRemaining(names::add);
        return names;
    }

    private String verifiedBuyer(String prefix) {
        String email = uniqueEmail(prefix);
        register(email);
        jdbcTemplate.update("UPDATE users SET email_verified = true WHERE email = ?", email);
        ResponseEntity<JsonNode> login = post("/auth/login", loginBody(email));
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        return login.getBody().path("accessToken").asText();
    }

    private void register(String email) {
        assertThat(post("/auth/register", registerBody(email)).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
    }

    private Map<String, Object> registerBody(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Sokha Chan");
        body.put("email", email);
        body.put("password", PASSWORD);
        body.put("confirmPassword", PASSWORD);
        body.put("phone", PHONE);
        return body;
    }

    private Map<String, Object> loginBody(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", PASSWORD);
        return body;
    }

    private ResponseEntity<JsonNode> post(String path, Object body) {
        return exchange(HttpMethod.POST, path, body, new HttpHeaders());
    }

    private ResponseEntity<JsonNode> get(String path, HttpHeaders headers) {
        return exchange(HttpMethod.GET, path, null, headers);
    }

    private ResponseEntity<JsonNode> exchange(
            HttpMethod method, String path, Object body, HttpHeaders headers) {
        HttpEntity<Object> entity = new HttpEntity<>(body, headers);
        return http.exchange(path, method, entity, JsonNode.class);
    }

    private static HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private static HttpHeaders cookieHeaders(String refreshToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, "khmercraft_refresh=" + refreshToken);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    private static String refreshCookie(ResponseEntity<JsonNode> response) {
        List<String> cookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(cookies).isNotNull();
        String setCookie = cookies.stream()
                .filter(cookie -> cookie.startsWith("khmercraft_refresh="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing refresh cookie"));
        int end = setCookie.indexOf(';');
        String value = end < 0 ? setCookie : setCookie.substring(0, end);
        return value.substring("khmercraft_refresh=".length());
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 10) + "@example.dev";
    }

    private static Path fixtures() {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.isDirectory(directory.resolve("contracts"))) {
            directory = directory.getParent();
        }
        if (directory == null) {
            throw new IllegalStateException("Could not locate the repository root (contracts/)");
        }
        return directory.resolve("contracts").resolve("fixtures").resolve("auth");
    }
}
