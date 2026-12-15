package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.test.AbstractIntegrationTest;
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
 * Wishlist (spec §9 row 24, §20.16): idempotent add/remove, additive merge capped at 200, newest
 * first, and per-user isolation — one caller's list never shows another caller's items.
 *
 * <p>Catalog-service does not exist in P1, so an entry carries only the identity-owned fields
 * ({@code productId}, {@code addedAt}) and no product-existence check is possible (Q-53).
 */
class WishlistIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void addReturns201AndListsTheIdentityOwnedEntry() {
        String access = account("add");
        UUID productId = UUID.randomUUID();

        ResponseEntity<Map> added = add(access, productId);

        assertThat(added.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(added.getBody()).containsOnlyKeys("added");
        assertThat(added.getBody().get("added")).isEqualTo(true);

        List<Map<String, Object>> items = items(access);
        assertThat(items).hasSize(1);
        assertThat(items.get(0)).containsOnlyKeys("productId", "addedAt");
        assertThat(items.get(0).get("productId")).isEqualTo(productId.toString());
        assertThat(items.get(0).get("addedAt")).isNotNull();
    }

    @Test
    void addIsIdempotent() {
        String email = uniqueEmail("add-twice");
        UUID userId = register(email);
        String access = login(email);
        UUID productId = UUID.randomUUID();

        assertThat(add(access, productId).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(add(access, productId).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        assertThat(items(access)).hasSize(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM wishlist_items WHERE user_id = ? AND product_id = ?",
                Integer.class, userId, productId)).isEqualTo(1);
    }

    @Test
    void removeIsIdempotent() {
        String access = account("remove");
        UUID productId = UUID.randomUUID();
        add(access, productId);

        assertThat(remove(access, productId).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(items(access)).isEmpty();
        // Removing something that is not saved is still 204, never 404.
        assertThat(remove(access, productId).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(remove(access, UUID.randomUUID()).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void mergeIsAdditiveDedupingAndIdempotent() {
        String access = account("merge");
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID third = UUID.randomUUID();

        ResponseEntity<Map> firstMerge = merge(access, List.of(first, second, first));
        assertThat(firstMerge.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(firstMerge.getBody()).containsOnlyKeys("merged");
        assertThat(firstMerge.getBody().get("merged")).isEqualTo(2);
        assertThat(items(access)).extracting(i -> i.get("productId"))
                .containsExactlyInAnyOrder(first.toString(), second.toString());

        // Re-merging the saved ids adds nothing; a new id adds exactly one.
        assertThat(merge(access, List.of(first, second)).getBody().get("merged")).isEqualTo(0);
        assertThat(merge(access, List.of(first, third)).getBody().get("merged")).isEqualTo(1);
        assertThat(items(access)).hasSize(3);

        // Empty merge is valid and adds nothing.
        ResponseEntity<Map> empty = merge(access, List.of());
        assertThat(empty.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(empty.getBody().get("merged")).isEqualTo(0);
    }

    @Test
    void mergeWithMoreThanTwoHundredIdsIsRejected() {
        String access = account("merge-cap");
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            ids.add(UUID.randomUUID().toString());
        }

        ResponseEntity<Map> rejected = mergeRaw(access, ids);

        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(rejected)).isEqualTo("VALIDATION_ERROR");
        assertThat(items(access)).isEmpty();
    }

    @Test
    void malformedBodiesAndIdsAreRejected() {
        String access = account("invalid");

        Map<String, Object> missing = new LinkedHashMap<>();
        ResponseEntity<Map> noProduct = http.exchange(
                "/api/wishlist", HttpMethod.POST, json(missing, access), Map.class);
        assertThat(noProduct.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(noProduct)).isEqualTo("VALIDATION_ERROR");

        Map<String, Object> notAUuid = new LinkedHashMap<>();
        notAUuid.put("productId", "not-a-uuid");
        assertThat(http.exchange("/api/wishlist", HttpMethod.POST, json(notAUuid, access), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        Map<String, Object> unknownField = new LinkedHashMap<>();
        unknownField.put("productId", UUID.randomUUID().toString());
        unknownField.put("userId", UUID.randomUUID().toString());
        ResponseEntity<Map> extra = http.exchange(
                "/api/wishlist", HttpMethod.POST, json(unknownField, access), Map.class);
        assertThat(extra.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(extra)).isEqualTo("VALIDATION_ERROR");

        assertThat(http.exchange(
                "/api/wishlist/not-a-uuid",
                HttpMethod.DELETE,
                new HttpEntity<>(headers(access)),
                Map.class).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        Map<String, Object> missingIds = new LinkedHashMap<>();
        assertThat(http.exchange("/api/wishlist/merge", HttpMethod.POST, json(missingIds, access), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        Map<String, Object> badElement = new LinkedHashMap<>();
        badElement.put("productIds", List.of("not-a-uuid"));
        assertThat(http.exchange("/api/wishlist/merge", HttpMethod.POST, json(badElement, access), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void eachCallerOnlySeesAndChangesTheirOwnWishlist() {
        String ownerAccess = account("owner");
        String otherAccess = account("other");
        UUID productId = UUID.randomUUID();
        add(ownerAccess, productId);

        assertThat(items(otherAccess)).isEmpty();

        // Removing or merging under another account never touches the owner's entry.
        assertThat(remove(otherAccess, productId).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(items(ownerAccess)).extracting(i -> i.get("productId"))
                .containsExactly(productId.toString());

        assertThat(merge(otherAccess, List.of(productId)).getBody().get("merged")).isEqualTo(1);
        assertThat(items(otherAccess)).hasSize(1);
        assertThat(items(ownerAccess)).hasSize(1);
    }

    @Test
    void anonymousCallersAreUnauthorizedAndTheAliasesWork() {
        UUID productId = UUID.randomUUID();
        assertThat(http.getForEntity("/api/wishlist", Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(http.exchange("/api/wishlist", HttpMethod.POST,
                json(Map.of("productId", productId.toString())), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(http.exchange("/api/wishlist/" + productId, HttpMethod.DELETE,
                new HttpEntity<>(headers(null)), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(http.exchange("/api/wishlist/merge", HttpMethod.POST,
                json(Map.of("productIds", List.of(productId.toString()))), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        String access = account("aliases");
        // Both documented read aliases reach the same list.
        add(access, productId);
        for (String prefix : List.of("/api/wishlist", "/api/v1/wishlist", "/api/v1/users/me/wishlist")) {
            ResponseEntity<Map> list = http.exchange(
                    prefix, HttpMethod.GET, new HttpEntity<>(headers(access)), Map.class);
            assertThat(list.getStatusCode()).as(prefix).isEqualTo(HttpStatus.OK);
            assertThat((List<?>) list.getBody().get("items")).as(prefix).hasSize(1);
        }
        // The v1 write aliases are the gateway rewrite target.
        String v1Access = account("v1");
        assertThat(add(v1Access, productId, "/api/v1/wishlist").getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        assertThat(merge(v1Access, List.of(UUID.randomUUID()), "/api/v1/wishlist/merge")
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(remove(v1Access, productId, "/api/v1/wishlist").getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
    }

    private String account(String prefix) {
        String email = uniqueEmail(prefix);
        register(email);
        return login(email);
    }

    private ResponseEntity<Map> add(String access, UUID productId) {
        return add(access, productId, "/api/wishlist");
    }

    private ResponseEntity<Map> add(String access, UUID productId, String prefix) {
        return http.exchange(prefix, HttpMethod.POST,
                json(Map.of("productId", productId.toString()), access), Map.class);
    }

    private ResponseEntity<Map> remove(String access, UUID productId) {
        return remove(access, productId, "/api/wishlist");
    }

    private ResponseEntity<Map> remove(String access, UUID productId, String prefix) {
        return http.exchange(prefix + "/" + productId, HttpMethod.DELETE,
                new HttpEntity<>(headers(access)), Map.class);
    }

    private ResponseEntity<Map> merge(String access, List<UUID> productIds) {
        return merge(access, productIds, "/api/wishlist/merge");
    }

    private ResponseEntity<Map> merge(String access, List<UUID> productIds, String path) {
        return http.exchange(path, HttpMethod.POST,
                json(Map.of("productIds", productIds.stream().map(UUID::toString).toList()), access),
                Map.class);
    }

    private ResponseEntity<Map> mergeRaw(String access, List<String> productIds) {
        return http.exchange("/api/wishlist/merge", HttpMethod.POST,
                json(Map.of("productIds", productIds), access), Map.class);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> items(String access) {
        ResponseEntity<Map> response = http.exchange(
                "/api/wishlist", HttpMethod.GET, new HttpEntity<>(headers(access)), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (List<Map<String, Object>>) response.getBody().get("items");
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
