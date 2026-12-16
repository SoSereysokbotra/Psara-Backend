package dev.khmercraft.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** STORE-1, STORE-2 and the read half of STORE-4. */
class StoreReadIT extends StoreIntegrationTest {

    @Test
    void store1DirectoryListsEveryCompletedStoreNewestFirstAndVerificationIsOnlyABadge() {
        silkStore();
        clayStore();
        jdbc.update("INSERT INTO stores (id, user_id, store_name, slug) "
                + "VALUES (gen_random_uuid(), gen_random_uuid(), 'Half done', 'half-done')");

        JsonNode answer = get("/api/sellers/stores").getBody();

        assertThat(answer.path("stores").findValuesAsText("slug"))
                .containsExactly("kampot-pottery", "angkor-silk-studio");
        assertThat(answer.path("stores").findValues("isVerified")).extracting(JsonNode::asBoolean)
                .containsExactly(false, true);
        assertThat(answer.path("pagination").toString())
                .isEqualTo("{\"total\":2,\"page\":1,\"limit\":20,\"totalPages\":1}");
    }

    @Test
    void directoryPagesDoNotOverlapAndAPagePastTheEndIsEmpty() {
        for (int i = 1; i <= 5; i++) {
            jdbc.update("INSERT INTO stores (id, user_id, store_name, slug, onboarding_status, created_at) VALUES "
                    + "(gen_random_uuid(), gen_random_uuid(), 'Store', ?, 'COMPLETED', '2026-11-01T08:00:00Z')", "s" + i);
        }
        List<String> seen = new java.util.ArrayList<>();
        for (int page = 1; page <= 3; page++) {
            JsonNode answer = get("/api/sellers/stores?limit=2&page=" + page).getBody();
            seen.addAll(answer.path("stores").findValuesAsText("slug"));
            assertThat(answer.at("/pagination/totalPages").asInt()).isEqualTo(3);
        }
        assertThat(seen).containsExactlyInAnyOrder("s1", "s2", "s3", "s4", "s5");
        assertThat(get("/api/sellers/stores?limit=2&page=4").getBody().path("stores")).isEmpty();
    }

    @Test
    void anEmptyDirectoryHasOnePage() {
        assertThat(get("/api/sellers/stores").getBody().at("/pagination/totalPages").asInt()).isEqualTo(1);
    }

    @Test
    void sixtyStoresAPageIsTheMost() {
        assertThat(get("/api/sellers/stores?limit=60").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @ParameterizedTest
    @ValueSource(strings = {"limit=61", "limit=0", "page=0", "page=x"})
    void paginationOutsideTheLimitsIsRefused(String query) {
        ResponseEntity<JsonNode> refused = get("/api/sellers/stores?" + query);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(code(refused)).isEqualTo("VALIDATION_ERROR");
        assertThat(refused.getBody().at("/error/details").has(query.substring(0, query.indexOf('=')))).isTrue();
    }

    @Test
    void aStoreIsFoundByIdAndBySlug() {
        silkStore();
        JsonNode bySlug = get("/api/sellers/stores/angkor-silk-studio").getBody();
        assertThat(bySlug.path("id").asText()).isEqualTo(SILK_STORE.toString());
        assertThat(get("/api/sellers/stores/" + SILK_STORE).getBody()).isEqualTo(bySlug);
    }

    @Test
    void anUnknownOrUnfinishedStoreIsNotFound() {
        clayStore();
        jdbc.update("UPDATE stores SET onboarding_status = 'PENDING'");
        for (String store : List.of("no-such-store", UUID.randomUUID().toString(), "kampot-pottery")) {
            ResponseEntity<JsonNode> missing = get("/api/sellers/stores/" + store);
            assertThat(missing.getStatusCode()).as(store).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(code(missing)).isEqualTo("STORE_NOT_FOUND");
        }
    }

    @Test
    void thePhoneNumberIsPublicOnlyWhenTheSellerShowsIt() {
        clayStore();
        assertThat(get("/api/sellers/stores/kampot-pottery").getBody().path("phoneNumber").isNull()).isTrue();
        jdbc.update("UPDATE stores SET show_contact = TRUE");
        assertThat(get("/api/sellers/stores/kampot-pottery").getBody().path("phoneNumber").asText())
                .isEqualTo("+85598765432");
    }

    /** BR-31: the stored plan is what was bought, and the badge follows the expiry date. */
    @Test
    void aLapsedPlanLosesTheBadgeWithoutAnyWrite() {
        silkStore();
        assertThat(get("/api/sellers/stores/angkor-silk-studio").getBody().path("isPaidPlan").asBoolean()).isTrue();
        jdbc.update("UPDATE stores SET plan_expires_at = now() - INTERVAL '1 second'");
        JsonNode lapsed = get("/api/sellers/stores/angkor-silk-studio").getBody();
        assertThat(lapsed.path("isPaidPlan").asBoolean()).isFalse();
        assertThat(lapsed.path("subscriptionPlan").asText()).isEqualTo("PREMIUM");
    }

    @Test
    void theOwnerSeesTheirStoresAndAUserWithoutOneSeesAnEmptyList() {
        silkStore();
        clayStore();
        assertThat(getAs(SILK_OWNER, "/api/sellers/my-stores").getBody().findValuesAsText("slug"))
                .containsExactly("angkor-silk-studio");
        assertThat(getAs(STRANGER, "/api/sellers/my-stores").getBody()).isEmpty();
    }

    /** BR-56: there is no difference between a store of someone else and no store. */
    @Test
    void store4AnotherSellersStoreIsNotFound() {
        silkStore();
        for (String path : List.of("/api/sellers/my-stores/", "/api/store-categories/my-stores/")) {
            assertThat(getAs(SILK_OWNER, path + SILK_STORE).getStatusCode()).isEqualTo(HttpStatus.OK);
            ResponseEntity<JsonNode> foreign = getAs(CLAY_OWNER, path + SILK_STORE);
            ResponseEntity<JsonNode> missing = getAs(CLAY_OWNER, path + UUID.randomUUID());
            assertThat(foreign.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(code(foreign)).isEqualTo("STORE_NOT_FOUND");
            assertThat(foreign.getBody()).isEqualTo(missing.getBody());
            assertThat(getAs(CLAY_OWNER, path + "not-an-id").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void theOwnerViewsNeedACaller() {
        for (String path : List.of("/api/sellers/my-stores", "/api/sellers/my-stores/" + SILK_STORE,
                "/api/store-categories/my-stores/" + SILK_STORE, "/api/v1/sellers/my-stores")) {
            assertThat(get(path).getStatusCode()).as(path).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }
}
