package dev.khmercraft.gateway;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.TestPropertySource;

/**
 * P13-T11 (C-11, Q-130): with the headers on, a legacy path whose {@code /api/v1} twin exists answers with
 * {@code Deprecation} and {@code Sunset}, whichever upstream serves it; {@code /api/v1} paths, legacy paths with no
 * twin and paths no contract declares do not.
 */
@TestPropertySource(properties = {
    "khmercraft.gateway.deprecation.enabled=true",
    "khmercraft.gateway.deprecation.deprecated-at=2027-01-01T00:00:00Z",
    "khmercraft.gateway.deprecation.sunset=2027-07-01T00:00:00Z",
    "khmercraft.gateway.routes.catalog-service.enabled=true"
})
class LegacyDeprecationIT extends GatewayTestSupport {

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/products?search=silk",
        "/api/products/handwoven-silk-krama",
        "/api/sellers/my-stores/0199/orders",
        "/api/admin/users",
        "/api/payments/0199",
        "/api/media/0199",
        "/auth/login",
        "/api/auth/me"
    })
    void legacyPathsWithAV1TwinAreMarked(String path) {
        clientFrom("127.0.0.1").get().uri(path).exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Deprecation", "@1798761600")
                .expectHeader().valueEquals("Sunset", "Thu, 01 Jul 2027 00:00:00 GMT");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/v1/products",
        "/api/v1/auth/me",
        "/api/v1/payments/0199",
        "/api/v1/media/0199",
        "/api/unknown",
        "/"
    })
    void otherPathsAreNotMarked(String path) {
        clientFrom("127.0.0.1").get().uri(path).exchange()
                .expectStatus().isOk()
                .expectHeader().doesNotExist("Deprecation")
                .expectHeader().doesNotExist("Sunset");
    }

    @Test
    void errorsOnALegacyPathAreMarkedToo() {
        clientFrom("127.0.0.1").get().uri("/api/products/0199?" + DROP_QUERY).exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().exists("Deprecation");
    }
}
