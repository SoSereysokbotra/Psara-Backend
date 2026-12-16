package dev.khmercraft.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Categories, collections and the seller directory of a storefront. */
class StorefrontIT extends StoreIntegrationTest {

    private static final String CATEGORIES = "/api/store-categories/stores/angkor-silk-studio";
    private static final String COLLECTIONS = "/api/store-collections/stores/angkor-silk-studio";

    @BeforeEach
    void twoStores() {
        silkStore();
        clayStore();
    }

    private void category(UUID store, String slug, boolean visible, int order, String... subcategories) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO store_categories (id, store_id, name, slug, visible, sort_order) "
                + "VALUES (?, ?, ?, ?, ?, ?)", id, store, slug, slug, visible, order);
        for (int i = 0; i < subcategories.length; i++) {
            jdbc.update("INSERT INTO store_subcategories (id, store_category_id, name, slug, visible, sort_order) "
                            + "VALUES (gen_random_uuid(), ?, ?, ?, ?, ?)",
                    id, subcategories[i], subcategories[i], !subcategories[i].startsWith("hidden"),
                    subcategories.length - i);
        }
    }

    private UUID collection(UUID store, String slug, boolean visible, int order, UUID... products) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO store_collections (id, store_id, name, slug, visible, sort_order) "
                + "VALUES (?, ?, ?, ?, ?, ?)", id, store, slug, slug, visible, order);
        for (int i = 0; i < products.length; i++) {
            jdbc.update("INSERT INTO store_collection_products (collection_id, product_id, sort_order) "
                    + "VALUES (?, ?, ?)", id, products[i], i);
        }
        return id;
    }

    @Test
    void shoppersSeeTheVisibleTreeInTheSellersOrder() {
        category(SILK_STORE, "second", true, 2);
        category(SILK_STORE, "first", true, 1, "b", "hidden-sub", "a");
        category(SILK_STORE, "hidden", false, 0);
        category(CLAY_STORE, "other-store", true, 0);

        JsonNode categories = get(CATEGORIES).getBody().path("categories");

        assertThat(categories).extracting(category -> category.path("slug").asText())
                .containsExactly("first", "second");
        assertThat(categories.path(0).path("subcategories").findValuesAsText("slug")).containsExactly("a", "b");
        assertThat(get("/api/store-categories/stores/" + SILK_STORE).getBody().path("categories"))
                .isEqualTo(categories);
    }

    @Test
    void theOwnerSeesTheHiddenPartsToo() {
        category(SILK_STORE, "first", true, 1, "hidden-sub", "a");
        category(SILK_STORE, "hidden", false, 0);

        JsonNode categories = getAs(SILK_OWNER, "/api/store-categories/my-stores/" + SILK_STORE).getBody()
                .path("categories");

        assertThat(categories).extracting(category -> category.path("slug").asText())
                .containsExactly("hidden", "first");
        assertThat(categories.path(0).path("visible").asBoolean()).isFalse();
        assertThat(categories.path(1).path("subcategories").findValuesAsText("slug"))
                .containsExactly("a", "hidden-sub");
    }

    @Test
    void collectionsShowPublishedProductsInTheSellersOrderAndNothingOfADraft() {
        collection(SILK_STORE, "second", true, 2);
        collection(SILK_STORE, "first", true, 1, UUID.randomUUID(), DRAFT, KRAMA);
        collection(SILK_STORE, "hidden", false, 0, KRAMA);
        collection(CLAY_STORE, "other-store", true, 0, KRAMA);

        JsonNode collections = get(COLLECTIONS).getBody().path("collections");

        assertThat(collections).extracting(collection -> collection.path("slug").asText())
                .containsExactly("first", "second");
        assertThat(collections.path(0).path("products").findValuesAsText("name")).containsExactly("Silk Krama");
        assertThat(collections.path(0).path("productCount").asInt()).isEqualTo(1);
        assertThat(collections.path(0).path("productIds")).hasSize(1);
        assertThat(collections.path(1).path("products")).isEmpty();
    }

    @Test
    void aCollectionIsFoundByIdAndSlugInItsOwnStoreOnly() {
        UUID id = collection(SILK_STORE, "gifts", true, 0, KRAMA);
        collection(SILK_STORE, "hidden", false, 0, KRAMA);

        JsonNode bySlug = get(COLLECTIONS + "/gifts").getBody();
        assertThat(bySlug.path("id").asText()).isEqualTo(id.toString());
        assertThat(get(COLLECTIONS + "/" + id).getBody()).isEqualTo(bySlug);

        for (String path : List.of(COLLECTIONS + "/hidden", COLLECTIONS + "/" + UUID.randomUUID(),
                "/api/store-collections/stores/kampot-pottery/" + id,
                "/api/store-collections/stores/kampot-pottery/gifts")) {
            ResponseEntity<JsonNode> missing = get(path);
            assertThat(missing.getStatusCode()).as(path).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(code(missing)).isEqualTo("COLLECTION_NOT_FOUND");
        }
    }

    @Test
    void anUnknownStoreIsNotFoundOnEveryStorefrontRoute() {
        for (String path : List.of("/api/store-categories/stores/nope", "/api/store-collections/stores/nope",
                "/api/store-collections/stores/nope/gifts")) {
            ResponseEntity<JsonNode> missing = get(path);
            assertThat(missing.getStatusCode()).as(path).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(code(missing)).isEqualTo("STORE_NOT_FOUND");
        }
    }

    /** The catalog takes at most 100 ids a call; products shared by collections are asked for once. */
    @Test
    void productsAreFetchedInBatches() {
        UUID[] many = new UUID[120];
        java.util.Arrays.setAll(many, i -> i == 119 ? KRAMA : UUID.randomUUID());
        collection(SILK_STORE, "many", true, 0, many);
        collection(SILK_STORE, "one", true, 1, KRAMA);

        JsonNode collections = get(COLLECTIONS).getBody().path("collections");

        assertThat(collections).extracting(collection -> collection.path("productCount").asInt())
                .containsExactly(1, 1);
        assertThat(BATCH_SIZES).containsExactly(100, 20);
    }

    @Test
    void withoutProductsTheCatalogIsNotAsked() {
        collection(SILK_STORE, "empty", true, 0);
        catalogStatus = 500;
        assertThat(get(COLLECTIONS).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(BATCH_SIZES).isEmpty();
    }

    @Test
    void aFailingCatalogGives503AndTheRestOfTheStorefrontStillWorks() {
        collection(SILK_STORE, "gifts", true, 0, KRAMA);
        catalogStatus = 500;
        for (String path : List.of(COLLECTIONS, COLLECTIONS + "/gifts", "/api/sellers")) {
            ResponseEntity<JsonNode> failed = get(path);
            assertThat(failed.getStatusCode()).as(path).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(code(failed)).isEqualTo("UPSTREAM_UNAVAILABLE");
        }
        assertThat(get(CATEGORIES).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(get("/api/sellers/stores").getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
