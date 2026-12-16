package dev.khmercraft.cart;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.cart.service.CatalogClient;
import dev.khmercraft.cart.service.CatalogClient.CatalogProduct;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CatalogClientContractIT extends CartIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private CatalogClient catalog;

    @BeforeEach
    void reset() {
        clearCarts();
    }

    @Test
    void batchEnrichmentMatchesTheCatalogServiceFixtureIncludingNonActiveProducts() throws Exception {
        JsonNode responseFixture = contract("internal/products-batch-response.json");
        JsonNode fixture = responseFixture.path("products");
        catalogResponseBody = responseFixture.toString();
        List<UUID> ids = new ArrayList<>();
        List<CatalogProduct> expected = new ArrayList<>();
        for (JsonNode product : fixture) {
            CatalogProduct entry = JSON.treeToValue(product, CatalogProduct.class);
            expected.add(entry);
            ids.add(entry.id());
        }

        List<CatalogProduct> received = catalog.enrich(ids).products();

        assertThat(received).containsExactlyElementsOf(expected);
        assertThat(received.get(1).status()).isEqualTo("DRAFT");
        assertThat(BATCH_SIZES).containsExactly(2);
    }
}
