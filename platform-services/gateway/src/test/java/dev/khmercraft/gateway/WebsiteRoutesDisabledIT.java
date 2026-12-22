package dev.khmercraft.gateway;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ISS-019: by default all three switches are off and catalog, store and cart paths stay on legacy.
 */
class WebsiteRoutesDisabledIT extends GatewayTestSupport {

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/products",
        "/api/v1/products",
        "/api/categories",
        "/api/v1/categories",
        "/api/sellers",
        "/api/v1/sellers/stores",
        "/api/v1/store-categories/stores/angkor-silk",
        "/api/v1/store-collections/stores/angkor-silk",
        "/api/cart",
        "/api/v1/cart"
    })
    void newRoutesDefaultOffAndStayOnLegacy(String path) {
        expectUpstream("legacy", path);
    }

    @Test
    void aggregatedDocsAreOffByDefault() {
        expectUpstream("legacy", "/v3/api-docs/auth-service");
        expectUpstream("legacy", "/v3/api-docs/swagger-config");
    }

    @Test
    void legacyPathsCarryNoDeprecationHeadersByDefault() {
        clientFrom("127.0.0.1").get().uri("/api/products").exchange()
                .expectStatus().isOk()
                .expectHeader().doesNotExist("Deprecation")
                .expectHeader().doesNotExist("Sunset");
    }
}
