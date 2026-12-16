package dev.khmercraft.catalog.shadow;

import dev.khmercraft.catalog.domain.CatalogNames;
import dev.khmercraft.catalog.domain.ProductCollection;
import dev.khmercraft.catalog.domain.ProductSort;
import dev.khmercraft.catalog.migration.LegacyIds;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The reads to compare, derived from the migrated data: every product page and photo, every page of
 * every sort, every filter value by name and by slug, the search golden set, and invalid input.
 */
final class ShadowCorpus {

    /** Golden search set (PHASE-P2 §6): English, Khmer, mixed case, partial words and pattern characters. */
    private static final List<String> SEARCHES = List.of(
            "silk", "SILK", "pal", "rice", "Bamboo", "hand-woven", "phone", "cream", "book", "snack",
            "ក្រមា", "សូត្រ", "ស្ករត្នោត", "អង្ករ",
            ".*", "[", "(", "c++", "%", "_", "\\", "'", "no-such-product-anywhere");

    private static final List<String> INVALID = List.of(
            "limit=0", "limit=61", "limit=1000", "page=0", "page=-1", "page=abc", "priceMin=-1", "priceMax=1000001",
            "priceMin=10&priceMax=5", "collection=unknown", "status=UNKNOWN", "sort=name",
            "search=" + "x".repeat(121), "category=" + "x".repeat(81), "storeId=not-an-id");

    private ShadowCorpus() {
    }

    static List<ShadowCase> from(JdbcTemplate jdbc) {
        Set<ShadowCase> cases = new LinkedHashSet<>();
        cases.add(ShadowCase.same(ShadowCase.Kind.CATEGORIES, "/api/categories"));
        list(cases, "");

        Integer total = jdbc.queryForObject("SELECT count(*) FROM products WHERE status = 'ACTIVE'", Integer.class);
        for (ProductSort sort : ProductSort.values()) {
            for (int page = 1; page <= total / 24 + 2; page++) {
                list(cases, "sort=" + sort.key() + "&limit=24&page=" + page);
            }
        }
        for (ProductCollection collection : ProductCollection.values()) {
            list(cases, "limit=60&collection=" + collection.key());
            list(cases, "limit=60&sort=price-low&collection=" + collection.key());
            list(cases, "limit=60&priceMax=3&category=Weaving&collection=" + collection.key());
        }
        for (String field : List.of("category", "subcategory", "location")) {
            for (String name : jdbc.queryForList("SELECT DISTINCT " + field + " FROM products WHERE " + field
                    + " <> '' ORDER BY 1", String.class)) {
                list(cases, "limit=60&" + field + "=" + encode(name));
                if (!CatalogNames.slugOf(name).isEmpty()) {
                    list(cases, "limit=60&" + field + "=" + CatalogNames.slugOf(name));
                }
            }
        }
        for (UUID store : jdbc.queryForList("SELECT DISTINCT store_id FROM products", UUID.class)) {
            cases.add(new ShadowCase(ShadowCase.Kind.LIST,
                    "/api/products?limit=60&storeId=" + LegacyIds.toObjectId(store),
                    "/api/products?limit=60&storeId=" + store));
        }
        for (String search : SEARCHES) {
            list(cases, "limit=60&search=" + encode(search));
        }
        for (String range : List.of("priceMin=5", "priceMax=5", "priceMin=5&priceMax=20", "priceMin=2.255",
                "priceMin=0&priceMax=1000000", "status=ACTIVE", "status=DRAFT")) {
            list(cases, "limit=60&" + range);
        }
        INVALID.forEach(query -> list(cases, query));

        for (String slug : jdbc.queryForList("SELECT slug FROM products WHERE legacy_id IS NOT NULL ORDER BY slug",
                String.class)) {
            cases.add(ShadowCase.same(ShadowCase.Kind.DETAIL, "/api/products/" + encode(slug)));
            cases.add(ShadowCase.same(ShadowCase.Kind.IMAGE, "/api/products/" + encode(slug) + "/image"));
        }
        for (UUID id : jdbc.queryForList("SELECT id FROM products WHERE legacy_id IS NOT NULL", UUID.class)) {
            String legacyPath = "/api/products/" + LegacyIds.toObjectId(id);
            cases.add(new ShadowCase(ShadowCase.Kind.DETAIL, legacyPath, "/api/products/" + id));
            cases.add(new ShadowCase(ShadowCase.Kind.IMAGE, legacyPath + "/image", "/api/products/" + id + "/image"));
        }
        cases.add(ShadowCase.same(ShadowCase.Kind.DETAIL, "/api/products/no-such-product-anywhere"));
        cases.add(ShadowCase.same(ShadowCase.Kind.IMAGE, "/api/products/no-such-product-anywhere/image"));
        return new ArrayList<>(cases);
    }

    private static void list(Set<ShadowCase> cases, String query) {
        cases.add(ShadowCase.same(ShadowCase.Kind.LIST, "/api/products" + (query.isEmpty() ? "" : "?" + query)));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
