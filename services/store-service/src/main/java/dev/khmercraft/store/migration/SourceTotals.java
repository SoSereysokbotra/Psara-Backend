package dev.khmercraft.store.migration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import org.bson.Document;
import org.springframework.jdbc.core.JdbcTemplate;

/** Totals over the raw source documents, kept apart from the importer so that they can disagree with it. */
final class SourceTotals {

    /** The same totals under the same names, counted in the store tables over the migrated rows only. */
    private static final String TARGET = """
            WITH s AS (SELECT * FROM stores WHERE legacy_id IS NOT NULL),
                 a AS (SELECT * FROM seller_applications WHERE legacy_id IS NOT NULL),
                 c AS (SELECT * FROM store_categories WHERE legacy_id IS NOT NULL),
                 k AS (SELECT * FROM store_collections WHERE legacy_id IS NOT NULL),
                 w AS (SELECT * FROM warehouses WHERE legacy_id IS NOT NULL)
            SELECT 'stores' AS name, count(*) AS total FROM s
            UNION ALL SELECT 'stores ' || onboarding_status, count(*) FROM s GROUP BY onboarding_status
            UNION ALL SELECT 'stores verification ' || verification_status, count(*) FROM s
                GROUP BY verification_status
            UNION ALL SELECT 'stores on ' || subscription_plan, count(*) FROM s GROUP BY subscription_plan
            UNION ALL SELECT 'stores with a logo', count(avatar_url) FROM s
            UNION ALL SELECT 'store cover photos', coalesce(sum(jsonb_array_length(cover_urls)), 0) FROM s
            UNION ALL SELECT 'store reviews', coalesce(sum(review_count), 0) FROM s
            UNION ALL SELECT 'applications', count(*) FROM a
            UNION ALL SELECT 'applications ' || status, count(*) FROM a GROUP BY status
            UNION ALL SELECT 'categories', count(*) FROM c
            UNION ALL SELECT 'categories hidden', count(*) FROM c WHERE NOT visible
            UNION ALL SELECT 'subcategories', count(*) FROM store_subcategories
                WHERE store_category_id IN (SELECT id FROM c)
            UNION ALL SELECT 'collections', count(*) FROM k
            UNION ALL SELECT 'collections hidden', count(*) FROM k WHERE NOT visible
            UNION ALL SELECT 'products in collections', count(*) FROM store_collection_products
                WHERE collection_id IN (SELECT id FROM k)
            UNION ALL SELECT 'warehouses', count(*) FROM w
            UNION ALL SELECT 'warehouses default', count(*) FROM w WHERE is_default
            """;

    private final Map<String, Long> totals = new TreeMap<>();

    void store(Document store) {
        add("stores", 1);
        add("stores " + store.getOrDefault("onboardingStatus", "PENDING"), 1);
        add("stores verification " + store.getOrDefault("verificationStatus", "UNVERIFIED"), 1);
        add("stores on " + store.getOrDefault("subscriptionPlan", "STARTER"), 1);
        add("stores with a logo", store.get("storeAvatarUrl") instanceof String logo && !logo.isEmpty() ? 1 : 0);
        add("store cover photos", size(store, "storeCoverImages"));
        add("store reviews", store.get("reviewCount") instanceof Number reviews ? reviews.longValue() : 0);
    }

    void application(Document application) {
        add("applications", 1);
        add("applications " + application.getOrDefault("status", "SUBMITTED"), 1);
    }

    void category(Document category) {
        add("categories", 1);
        add("categories hidden", Boolean.FALSE.equals(category.get("visible")) ? 1 : 0);
        add("subcategories", size(category, "subcategories"));
    }

    void collection(Document collection) {
        add("collections", 1);
        add("collections hidden", Boolean.FALSE.equals(collection.get("visible")) ? 1 : 0);
        add("products in collections", collection.get("productIds") instanceof List<?> ids
                ? ids.stream().distinct().count() : 0);
    }

    void warehouse(Document warehouse) {
        add("warehouses", 1);
        add("warehouses default", Boolean.TRUE.equals(warehouse.get("isDefault")) ? 1 : 0);
    }

    List<MigrationReport.Check> compareWith(JdbcTemplate jdbc) {
        Map<String, Long> target = new TreeMap<>();
        jdbc.query(TARGET, row -> {
            target.put(row.getString("name"), row.getLong("total"));
        });
        TreeSet<String> names = new TreeSet<>(totals.keySet());
        names.addAll(target.keySet());
        List<MigrationReport.Check> checks = new ArrayList<>();
        names.forEach(name -> checks.add(new MigrationReport.Check(
                name, totals.getOrDefault(name, 0L), target.getOrDefault(name, 0L))));
        return checks;
    }

    private void add(String name, long amount) {
        totals.merge(name, amount, Long::sum);
    }

    private static int size(Document source, String key) {
        return source.get(key) instanceof List<?> list ? list.size() : 0;
    }
}
