package dev.khmercraft.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestTemplate;

@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class CatalogReadIT extends AbstractIntegrationTest {

    private static final UUID TEST_STORE_ID =
            UUID.fromString("018f0000-0000-7000-8000-000000000001");
    private static final UUID TEST_SELLER_ID =
            UUID.fromString("018f0000-0000-7000-8000-000000000011");
    private static final UUID TEST_CATEGORY_ID =
            UUID.fromString("018f0000-0000-7000-8000-000000000021");
    private static final UUID TEST_SUBCATEGORY_ID =
            UUID.fromString("018f0000-0000-7000-8000-000000000022");
    private static final UUID HIDDEN_CATEGORY_ID =
            UUID.fromString("018f0000-0000-7000-8000-000000000023");

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @BeforeEach
    void seedThirtyProducts() {
        jdbcTemplate.update("DELETE FROM products WHERE legacy_id LIKE 'cat-test-%'");
        jdbcTemplate.update("DELETE FROM categories WHERE id = ?", TEST_SUBCATEGORY_ID);
        jdbcTemplate.update("DELETE FROM categories WHERE id IN (?, ?)",
                TEST_CATEGORY_ID, HIDDEN_CATEGORY_ID);
        jdbcTemplate.update("""
                INSERT INTO categories (id, parent_id, slug, name, sort_order, visible)
                VALUES (?, NULL, 'cat-test-weaving', 'Weaving', 1, TRUE)
                """, TEST_CATEGORY_ID);
        jdbcTemplate.update("""
                INSERT INTO categories (id, parent_id, slug, name, sort_order, visible)
                VALUES (?, ?, 'cat-test-silk', 'Silk', 1, TRUE)
                """, TEST_SUBCATEGORY_ID, TEST_CATEGORY_ID);
        jdbcTemplate.update("""
                INSERT INTO categories (id, parent_id, slug, name, sort_order, visible)
                VALUES (?, NULL, 'cat-test-hidden', 'Hidden', 2, FALSE)
                """, HIDDEN_CATEGORY_ID);

        for (int i = 1; i <= 30; i++) {
            String slug = "cat-test-product-" + i;
            UUID productId = UUID.randomUUID();
            String sellerName = i == 1 ? "SellerOnly" : "Angkor Textiles";
            String description = i == 1
                    ? "DescriptionOnly សូត្រ"
                    : "Catalog description " + i;
            String category = i == 1 ? "Weaving & Crafts" : "Weaving";
            String subcategory = i == 1 ? "Silk / Cotton" : "Silk";
            String location = i == 1 ? "Phnom Penh, Cambodia" : "Siem Reap";
            int soldCount = i <= 2 ? 10 : i;
            jdbcTemplate.update("""
                    INSERT INTO products
                        (id, legacy_id, store_id, seller_user_id, seller_name, store_name,
                         name, slug, description, price, category, subcategory, location,
                         image_url, thumbnail_url, status, rating, review_count, stock, sold_count)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL,
                            'https://cdn.khmercraft.dev/test-thumb.webp',
                            'ACTIVE', ?, ?, ?, ?)
                    """,
                    productId,
                    "cat-test-" + i,
                    TEST_STORE_ID,
                    TEST_SELLER_ID,
                    sellerName,
                    "Angkor Silk Studio",
                    i == 1 ? "Silk Krama" : "Catalog Test " + i,
                    slug,
                    description,
                    BigDecimal.valueOf(i).setScale(2),
                    category,
                    subcategory,
                    location,
                    BigDecimal.valueOf(i % 5).setScale(1),
                    i % 20,
                    100,
                    soldCount);
            jdbcTemplate.update("""
                    INSERT INTO product_images (id, product_id, url, thumbnail_url, sort_order)
                    VALUES (?, ?, ?, ?, 0)
                    """,
                    UUID.randomUUID(),
                    productId,
                    "https://cdn.khmercraft.dev/test-" + i + ".webp",
                    "https://cdn.khmercraft.dev/test-thumb-" + i + ".webp");
        }

        jdbcTemplate.update("""
                INSERT INTO products
                    (id, legacy_id, store_id, seller_user_id, seller_name, store_name,
                     name, slug, description, price, category, subcategory, location,
                     image_url, thumbnail_url, status, rating, review_count, stock, sold_count)
                VALUES (?, 'cat-test-draft', ?, ?, 'Angkor Silk', 'Angkor Silk Studio',
                        'Draft Product', 'draft-product', '', 10.00, 'Weaving', 'Silk',
                        'Siem Reap', NULL, NULL, 'DRAFT', 0, 0, 10, 0)
                """,
                UUID.randomUUID(),
                TEST_STORE_ID,
                TEST_SELLER_ID);
    }

    @Test
    void cat1DefaultPagingReturnsTwelveOfThirty() {
        ResponseEntity<Map> response =
                http.getForEntity("/api/products", Map.class);

        assertThat(response.getStatusCode())
                .as("response body: %s", response.getBody())
                .isEqualTo(HttpStatus.OK);
        assertThat((Integer) response.getBody().get("limit")).isEqualTo(12);
        assertThat(((java.util.List<?>) response.getBody().get("products"))).hasSize(12);
        assertThat(((Number) response.getBody().get("total")).intValue()).isEqualTo(30);
        assertThat(((Number) response.getBody().get("totalPages")).intValue()).isEqualTo(3);
    }

    @Test
    void cat2LimitOneThousandIsValidationError() {
        ResponseEntity<Map> response =
                http.getForEntity("/api/products?limit=1000", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(response)).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void cat3MixedCaseSearchMatchesEachCatalogField() {
        ResponseEntity<Map> response =
                http.getForEntity("/api/products?search=SiLK", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) response.getBody().get("total")).intValue()).isEqualTo(1);
        assertThat(productSlugs(response)).containsExactly("cat-test-product-1");

        ResponseEntity<Map> description =
                http.getForEntity("/api/products?search=descriptiononly", Map.class);
        ResponseEntity<Map> seller =
                http.getForEntity("/api/products?search=selleronly", Map.class);
        ResponseEntity<Map> category =
                http.getForEntity("/api/products?search=weaving&limit=60", Map.class);

        assertThat(productSlugs(description)).containsExactly("cat-test-product-1");
        assertThat(productSlugs(seller)).containsExactly("cat-test-product-1");
        assertThat(((Number) category.getBody().get("total")).intValue()).isEqualTo(30);
        assertThat(productSlugs(category))
                .hasSize(30)
                .contains("cat-test-product-1");
    }

    @Test
    void cat4RegexMetacharactersAreLiteral() {
        ResponseEntity<Map> response =
                http.getForEntity("/api/products?search=.*", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) response.getBody().get("total")).intValue()).isZero();
        assertThat((List<?>) response.getBody().get("products")).isEmpty();
    }

    @Test
    void cat7UnderFiveCapsAHigherPriceMaximum() {
        ResponseEntity<Map> response =
                http.getForEntity(
                        "/api/products?collection=under-5&priceMin=2&priceMax=100&storeId="
                                + TEST_STORE_ID + "&limit=60",
                        Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> filters =
                (Map<String, Object>) response.getBody().get("appliedFilters");
        assertThat(((Number) filters.get("priceMax")).doubleValue()).isEqualTo(5.0);
        assertThat(((Number) filters.get("priceMin")).doubleValue()).isEqualTo(2.0);
        assertThat(((Number) response.getBody().get("total")).intValue()).isEqualTo(4);
        assertThat(productSlugs(response))
                .containsExactlyInAnyOrder(
                        "cat-test-product-2",
                        "cat-test-product-3",
                        "cat-test-product-4",
                        "cat-test-product-5");
    }

    @Test
    void cat8SlugAndUuidDetailAreIdentical() {
        UUID id = jdbcTemplate.queryForObject(
                "SELECT id FROM products WHERE slug = 'cat-test-product-1'",
                UUID.class);
        ResponseEntity<Map> bySlug =
                http.getForEntity("/api/products/cat-test-product-1", Map.class);
        ResponseEntity<Map> byUuid =
                http.getForEntity("/api/products/" + id, Map.class);

        assertThat(bySlug.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(byUuid.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(byUuid.getBody()).isEqualTo(bySlug.getBody());
        assertThat(bySlug.getBody())
                .containsEntry("image", "https://cdn.khmercraft.dev/test-1.webp")
                .containsEntry("images", List.of("https://cdn.khmercraft.dev/test-1.webp"));
    }

    @Test
    void relatedProductsShareTheCategoryBestRatedFirst() {
        List<Map> related = (List<Map>) http.getForEntity("/api/products/cat-test-product-2", Map.class)
                .getBody().get("related");

        assertThat(related).extracting(product -> product.get("slug")).containsExactly(
                "cat-test-product-29", "cat-test-product-24", "cat-test-product-19", "cat-test-product-14",
                "cat-test-product-9", "cat-test-product-4", "cat-test-product-28", "cat-test-product-23");
    }

    @Test
    void imageRedirectsToTheCardPhotoByIdAndSlugAndMayBeCached() {
        UUID id = jdbcTemplate.queryForObject(
                "SELECT id FROM products WHERE slug = 'cat-test-product-1'", UUID.class);
        RestTemplate noRedirect = new RestTemplate(new JdkClientHttpRequestFactory());
        for (String path : List.of("/api/products/cat-test-product-1", "/api/v1/products/" + id)) {
            ResponseEntity<Void> response =
                    noRedirect.getForEntity(http.getRootUri() + path + "/image", Void.class);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
            assertThat(response.getHeaders().getLocation())
                    .hasToString("https://cdn.khmercraft.dev/test-thumb.webp");
            assertThat(response.getHeaders().getCacheControl()).contains("max-age=86400").contains("public");
        }

        jdbcTemplate.update("UPDATE products SET thumbnail_url = NULL WHERE slug = 'cat-test-product-1'");
        jdbcTemplate.update("DELETE FROM product_images WHERE product_id = ?", id);
        ResponseEntity<Map> missing = http.getForEntity("/api/products/" + id + "/image", Map.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(errorCode(missing)).isEqualTo("IMAGE_NOT_FOUND");
    }

    @Test
    void cat9DraftDetailIsNotFoundAnonymously() {
        ResponseEntity<Map> response =
                http.getForEntity("/api/products/draft-product", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(errorCode(response)).isEqualTo("PRODUCT_NOT_FOUND");
    }

    @Test
    void cat10ListNeverContainsBase64AndUsesUrlOrNull() {
        ResponseEntity<Map> response =
                http.getForEntity("/api/products", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        String body = response.getBody().toString();
        assertThat(body).doesNotContain("data:");

        java.util.List<Map> products =
                (java.util.List<Map>) response.getBody().get("products");
        for (Map product : products) {
            assertThat(product).containsEntry("images", List.of()).containsEntry("variants", List.of());
            assertThat(product).containsKey("image");
            assertThat(product.get("image")).isNull();
            assertThat(product.get("hasImage")).isEqualTo(true);
        }
    }

    @Test
    void unknownSortFieldReturnsBadRequest() {
        ResponseEntity<Map> response =
                http.getForEntity("/api/products?sort=name", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorCode(response)).isEqualTo("INVALID_SORT_FIELD");
    }

    @Test
    void pageBeyondLastReturnsAnEmptyPage() {
        ResponseEntity<Map> response =
                http.getForEntity("/api/products?page=1000", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((java.util.List<?>) response.getBody().get("products")).isEmpty();
    }

    @Test
    void v1ListUsesVersionedCollectionAndStringMoney() {
        ResponseEntity<Map> response =
                http.getForEntity("/api/v1/products", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsKeys("items", "page", "limit", "total", "hasNext");
        java.util.List<Map> items = (java.util.List<Map>) response.getBody().get("items");
        if (!items.isEmpty()) {
            Map<String, Object> price = (Map<String, Object>) items.getFirst().get("price");
            assertThat(price.get("currency")).isEqualTo("USD");
            assertThat(price.get("amount")).isInstanceOf(String.class);
        }
    }

    @Test
    void cat5AndCat6SortInDescendingAndAscendingPrice() {
        ResponseEntity<Map> low =
                http.getForEntity("/api/products?sort=price-low&limit=60&storeId="
                        + TEST_STORE_ID, Map.class);
        ResponseEntity<Map> popular =
                http.getForEntity("/api/products?sort=popular&limit=60&storeId="
                        + TEST_STORE_ID, Map.class);
        assertThat(low.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(popular.getStatusCode()).isEqualTo(HttpStatus.OK);

        java.util.List<Map> lowProducts =
                (java.util.List<Map>) low.getBody().get("products");
        List<BigDecimal> lowPrices = lowProducts.stream()
                .map(product -> new BigDecimal(product.get("price").toString()))
                .toList();
        assertThat(lowPrices).hasSize(30).isSortedAccordingTo(Comparator.naturalOrder());

        List<String> popularSlugs = productSlugs(popular);
        List<Integer> soldCounts =
                ((List<Map>) popular.getBody().get("products")).stream()
                        .map(product -> ((Number) product.get("soldCount")).intValue())
                        .toList();
        assertThat(soldCounts).isSortedAccordingTo(Comparator.reverseOrder());
        assertThat(popularSlugs.indexOf("cat-test-product-2"))
                .isLessThan(popularSlugs.indexOf("cat-test-product-1"));
        assertThat(popularSlugs.indexOf("cat-test-product-1"))
                .isLessThan(popularSlugs.indexOf("cat-test-product-10"));
    }

    @Test
    void filterMatrixAndKhmerEnglishSearchReturnExactProducts() {
        ResponseEntity<Map> category =
                http.getForEntity("/api/products?category=Weaving&subcategory=Silk&storeId="
                        + TEST_STORE_ID + "&limit=60", Map.class);
        ResponseEntity<Map> slugFilters =
                http.getForEntity("/api/products?category=weaving-crafts"
                        + "&subcategory=silk-cotton&location=phnom-penh-cambodia"
                        + "&priceMin=1&priceMax=1&storeId=" + TEST_STORE_ID, Map.class);
        ResponseEntity<Map> english =
                http.getForEntity("/api/products?search=CATALOG&location=siem-reap"
                        + "&storeId=" + TEST_STORE_ID + "&limit=60", Map.class);
        ResponseEntity<Map> khmer =
                http.getForEntity("/api/products?search=សូត្រ&storeId="
                        + TEST_STORE_ID, Map.class);

        assertThat(category.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) category.getBody().get("total")).intValue()).isEqualTo(29);
        assertThat(productSlugs(category)).hasSize(29);
        assertThat(slugFilters.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(productSlugs(slugFilters)).containsExactly("cat-test-product-1");
        assertThat(english.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) english.getBody().get("total")).intValue()).isEqualTo(29);
        assertThat(productSlugs(english)).hasSize(29);
        assertThat(khmer.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(productSlugs(khmer)).containsExactly("cat-test-product-1");
    }

    @Test
    void categoryTreeShowsVisibleRootsAndDoesNotDoubleCountSubcategories() {
        ResponseEntity<Map> response = http.getForEntity("/api/categories", Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) response.getBody().get("total")).intValue()).isEqualTo(1);
        List<Map> categories = (List<Map>) response.getBody().get("categories");
        assertThat(categories).hasSize(1);
        Map<String, Object> root = categories.getFirst();
        assertThat(root.get("name")).isEqualTo("Weaving");
        assertThat(((Number) root.get("productCount")).intValue()).isEqualTo(29);
        List<Map> subcategories = (List<Map>) root.get("subcategories");
        assertThat(subcategories).hasSize(1);
        assertThat(subcategories.getFirst().get("name")).isEqualTo("Silk");
        assertThat(((Number) subcategories.getFirst().get("productCount")).intValue())
                .isEqualTo(29);
    }

    @Test
    void productListStatementCountDoesNotGrowWithPageSize() {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        assertThat(statistics.isStatisticsEnabled()).isTrue();

        statistics.clear();
        ResponseEntity<Map> twelveItems = http.getForEntity(
                "/api/products?limit=12&storeId=" + TEST_STORE_ID, Map.class);
        long twelveItemStatements = statistics.getPrepareStatementCount();

        statistics.clear();
        ResponseEntity<Map> twentyFourItems = http.getForEntity(
                "/api/products?limit=24&storeId=" + TEST_STORE_ID, Map.class);
        long twentyFourItemStatements = statistics.getPrepareStatementCount();

        assertThat(twelveItems.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(twentyFourItems.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(twelveItemStatements).isPositive();
        assertThat(twentyFourItemStatements).isEqualTo(twelveItemStatements);
    }

    @Test
    void twentyFourItemPageStaysBelowTwoHundredAndFiftyKilobytes() {
        ResponseEntity<String> response =
                http.getForEntity("/api/products?limit=24", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
                .isLessThan(250 * 1024);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "page=0", "page=abc", "limit=0", "limit=61", "priceMin=-1", "priceMax=1000001",
        "priceMin=10&priceMax=5", "collection=unknown", "status=UNKNOWN", "storeId=not-a-uuid"
    })
    void invalidFiltersAreValidationErrors(String query) {
        ResponseEntity<Map> response = http.getForEntity("/api/products?" + query, Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(errorCode(response)).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void priceFilterWithThreeDecimalsIsCompared() {
        ResponseEntity<Map> response = http.getForEntity("/api/products?priceMin=2.255&priceMax=4", Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(productSlugs(response)).containsExactlyInAnyOrder("cat-test-product-3", "cat-test-product-4");
    }

    @Test
    void onlyAnAdminMayListUnpublishedProducts() {
        assertThat(statuses(http.getForEntity("/api/products?status=DRAFT", Map.class))).containsOnly("ACTIVE");
        assertThat(statuses(listDraftsAs(TestUserRole.SELLER))).containsOnly("ACTIVE");
        assertThat(productSlugs(listDraftsAs(TestUserRole.ADMIN))).containsExactly("draft-product");
    }

    @Test
    void routesOutsideThePublicReadsNeedACaller() {
        assertThat(http.getForEntity("/api/admin/products", Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(http.postForEntity("/api/products", Map.of(), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void everyProductAppearsOnceAcrossThePagesOfEverySort() {
        for (String sort : List.of("newest", "price-low", "price-high", "rating", "popular")) {
            List<String> seen = new ArrayList<>();
            for (int page = 1; page <= 5; page++) {
                seen.addAll(productSlugs(http.getForEntity(
                        "/api/products?limit=7&page=" + page + "&sort=" + sort, Map.class)));
            }
            assertThat(seen).as(sort).hasSize(30).doesNotHaveDuplicates();
        }
    }

    /** The golden search set of PHASE-P2 §6. */
    @ParameterizedTest
    @CsvSource({
        "krama,1", "KRAMA,1", "ilk kra,1", "សូត្រ,1", "សូ,1", "Catalog test,29", "textiles,29",
        "%,0", "_,0", "(,0", "c++,0", "'\\',0", "no-such-product,0"
    })
    void goldenSearchesFindTheKnownNumberOfProducts(String search, int expected) {
        ResponseEntity<Map> response = http.getForEntity("/api/products?search={search}", Map.class, search);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) response.getBody().get("total")).intValue()).isEqualTo(expected);
    }

    private ResponseEntity<Map> listDraftsAs(TestUserRole role) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(new IdGenerator().nextId(), role, 0)));
        return http.exchange("/api/products?status=DRAFT", HttpMethod.GET, new HttpEntity<>(headers), Map.class);
    }

    private static List<String> statuses(ResponseEntity<Map> response) {
        return ((List<Map>) response.getBody().get("products")).stream()
                .map(product -> (String) product.get("status"))
                .toList();
    }

    private static String errorCode(ResponseEntity<Map> response) {
        Map<String, Object> error =
                (Map<String, Object>) response.getBody().get("error");
        if (error == null) {
            error = (Map<String, Object>) response.getBody();
        }
        return String.valueOf(error.get("code"));
    }

    private static List<String> productSlugs(ResponseEntity<Map> response) {
        List<Map> products = (List<Map>) response.getBody().get("products");
        return products.stream()
                .map(product -> (String) product.get("slug"))
                .toList();
    }
}
