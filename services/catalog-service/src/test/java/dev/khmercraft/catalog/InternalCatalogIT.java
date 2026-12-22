package dev.khmercraft.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.security.ServiceTokens;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/** The internal API for store-service (§20.17). Its answers are the shared files of contracts/fixtures/internal. */
class InternalCatalogIT extends AbstractIntegrationTest {

    private static final UUID KRAMA = UUID.fromString("018f0000-0000-7000-8000-0000000000a1");
    private static final UUID DRAFT = UUID.fromString("018f0000-0000-7000-8000-0000000000a2");
    private static final UUID BOWL = UUID.fromString("018f0000-0000-7000-8000-0000000000a3");
    private static final UUID SILK_SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000011");
    private static final UUID POTTERY_SELLER = UUID.fromString("018f0000-0000-7000-8000-000000000012");

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void twoSellers() {
        emptyCatalog();
        insert(KRAMA, SILK_SELLER, "Angkor Silk", "Angkor Silk Studio", "Siem Reap", "Silk Krama", "silk-krama",
                "42.00", "ACTIVE", "4.6", 12, 31, "2026-11-01T08:00:00Z");
        insert(DRAFT, SILK_SELLER, "Angkor Silk", "Angkor Silk Studio", "Siem Reap", "Draft Scarf", "draft-scarf",
                "18.50", "DRAFT", "0.0", 0, 900, "2026-10-01T08:00:00Z");
        insert(BOWL, POTTERY_SELLER, "Kampot Clay", null, null, "Clay Bowl", "clay-bowl",
                "12.00", "ACTIVE", "4.0", 3, 5, "2026-11-01T08:00:00Z");
    }

    @AfterEach
    void emptyCatalog() {
        jdbcTemplate.update("DELETE FROM products");
    }

    private void insert(UUID id, UUID seller, String sellerName, String storeName, String location, String name,
            String slug, String price, String status, String rating, int reviews, int sold, String createdAt) {
        jdbcTemplate.update("""
                INSERT INTO products (id, store_id, seller_user_id, seller_name, store_name, location, name, slug,
                    description, price, category, image_url, thumbnail_url, status, rating, review_count, stock,
                    sold_count, created_at)
                VALUES (?, '018f0000-0000-7000-8000-000000000001', ?, ?, ?, ?, ?, ?, 'Made by hand', ?, 'Weaving',
                    'https://cdn.test/full.webp', 'https://cdn.test/thumb.webp', ?, ?, ?, 8, ?, ?::timestamptz)
                """, id, seller, sellerName, storeName, location, name, slug, new BigDecimal(price), status,
                new BigDecimal(rating), reviews, sold, createdAt);
    }

    @Test
    void theBatchMatchesTheSharedContractAndKeepsDrafts() throws IOException {
        JsonNode answer = products(List.of(KRAMA, DRAFT, UUID.randomUUID())).getBody();

        assertThat(answer.path("products")).as("the unknown id is left out").hasSize(2);
        assertThat(answer).isEqualTo(contract("products-batch-response.json"));
    }

    @Test
    void sellersMatchTheSharedContractAndCountPublishedProductsOnly() throws IOException {
        assertThat(call(HttpMethod.GET, "/internal/sellers", null, serviceToken()).getBody())
                .isEqualTo(contract("sellers-response.json"));
    }

    /** As in the legacy API: the first product names the seller, and the rating is a plain average. */
    @Test
    void aSellerIsNamedByTheOldestProductAndRatedByTheAverage() {
        insert(UUID.randomUUID(), POTTERY_SELLER, "Newer Name", "Newer Store", "Kep", "Clay Cup", "clay-cup",
                "9.00", "ACTIVE", "4.5", 1, 100, "2026-12-01T08:00:00Z");

        JsonNode first = call(HttpMethod.GET, "/internal/sellers", null, serviceToken()).getBody()
                .path("sellers").path(0);

        assertThat(first.path("sellerName").asText()).isEqualTo("Kampot Clay");
        assertThat(first.path("storeName").isNull()).isTrue();
        assertThat(first.path("productCount").asInt()).isEqualTo(2);
        assertThat(first.path("rating").decimalValue()).as("4.25 rounds up").isEqualByComparingTo("4.3");
        assertThat(first.path("soldCount").asInt()).isEqualTo(105);
    }

    @Test
    void atMostOneHundredIdsAndNothingMalformed() {
        assertThat(products(Collections.nCopies(100, KRAMA)).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(products(Collections.nCopies(101, KRAMA)).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(products(Collections.singletonList(null)).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        for (Object body : List.of(Map.of(), Map.of("ids", List.of("not-an-id")), Map.of("id", List.of(KRAMA)))) {
            ResponseEntity<JsonNode> refused =
                    call(HttpMethod.POST, "/internal/products/batch", body, serviceToken());
            assertThat(refused.getStatusCode()).as("%s", body).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(refused.getBody().at("/error/code").asText()).isEqualTo("VALIDATION_ERROR");
        }
    }

    @Test
    void productCountsPerStoreLeaveOutArchivedProductsAndStoresWithout() {
        UUID other = UUID.fromString("018f0000-0000-7000-8000-000000000002");
        jdbcTemplate.update("UPDATE products SET store_id = ? WHERE id = ?", other, BOWL);
        insert(UUID.randomUUID(), SILK_SELLER, "Angkor Silk", "Angkor Silk Studio", "Siem Reap", "Old", "old",
                "5.00", "ARCHIVED", "0.0", 0, 0, "2026-01-01T08:00:00Z");
        UUID silkStore = UUID.fromString("018f0000-0000-7000-8000-000000000001");

        JsonNode counts = call(HttpMethod.POST, "/internal/admin/product-counts",
                Map.of("storeIds", List.of(silkStore, other, UUID.randomUUID())), serviceToken()).getBody();

        assertThat(counts.path("counts")).hasSize(2);
        assertThat(counts.toString()).contains("{\"storeId\":\"" + silkStore + "\",\"count\":2}")
                .contains("{\"storeId\":\"" + other + "\",\"count\":1}");
        assertThat(call(HttpMethod.POST, "/internal/admin/product-counts", Map.of("storeIds", List.of()), serviceToken())
                .getBody().path("counts")).isEmpty();
        assertThat(call(HttpMethod.POST, "/internal/admin/product-counts",
                Map.of("storeIds", Collections.nCopies(101, silkStore)), serviceToken()).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.POST, "/internal/admin/product-counts", Map.of("storeIds", List.of(silkStore)),
                new HttpHeaders()).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void onlyAServiceMayCall() {
        assertThat(call(HttpMethod.GET, "/internal/sellers", null, new HttpHeaders()).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        HttpHeaders admin = new HttpHeaders();
        admin.setBearerAuth(TestJwtFactory.token(new TestUserFixture(SILK_SELLER, TestUserRole.ADMIN, 1)));
        assertThat(call(HttpMethod.GET, "/internal/sellers", null, admin).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    private ResponseEntity<JsonNode> products(List<UUID> ids) {
        return call(HttpMethod.POST, "/internal/products/batch", Collections.singletonMap("ids", ids), serviceToken());
    }

    private ResponseEntity<JsonNode> call(HttpMethod method, String path, Object body, HttpHeaders headers) {
        return http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
    }

    private static HttpHeaders serviceToken() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(ServiceTokens.HEADER,
                new ServiceTokens("store-service", SERVICE_TOKEN_SECRET, Clock.systemUTC()).mint("catalog-service"));
        return headers;
    }

    private static JsonNode contract(String name) throws IOException {
        Path directory = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(directory.resolve("contracts"))) {
            directory = directory.getParent();
        }
        return new ObjectMapper().readTree(
                Files.readString(directory.resolve("contracts/fixtures/internal").resolve(name)));
    }
}
