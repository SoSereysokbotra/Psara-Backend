package dev.khmercraft.store.shadow;

import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.store.shadow.ShadowCase.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The reads to compare, derived from the migrated data: the seller list, every page of the directory,
 * every store by id and by slug with its categories and collections, every collection also asked for in
 * another store, and invalid input.
 */
final class ShadowCorpus {

    private static final String UNKNOWN_LEGACY_ID = "000000000000000000000000";
    private static final List<String> INVALID = List.of(
            "limit=0", "limit=61", "limit=abc", "page=0", "page=-1", "page=abc", "page=1.5");

    private ShadowCorpus() {
    }

    private record StoreRow(UUID id, String slug, boolean open) {
    }

    static List<ShadowCase> from(JdbcTemplate jdbc) {
        List<StoreRow> stores = jdbc.query("SELECT id, slug, onboarding_status = 'COMPLETED' AS open FROM stores "
                        + "WHERE legacy_id IS NOT NULL ORDER BY id",
                (row, index) -> new StoreRow(
                        row.getObject("id", UUID.class), row.getString("slug"), row.getBoolean("open")));
        List<ShadowCase> cases = new ArrayList<>();
        cases.add(ShadowCase.same(Kind.SELLERS, "/api/sellers"));
        cases.add(ShadowCase.same(Kind.DIRECTORY, "/api/sellers/stores"));
        for (int limit : new int[] {1, 2, 7, 20, 60}) {
            for (int page = 1; page <= stores.size() / limit + 2; page++) {
                cases.add(ShadowCase.same(Kind.DIRECTORY, "/api/sellers/stores?limit=" + limit + "&page=" + page));
            }
        }
        INVALID.forEach(query -> cases.add(ShadowCase.same(Kind.DIRECTORY, "/api/sellers/stores?" + query)));

        stores.forEach(store -> {
            String legacyId = LegacyIds.toObjectId(store.id());
            for (Kind kind : List.of(Kind.STORE, Kind.CATEGORIES)) {
                cases.add(new ShadowCase(kind, path(kind) + legacyId, path(kind) + store.id(), store.open()));
                cases.add(new ShadowCase(kind, path(kind) + store.slug(), path(kind) + store.slug(), store.open()));
            }
            cases.add(new ShadowCase(Kind.COLLECTIONS, path(Kind.COLLECTIONS) + legacyId,
                    path(Kind.COLLECTIONS) + store.id(), store.open()));
        });
        for (Kind kind : List.of(Kind.STORE, Kind.CATEGORIES, Kind.COLLECTIONS)) {
            cases.add(new ShadowCase(kind, path(kind) + UNKNOWN_LEGACY_ID,
                    path(kind) + LegacyIds.toUuid(UNKNOWN_LEGACY_ID, LegacyIds.STORE), false));
        }
        collections(jdbc, stores, cases);
        return cases;
    }

    private static void collections(JdbcTemplate jdbc, List<StoreRow> stores, List<ShadowCase> cases) {
        jdbc.query("SELECT id, store_id, slug FROM store_collections WHERE legacy_id IS NOT NULL ORDER BY id", row -> {
            UUID id = row.getObject("id", UUID.class);
            UUID owner = row.getObject("store_id", UUID.class);
            String slug = row.getString("slug");
            stores.stream().filter(store -> store.id().equals(owner)).findFirst().ifPresent(store -> {
                addCollection(cases, store, LegacyIds.toObjectId(id), id.toString());
                addCollection(cases, store, slug, slug);
            });
            stores.stream().filter(store -> !store.id().equals(owner)).findFirst()
                    .ifPresent(other -> addCollection(cases, other, LegacyIds.toObjectId(id), id.toString()));
        });
    }

    private static void addCollection(List<ShadowCase> cases, StoreRow store, String legacyKey, String key) {
        cases.add(new ShadowCase(Kind.COLLECTION,
                path(Kind.COLLECTION) + LegacyIds.toObjectId(store.id()) + "/" + legacyKey,
                path(Kind.COLLECTION) + store.id() + "/" + key, store.open()));
    }

    private static String path(Kind kind) {
        return switch (kind) {
            case SELLERS -> "/api/sellers";
            case DIRECTORY, STORE -> "/api/sellers/stores/";
            case CATEGORIES -> "/api/store-categories/stores/";
            case COLLECTIONS, COLLECTION -> "/api/store-collections/stores/";
        };
    }
}
