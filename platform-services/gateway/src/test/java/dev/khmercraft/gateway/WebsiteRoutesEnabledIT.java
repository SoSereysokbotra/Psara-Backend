package dev.khmercraft.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.TestPropertySource;

/**
 * ISS-019, P13-T1: with the catalog, store and cart switches on, their paths reach the new services unchanged, reads
 * and writes alike (Q-127), while sub-paths owned by services still switched off stay on legacy.
 */
@TestPropertySource(properties = {
    "khmercraft.gateway.routes.catalog-service.enabled=true",
    "khmercraft.gateway.routes.store-service.enabled=true",
    "khmercraft.gateway.routes.cart-service.enabled=true"
})
class WebsiteRoutesEnabledIT extends GatewayTestSupport {

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/products?search=silk",
        "/api/products/handwoven-silk-krama",
        "/api/products/handwoven-silk-krama/image",
        "/api/categories",
        "/api/v1/products?page=1&limit=12",
        "/api/v1/products/handwoven-silk-krama",
        "/api/v1/products/handwoven-silk-krama/image",
        "/api/v1/categories"
    })
    void catalogReadPathsReachCatalogService(String path) {
        expectUpstream("catalog", path);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/sellers",
        "/api/v1/sellers",
        "/api/sellers/stores",
        "/api/sellers/stores/angkor-silk",
        "/api/v1/sellers/stores",
        "/api/v1/sellers/stores/angkor-silk",
        "/api/sellers/my-stores",
        "/api/sellers/my-stores/0199",
        "/api/v1/sellers/my-stores",
        "/api/v1/sellers/my-stores/0199",
        "/api/store-categories/stores/angkor-silk",
        "/api/v1/store-categories/stores/angkor-silk",
        "/api/store-categories/my-stores/0199",
        "/api/v1/store-categories/my-stores/0199",
        "/api/store-collections/stores/angkor-silk",
        "/api/store-collections/stores/angkor-silk/featured",
        "/api/v1/store-collections/stores/angkor-silk",
        "/api/v1/store-collections/stores/angkor-silk/featured"
    })
    void storeReadPathsReachStoreService(String path) {
        expectUpstream("store", path);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/cart",
        "/api/v1/cart"
    })
    void cartGetPathsReachCartService(String path) {
        expectUpstream("cart", path);
    }

    @Test
    void cartMutationsReachCartService() {
        clientFrom("127.0.0.1").post().uri("/api/v1/cart/items")
                .header("Origin", "http://localhost:3000")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).startsWith("cart /api/v1/cart/items "));

        clientFrom("127.0.0.1").patch().uri("/api/v1/cart/items/0199")
                .header("Origin", "http://localhost:3000")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).startsWith("cart /api/v1/cart/items/0199 "));

        clientFrom("127.0.0.1").delete().uri("/api/v1/cart/items/0199")
                .header("Origin", "http://localhost:3000")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).startsWith("cart /api/v1/cart/items/0199 "));

        clientFrom("127.0.0.1").delete().uri("/api/v1/cart/clear")
                .header("Origin", "http://localhost:3000")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).startsWith("cart /api/v1/cart/clear "));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/products/0199/reviews",
        "/api/v1/products/0199/reviews",
        "/api/sellers/my-stores/0199/orders",
        "/api/sellers/my-stores/0199/reviews"
    })
    void unmigratedSubPathsStayOnLegacy(String path) {
        expectUpstream("legacy", path);
    }

    @Test
    void catalogAndStoreWritesMoveWithTheirReads() {
        clientFrom("127.0.0.1").post().uri("/api/products")
                .header("Origin", "http://localhost:3000")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).startsWith("catalog /api/products "));

        clientFrom("127.0.0.1").post().uri("/api/sellers/my-stores")
                .header("Origin", "http://localhost:3000")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).startsWith("store /api/sellers/my-stores "));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/internal/products/batch",
        "/internal/stores/0199",
        "/internal/carts/0199"
    })
    void internalPathsStayClosed(String path) {
        clientFrom("127.0.0.1").get().uri(path).exchange().expectStatus().isNotFound();
    }
}
