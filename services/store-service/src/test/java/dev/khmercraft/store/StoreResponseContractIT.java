package dev.khmercraft.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import dev.khmercraft.security.ServiceTokens;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

/**
 * Every response, value for value, against {@code contracts/fixtures/store} and, for the internal
 * lookups, {@code contracts/fixtures/internal}. A field added to a response fails here (STORE-2).
 */
class StoreResponseContractIT extends StoreIntegrationTest {

    private static final UUID CATEGORY = UUID.fromString("018f0000-0000-7000-8000-0000000000c1");
    private static final UUID COLLECTION = UUID.fromString("018f0000-0000-7000-8000-0000000000d1");

    @BeforeEach
    void aCompleteStorefront() {
        silkStore();
        jdbc.update("INSERT INTO store_categories (id, store_id, name, slug, description, image_url, sort_order) "
                + "VALUES (?, ?, 'Scarves', 'scarves', 'Light and warm', 'https://cdn.test/scarves.webp', 1)",
                CATEGORY, SILK_STORE);
        jdbc.update("INSERT INTO store_subcategories (id, store_category_id, name, slug, sort_order) "
                + "VALUES ('018f0000-0000-7000-8000-0000000000c2', ?, 'Silk', 'silk', 1)", CATEGORY);
        jdbc.update("INSERT INTO store_collections (id, store_id, name, slug, sort_order) "
                + "VALUES (?, ?, 'Gifts', 'gifts', 1)", COLLECTION, SILK_STORE);
        jdbc.update("INSERT INTO store_collection_products (collection_id, product_id) VALUES (?, ?)",
                COLLECTION, KRAMA);
    }

    @Test
    void publicAndOwnerResponsesMatchTheContract() {
        assertThat(get("/api/sellers").getBody()).isEqualTo(contract("store/sellers-response.json"));
        assertThat(get("/api/sellers/stores").getBody()).isEqualTo(contract("store/store-list-response.json"));
        assertThat(get("/api/sellers/stores/angkor-silk-studio").getBody())
                .isEqualTo(contract("store/store-detail-response.json"));
        assertThat(getAs(SILK_OWNER, "/api/sellers/my-stores").getBody())
                .isEqualTo(contract("store/my-stores-response.json"));
        assertThat(getAs(SILK_OWNER, "/api/sellers/my-stores/" + SILK_STORE).getBody())
                .isEqualTo(contract("store/my-stores-response.json").get(0));
        assertThat(get("/api/store-categories/stores/angkor-silk-studio").getBody())
                .isEqualTo(contract("store/categories-response.json"));
        assertThat(getAs(SILK_OWNER, "/api/store-categories/my-stores/" + SILK_STORE).getBody())
                .isEqualTo(contract("store/my-categories-response.json"));
        JsonNode collections = contract("store/collections-response.json");
        assertThat(get("/api/store-collections/stores/angkor-silk-studio").getBody()).isEqualTo(collections);
        assertThat(get("/api/store-collections/stores/angkor-silk-studio/gifts").getBody())
                .isEqualTo(collections.path("collections").get(0));
    }

    @Test
    void v1DiffersOnlyInTheListEnvelopeAndInMoney() {
        JsonNode list = get("/api/v1/sellers/stores").getBody();
        assertThat(list.path("items")).isEqualTo(contract("store/store-list-response.json").path("stores"));
        assertThat(list.path("total").asInt()).isEqualTo(1);
        assertThat(get("/api/v1/sellers").getBody()).isEqualTo(contract("store/sellers-response.json"));
        assertThat(get("/api/v1/store-collections/stores/angkor-silk-studio").getBody()
                .at("/collections/0/products/0/price").toString())
                .isEqualTo("{\"amount\":\"42.00\",\"currency\":\"USD\"}");
        assertThat(get("/api/v1/store-collections/stores/angkor-silk-studio/gifts").getBody()
                .at("/products/0/price/amount").asText()).isEqualTo("42.00");
    }

    @Test
    void errorsUseTheEnvelopeOfTheirPathFamily() {
        assertThat(get("/api/sellers/stores/nope").getBody()).isEqualTo(contract("store/error-legacy.json"));
        JsonNode problem = get("/api/v1/sellers/stores/nope").getBody();
        assertThat(problem.path("code").asText()).isEqualTo("STORE_NOT_FOUND");
        assertThat(problem.path("status").asInt()).isEqualTo(404);
    }

    /** STORE-2 and A-16: named one by one, so that nobody "fixes" the contract file to let them in. */
    @Test
    void store2NoPrivateFieldIsPublic() {
        for (String path : List.of("/api/sellers/stores", "/api/sellers/stores/angkor-silk-studio",
                "/api/v1/sellers/stores", "/api/v1/sellers/stores/angkor-silk-studio")) {
            JsonNode answer = get(path).getBody();
            List<String> names = new ArrayList<>();
            collectNames(answer, names);
            assertThat(names).as(path).isNotEmpty().doesNotContain("email", "userId", "ownerId", "payout", "posKhqr",
                    "bakong", "paymentMethod", "pendingPlan", "onboardingStatus", "verificationStatus", "adminNotes",
                    "rejectionReason", "legacyId", "version", "products");
            assertThat(answer.toString()).doesNotContain("private@bank").doesNotContain(SILK_OWNER.toString());
        }
    }

    @Test
    void aStoredValueThatIsNoPublicUrlIsNotShown() {
        jdbc.update("UPDATE stores SET avatar_url = 'uploads/logo.png', cover_urls = '[]'");
        JsonNode store = get("/api/sellers/stores/angkor-silk-studio").getBody();
        assertThat(store.path("logoUrl").isNull()).isTrue();
        assertThat(store.path("bannerUrl").isNull()).isTrue();
    }

    @Test
    void internalLookupsMatchTheSharedContractAndNeedAServiceToken() {
        String byId = "/internal/stores/" + SILK_STORE;
        assertThat(internal(byId)).isEqualTo(contract("internal/store-response.json"));
        assertThat(internal("/internal/stores/by-owner/" + SILK_OWNER))
                .isEqualTo(contract("internal/stores-by-owner-response.json"));
        assertThat(internal("/internal/stores/by-owner/" + UUID.randomUUID()).path("stores")).isEmpty();
        assertThat(internal("/internal/stores/" + UUID.randomUUID()).at("/error/code").asText())
                .isEqualTo("STORE_NOT_FOUND");

        assertThat(get(byId).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(getAs(SILK_OWNER, byId).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private JsonNode internal(String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(ServiceTokens.HEADER,
                new ServiceTokens("catalog-service", SERVICE_TOKEN_SECRET, Clock.systemUTC()).mint("store-service"));
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class).getBody();
    }

    private static void collectNames(JsonNode node, List<String> names) {
        node.fieldNames().forEachRemaining(names::add);
        node.forEach(child -> collectNames(child, names));
    }
}
