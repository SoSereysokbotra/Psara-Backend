package dev.khmercraft.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

class AdminCatalogIT extends AbstractIntegrationTest {

    private static final UUID ADMIN = UUID.fromString("018f0000-0000-7000-8000-000000000099");
    private static final UUID SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000011");
    private static final UUID STORE_ID = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    private static final UUID PRODUCT_ID = UUID.fromString("018f0000-0000-7000-8000-000000000201");

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    private RestClient client;

    @BeforeEach
    void setUp() {
        cleanup();
        jdbc.update("""
                INSERT INTO products (id, store_id, seller_user_id, seller_name, store_name, name, slug,
                    description, price, category, status, stock, sold_count, version)
                VALUES (?, ?, ?, 'Angkor Silk', 'Angkor Silk Studio', 'Handwoven Krama', 'handwoven-krama',
                    'Cotton scarf', ?, 'Weaving', 'ACTIVE', 10, 0, 0)
                """, PRODUCT_ID, STORE_ID, SELLER, new BigDecimal("14.00"));
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .defaultStatusHandler(status -> true, (req, res) -> {})
                .build();
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    private void cleanup() {
        jdbc.update("DELETE FROM outbox_events WHERE aggregate_id = ?", PRODUCT_ID);
        jdbc.update("DELETE FROM outbox_events WHERE payload->>'entityId' = ?", PRODUCT_ID.toString());
        jdbc.update("DELETE FROM products WHERE id = ?", PRODUCT_ID);
        jdbc.update("DELETE FROM categories WHERE slug IN ('handmade-crafts', 'weaving')");
    }

    @Test
    void adminModeratesProductsAndManagesCategories() {
        // Non-admin is forbidden
        ResponseEntity<JsonNode> sellerTry = client.get().uri("/api/admin/products")
                .header(HttpHeaders.AUTHORIZATION, bearer(SELLER, TestUserRole.SELLER))
                .retrieve().toEntity(JsonNode.class);
        assertThat(sellerTry.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Admin lists products with filters
        ResponseEntity<JsonNode> list = client.get()
                .uri("/api/admin/products?status=ACTIVE&search=Krama&category=Weaving&storeId=" + STORE_ID)
                .header(HttpHeaders.AUTHORIZATION, bearer(ADMIN, TestUserRole.ADMIN))
                .retrieve().toEntity(JsonNode.class);
        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(list.getBody().path("total").asInt()).isEqualTo(1);

        // Admin lists categories and updates category
        ResponseEntity<JsonNode> allCats = client.get().uri("/api/admin/categories")
                .header(HttpHeaders.AUTHORIZATION, bearer(ADMIN, TestUserRole.ADMIN))
                .retrieve().toEntity(JsonNode.class);
        assertThat(allCats.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Admin unpublishes product -> DRAFT
        ResponseEntity<JsonNode> unpub = client.post().uri("/api/admin/products/{id}/unpublish", PRODUCT_ID)
                .header(HttpHeaders.AUTHORIZATION, bearer(ADMIN, TestUserRole.ADMIN))
                .retrieve().toEntity(JsonNode.class);
        assertThat(unpub.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(unpub.getBody().path("status").asText()).isEqualTo("DRAFT");

        // Admin sets product status -> ACTIVE
        ResponseEntity<JsonNode> republish = client.patch().uri("/api/admin/products/{id}/status", PRODUCT_ID)
                .header(HttpHeaders.AUTHORIZATION, bearer(ADMIN, TestUserRole.ADMIN))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("status", "ACTIVE"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(republish.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(republish.getBody().path("status").asText()).isEqualTo("ACTIVE");
        // Each status change is also sent to admin-service's audit log (§21.5, Q-124).
        List<Map<String, Object>> audits = jdbc.queryForList("SELECT payload->>'action' AS action, "
                + "payload->'before'->>'status' AS before, payload->'after'->>'status' AS after, aggregate_id "
                + "FROM outbox_events WHERE event_type = 'admin.action.performed.v1' AND payload->>'entityId' = ? "
                + "ORDER BY occurred_at, payload->>'action' DESC", PRODUCT_ID.toString());
        assertThat(audits).extracting(row -> row.get("action") + ":" + row.get("before") + ">" + row.get("after"))
                .containsExactly("PRODUCT_UNPUBLISHED:ACTIVE>DRAFT", "PRODUCT_STATUS_SET:DRAFT>ACTIVE");
        assertThat(audits).allSatisfy(row -> assertThat(row.get("aggregate_id")).isEqualTo(ADMIN));

        // Create parent + child category
        ResponseEntity<JsonNode> parent = client.post().uri("/api/admin/categories")
                .header(HttpHeaders.AUTHORIZATION, bearer(ADMIN, TestUserRole.ADMIN))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Handmade Crafts", "sortOrder", 1))
                .retrieve().toEntity(JsonNode.class);
        assertThat(parent.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID parentId = UUID.fromString(parent.getBody().path("id").asText());
        assertThat(parent.getBody().path("slug").asText()).isEqualTo("handmade-crafts");

        ResponseEntity<JsonNode> child = client.post().uri("/api/admin/categories")
                .header(HttpHeaders.AUTHORIZATION, bearer(ADMIN, TestUserRole.ADMIN))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "Weaving", "parentId", parentId.toString(), "sortOrder", 1))
                .retrieve().toEntity(JsonNode.class);
        assertThat(child.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // Attempt to change immutable slug -> 422
        ResponseEntity<JsonNode> slugEdit = client.patch().uri("/api/admin/categories/{id}", parentId)
                .header(HttpHeaders.AUTHORIZATION, bearer(ADMIN, TestUserRole.ADMIN))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("slug", "changed-slug"))
                .retrieve().toEntity(JsonNode.class);
        assertThat(slugEdit.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // Deactivate parent -> 200 {deactivated:true} and cascades visible=false to child
        ResponseEntity<JsonNode> deactivated = client.delete().uri("/api/admin/categories/{id}", parentId)
                .header(HttpHeaders.AUTHORIZATION, bearer(ADMIN, TestUserRole.ADMIN))
                .retrieve().toEntity(JsonNode.class);
        assertThat(deactivated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(deactivated.getBody().path("deactivated").asBoolean()).isTrue();

        // Only this test's categories: other classes leave theirs behind (MIS-021).
        Integer visibleCount = jdbc.queryForObject("SELECT count(*) FROM categories WHERE visible = true "
                + "AND slug IN ('handmade-crafts', 'weaving')", Integer.class);
        assertThat(visibleCount).isZero();
    }

    private static String bearer(UUID userId, TestUserRole role) {
        return "Bearer " + TestJwtFactory.token(new TestUserFixture(userId, role, 1));
    }
}
