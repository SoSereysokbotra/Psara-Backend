package dev.khmercraft.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Golden response shapes of spec §19.6 and §20.2 ({@code contracts/fixtures/catalog}): the same
 * field names and JSON types, no more and no fewer. Also the A-15 check over every public read.
 */
class CatalogResponseContractIT extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void twoProductsWithEveryField() {
        emptyCatalog();
        jdbcTemplate.update("INSERT INTO categories (id, slug, name) VALUES (gen_random_uuid(), 'weaving', 'Weaving')");
        jdbcTemplate.update("INSERT INTO categories (id, parent_id, slug, name) "
                + "SELECT gen_random_uuid(), id, 'silk', 'Silk' FROM categories WHERE slug = 'weaving'");
        for (String slug : List.of("contract-krama", "contract-scarf")) {
            jdbcTemplate.update("""
                    INSERT INTO products (id, store_id, seller_user_id, seller_name, store_name, name, slug,
                        description, price, compare_at_price, category, subcategory, location, image_url,
                        thumbnail_url, status, rating, review_count, stock, sold_count, warehouse_id)
                    VALUES (gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), 'Angkor Silk', 'Angkor Silk Studio',
                        'Krama', ?, 'Silk', 42.00, 48.00, 'Weaving', 'Silk', 'Siem Reap', 'https://cdn.test/full.webp',
                        'https://cdn.test/thumb.webp', 'ACTIVE', 4.6, 12, 8, 31, gen_random_uuid())
                    """, slug);
        }
        jdbcTemplate.update("INSERT INTO product_images (id, product_id, url) "
                + "SELECT gen_random_uuid(), id, 'https://cdn.test/1.webp' FROM products");
        jdbcTemplate.update("INSERT INTO product_variants (id, product_id, label, image_url) "
                + "SELECT gen_random_uuid(), id, 'Red', 'https://cdn.test/red.webp' FROM products");
    }

    @AfterEach
    void emptyCatalog() {
        jdbcTemplate.update("DELETE FROM products");
        jdbcTemplate.update("DELETE FROM categories WHERE parent_id IS NOT NULL");
        jdbcTemplate.update("DELETE FROM categories");
    }

    @Test
    void successResponsesMatchTheGoldenFixtures() throws IOException {
        assertMatches("product-list-response.json", "/api/products");
        assertMatches("product-detail-response.json", "/api/products/contract-krama");
        assertMatches("categories-response.json", "/api/categories");
        assertMatches("v1-product-list-response.json", "/api/v1/products");
        assertMatches("v1-product-detail-response.json", "/api/v1/products/contract-krama");
    }

    @Test
    void errorsUseTheEnvelopeOfTheirPathFamily() throws IOException {
        assertMatches("error-legacy.json", "/api/products/no-such-product");
        assertMatches("error-problem.json", "/api/v1/products/no-such-product");
    }

    @Test
    void timesHaveExactlyThreeDecimalsOnTheLegacyPaths() {
        jdbcTemplate.update("UPDATE products SET created_at = '2026-11-02T08:00:00Z'");
        assertThat(http.getForObject("/api/products/contract-krama", JsonNode.class).path("createdAt").asText())
                .isEqualTo("2026-11-02T08:00:00.000Z");
    }

    private void assertMatches(String fixture, String path) throws IOException {
        ResponseEntity<String> response = http.getForEntity(path, String.class);
        assertThat(response.getBody()).doesNotContain("data:").doesNotContain("base64");
        ObjectMapper json = new ObjectMapper();
        assertShape(json.readTree(Files.readString(fixtures().resolve(fixture))),
                json.readTree(response.getBody()), fixture);
    }

    /** A null in a fixture stands for any value; the first element of a fixture array for every element. */
    private static void assertShape(JsonNode expected, JsonNode actual, String path) {
        if (expected.isNull()) {
            return;
        }
        assertThat(actual.getNodeType()).as(path).isEqualTo(expected.getNodeType());
        if (expected.isObject()) {
            assertThat(names(actual)).as(path).containsExactlyInAnyOrderElementsOf(names(expected));
            names(expected).forEach(name -> assertShape(expected.get(name), actual.get(name), path + "." + name));
        } else if (expected.isArray()) {
            assertThat(actual.isEmpty()).as(path + " is empty").isEqualTo(expected.isEmpty());
            actual.forEach(element -> assertShape(expected.get(0), element, path + "[]"));
        }
    }

    private static List<String> names(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static Path fixtures() {
        Path directory = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(directory.resolve("contracts"))) {
            directory = directory.getParent();
        }
        return directory.resolve("contracts/fixtures/catalog");
    }
}
