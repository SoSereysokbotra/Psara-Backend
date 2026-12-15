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
 * Address book (spec §9 row 37, §20.16): CRUD, default handling, the 20-address limit, soft delete
 * and the A-7 ownership rule (a foreign address is {@code 404}).
 */
class AddressIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void createReturnsTheAddressAndTheFirstOneIsTheDefault() {
        String email = uniqueEmail("create");
        register(email);
        String access = login(email);

        ResponseEntity<Map> created = create("/api/addresses", access, address("Home", false));

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map<String, Object> body = created.getBody();
        assertThat(body).containsOnlyKeys(
                "id", "label", "fullName", "phone", "province", "city", "address", "note", "isDefault");
        assertThat(body.get("label")).isEqualTo("Home");
        assertThat(body.get("isDefault")).isEqualTo(true);
        assertThat(body.get("id")).isNotNull();

        List<Map<String, Object>> list = addresses(access);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("id")).isEqualTo(body.get("id"));
    }

    @Test
    void onlyOneDefaultExistsAndTheListPutsItFirst() {
        String email = uniqueEmail("defaults");
        register(email);
        String access = login(email);
        String home = id(create("/api/addresses", access, address("Home", false)));
        String work = id(create("/api/addresses", access, address("Work", false)));

        ResponseEntity<Map> madeDefault = post("/api/addresses/" + work + "/default", access, null);

        assertThat(madeDefault.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(madeDefault.getBody().get("isDefault")).isEqualTo(true);
        List<Map<String, Object>> list = addresses(access);
        assertThat(list.get(0).get("id")).isEqualTo(work);
        assertThat(list.get(0).get("isDefault")).isEqualTo(true);
        assertThat(list.get(1).get("id")).isEqualTo(home);
        assertThat(list.get(1).get("isDefault")).isEqualTo(false);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM user_addresses WHERE user_id = (SELECT id FROM users WHERE email = ?) AND is_default",
                Integer.class,
                email)).isEqualTo(1);

        // Creating another explicit default clears the previous one in the same transaction.
        String office = id(create("/api/addresses", access, address("Office", true)));
        list = addresses(access);
        assertThat(list.get(0).get("id")).isEqualTo(office);
        assertThat(list.stream().filter(a -> Boolean.TRUE.equals(a.get("isDefault")))).hasSize(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM user_addresses WHERE user_id = (SELECT id FROM users WHERE email = ?) AND is_default",
                Integer.class,
                email)).isEqualTo(1);
    }

    @Test
    void updateChangesTheProvidedFieldsAndTheDefault() {
        String email = uniqueEmail("update");
        register(email);
        String access = login(email);
        String first = id(create("/api/addresses", access, address("Home", false)));
        String second = id(create("/api/addresses", access, address("Work", false)));

        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put("label", "Studio");
        changes.put("address", "  12 New Road  ");
        changes.put("isDefault", true);
        ResponseEntity<Map> response = http.exchange(
                "/api/addresses/" + second, HttpMethod.PATCH, json(changes, access), Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().get("label")).isEqualTo("Studio");
        assertThat(response.getBody().get("address")).isEqualTo("12 New Road");
        assertThat(response.getBody().get("isDefault")).isEqualTo(true);
        assertThat(response.getBody().get("fullName")).isEqualTo("Sokha Sok");
        List<Map<String, Object>> list = addresses(access);
        assertThat(list.get(0).get("id")).isEqualTo(second);
        assertThat(list.get(1).get("id")).isEqualTo(first);
    }

    @Test
    void deleteIsSoftAndPromotesAnotherDefault() {
        String email = uniqueEmail("delete");
        UUID userId = register(email);
        String access = login(email);
        String first = id(create("/api/addresses", access, address("Home", false)));
        String second = id(create("/api/addresses", access, address("Work", true)));

        ResponseEntity<Void> deleted = http.exchange(
                "/api/addresses/" + second, HttpMethod.DELETE, new HttpEntity<>(headers(access)), Void.class);

        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(addresses(access)).extracting(a -> a.get("id")).containsExactly(first);
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT deleted_at, is_default FROM user_addresses WHERE id = ?", UUID.fromString(second));
        assertThat(row.get("deleted_at")).isNotNull();
        assertThat(row.get("is_default")).isEqualTo(false);
        // The oldest remaining address becomes the default.
        assertThat(addresses(access).get(0).get("isDefault")).isEqualTo(true);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM user_addresses WHERE user_id = ? AND is_default", Integer.class, userId))
                .isEqualTo(1);
    }

    @Test
    void twentyAddressesAreAllowedAndTheTwentyFirstIsAddressLimit() {
        String email = uniqueEmail("limit");
        register(email);
        String access = login(email);
        for (int i = 0; i < 20; i++) {
            assertThat(create("/api/addresses", access, address("Address " + i, false)).getStatusCode())
                    .as("create " + i)
                    .isEqualTo(HttpStatus.CREATED);
        }

        ResponseEntity<Map> rejected = create("/api/addresses", access, address("Address 21", false));

        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(errorCode(rejected)).isEqualTo("ADDRESS_LIMIT");
        assertThat(addresses(access)).hasSize(20);
    }

    /** A-7 / BR-56: another user's address answers 404 on every mutating route. */
    @Test
    void aForeignAddressIsNotFound() {
        String ownerEmail = uniqueEmail("owner");
        String otherEmail = uniqueEmail("other");
        register(ownerEmail);
        register(otherEmail);
        String ownerAccess = login(ownerEmail);
        String otherAccess = login(otherEmail);
        String addressId = id(create("/api/addresses", ownerAccess, address("Home", false)));

        assertThat(addresses(otherAccess)).isEmpty();

        ResponseEntity<Map> update = http.exchange(
                "/api/addresses/" + addressId,
                HttpMethod.PATCH,
                json(Map.of("label", "Stolen"), otherAccess),
                Map.class);
        assertThat(update.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(errorCode(update)).isEqualTo("ADDRESS_NOT_FOUND");

        ResponseEntity<Map> setDefault = post("/api/addresses/" + addressId + "/default", otherAccess, null);
        assertThat(setDefault.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(errorCode(setDefault)).isEqualTo("ADDRESS_NOT_FOUND");

        ResponseEntity<Map> delete = http.exchange(
                "/api/addresses/" + addressId, HttpMethod.DELETE, new HttpEntity<>(headers(otherAccess)), Map.class);
        assertThat(delete.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(errorCode(delete)).isEqualTo("ADDRESS_NOT_FOUND");

        // The owner's address is untouched.
        assertThat(addresses(ownerAccess)).hasSize(1);
        assertThat(addresses(ownerAccess).get(0).get("label")).isEqualTo("Home");
        assertThat(addresses(ownerAccess).get(0).get("isDefault")).isEqualTo(true);

        assertThat(http.exchange(
                "/api/addresses/" + UUID.randomUUID(),
                HttpMethod.PATCH,
                json(Map.of("label", "Missing"), ownerAccess),
                Map.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void validationAndUnknownFieldsAreRejected() {
        String email = uniqueEmail("invalid");
        register(email);
        String access = login(email);

        Map<String, Object> missingLabel = address("Home", false);
        missingLabel.remove("label");
        ResponseEntity<Map> invalid = create("/api/addresses", access, missingLabel);
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(invalid)).isEqualTo("VALIDATION_ERROR");

        Map<String, Object> shortAddress = address("Home", false);
        shortAddress.put("address", "Rd");
        assertThat(create("/api/addresses", access, shortAddress).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        Map<String, Object> unknown = address("Home", false);
        unknown.put("userId", UUID.randomUUID().toString());
        ResponseEntity<Map> extra = create("/api/addresses", access, unknown);
        assertThat(extra.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(extra)).isEqualTo("VALIDATION_ERROR");

        ResponseEntity<Map> badId = http.exchange(
                "/api/addresses/not-a-uuid", HttpMethod.DELETE, new HttpEntity<>(headers(access)), Map.class);
        assertThat(badId.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void anonymousCallersAreUnauthorizedAndTheVersionedAliasWorks() {
        assertThat(http.getForEntity("/api/addresses", Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(create("/api/addresses", null, address("Home", false)).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        for (String prefix : List.of("/api/addresses", "/api/v1/addresses")) {
            String email = uniqueEmail("prefix");
            register(email);
            String token = login(email);
            ResponseEntity<Map> created = create(prefix, token, address("Home", false));
            assertThat(created.getStatusCode()).as(prefix).isEqualTo(HttpStatus.CREATED);
            assertThat(http.exchange(prefix, HttpMethod.GET, new HttpEntity<>(headers(token)), Map.class)
                    .getStatusCode()).as(prefix).isEqualTo(HttpStatus.OK);
        }
    }

    private ResponseEntity<Map> create(String prefix, String access, Map<String, Object> body) {
        return http.exchange(prefix, HttpMethod.POST, json(body, access), Map.class);
    }

    private ResponseEntity<Map> post(String path, String access, Object body) {
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers(access)), Map.class);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> addresses(String access) {
        ResponseEntity<Map> response = http.exchange(
                "/api/addresses", HttpMethod.GET, new HttpEntity<>(headers(access)), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (List<Map<String, Object>>) response.getBody().get("addresses");
    }

    private static String id(ResponseEntity<Map> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return String.valueOf(response.getBody().get("id"));
    }

    private static Map<String, Object> address(String label, boolean isDefault) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("label", label);
        body.put("fullName", "Sokha Sok");
        body.put("phone", "+85512345678");
        body.put("province", "Phnom Penh");
        body.put("city", "Phnom Penh");
        body.put("address", "12 Street 100");
        body.put("note", "Near the market");
        body.put("isDefault", isDefault);
        return body;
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

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.dev";
    }

    @SuppressWarnings("unchecked")
    private static String errorCode(ResponseEntity<Map> response) {
        Map<String, Object> error = (Map<String, Object>) response.getBody().get("error");
        return String.valueOf(error.get("code"));
    }
}
