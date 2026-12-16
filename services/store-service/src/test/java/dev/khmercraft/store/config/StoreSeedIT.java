package dev.khmercraft.store.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.khmercraft.store.StoreIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

class StoreSeedIT extends StoreIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void theSeedIsForTheDevProfileOnly() {
        assertThat(context.getBeanNamesForType(StoreSeed.class)).isEmpty();
    }

    @Test
    void seedingTwiceLeavesTheTwoStoresOfTheSpecification() {
        new StoreSeed(jdbc).run();
        new StoreSeed(jdbc).run();

        JsonNode stores = get("/api/sellers/stores").getBody().path("stores");
        assertThat(stores).hasSize(2);
        JsonNode silk = get("/api/sellers/stores/angkor-silk-studio").getBody();
        assertThat(silk.path("id").asText()).isEqualTo(SILK_STORE.toString());
        assertThat(silk.path("subscriptionPlan").asText()).isEqualTo("PREMIUM");
        assertThat(silk.path("isPaidPlan").asBoolean()).isTrue();
        assertThat(silk.path("theme").asText()).isEqualTo("FOREST");
        JsonNode clay = get("/api/sellers/stores/kampot-pottery").getBody();
        assertThat(clay.path("theme").asText()).isEqualTo("CLAY");
        assertThat(clay.path("isVerified").asBoolean()).isTrue();
        assertThat(clay.path("isPaidPlan").asBoolean()).isFalse();
    }
}
