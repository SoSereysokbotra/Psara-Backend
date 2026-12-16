package dev.khmercraft.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

/** The rules that the database itself keeps. */
class StoreSchemaIT extends StoreIntegrationTest {

    private static final String WAREHOUSE =
            "INSERT INTO warehouses (id, store_id, name, province, is_default, is_active) "
                    + "VALUES (gen_random_uuid(), ?, ?, 'Kampot', ?, ?)";

    @Test
    void everyTableOfThePhaseExistsAndFollowersDoNot() {
        assertThat(jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'store'", String.class))
                .contains("stores", "seller_applications", "store_categories", "store_subcategories",
                        "store_collections", "store_collection_products", "warehouses", "store_settings", "store_hours",
                        "outbox_events", "processed_events")
                .as("Q-07").doesNotContain("store_followers");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "UPDATE stores SET avatar_url = 'data:image/png;base64,AAAA'",
        "UPDATE stores SET cover_urls = '[\"data:image/png;base64,AAAA\"]'",
        "UPDATE stores SET theme = 'NEON'",
        "UPDATE stores SET rating = 5.1",
        "INSERT INTO stores (id, user_id, store_name, slug) "
                + "SELECT gen_random_uuid(), user_id, 'Second store', 'second' FROM stores",
        "INSERT INTO stores (id, user_id, store_name, slug) "
                + "SELECT gen_random_uuid(), gen_random_uuid(), 'Same slug', slug FROM stores",
    })
    void aStoreThatBreaksARuleIsRefused(String statement) {
        clayStore();
        assertThatThrownBy(() -> jdbc.update(statement)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aStoreHasOneActiveDefaultWarehouse() {
        clayStore();
        jdbc.update(WAREHOUSE, CLAY_STORE, "Shop", true, true);
        assertThatCode(() -> jdbc.update(WAREHOUSE, CLAY_STORE, "Old shop", true, false)).doesNotThrowAnyException();
        assertThatThrownBy(() -> jdbc.update(WAREHOUSE, CLAY_STORE, "Barn", true, true))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void removingAStoreRemovesWhatBelongsToIt() {
        clayStore();
        UUID category = UUID.randomUUID();
        jdbc.update(WAREHOUSE, CLAY_STORE, "Shop", true, true);
        jdbc.update("INSERT INTO store_categories (id, store_id, name, slug) VALUES (?, ?, 'Pots', 'pots')",
                category, CLAY_STORE);
        jdbc.update("INSERT INTO store_subcategories (id, store_category_id, name, slug) "
                + "VALUES (gen_random_uuid(), ?, 'Big', 'big')", category);
        jdbc.update("DELETE FROM stores");
        assertThat(jdbc.queryForObject("SELECT (SELECT count(*) FROM warehouses) "
                + "+ (SELECT count(*) FROM store_categories) + (SELECT count(*) FROM store_subcategories)",
                Integer.class)).isZero();
    }
}
