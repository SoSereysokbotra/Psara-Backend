package dev.khmercraft.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.gateway.config.RouteTable;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.TestPropertySource;

/**
 * P13-T1, T2, T3 (spec §20.15): with every switch on, each public path in every service's contract reaches that
 * service with its path unchanged, the families several services share split by exact path, and nothing else leaves
 * the legacy upstream.
 */
@TestPropertySource(properties = {
    "khmercraft.gateway.routes.admin-service.enabled=true",
    "khmercraft.gateway.routes.analytics-service.enabled=true",
    "khmercraft.gateway.routes.auth-service.enabled=true",
    "khmercraft.gateway.routes.cart-service.enabled=true",
    "khmercraft.gateway.routes.catalog-service.enabled=true",
    "khmercraft.gateway.routes.media-service.enabled=true",
    "khmercraft.gateway.routes.notification-service.enabled=true",
    "khmercraft.gateway.routes.order-service.enabled=true",
    "khmercraft.gateway.routes.payment-service.enabled=true",
    "khmercraft.gateway.routes.payout-service.enabled=true",
    "khmercraft.gateway.routes.pos-service.enabled=true",
    "khmercraft.gateway.routes.promotion-service.enabled=true",
    "khmercraft.gateway.routes.review-service.enabled=true",
    "khmercraft.gateway.routes.share-service.enabled=true",
    "khmercraft.gateway.routes.store-service.enabled=true",
    "khmercraft.gateway.routes.support-service.enabled=true"
})
class RouteMapIT extends GatewayTestSupport {

    static Stream<Arguments> everyContractPath() {
        return RouteTable.load().pathsByService().entrySet().stream()
                .flatMap(entry -> entry.getValue().stream().map(path -> Arguments.of(
                        entry.getKey().replaceFirst("-service$", ""), path.replaceAll("\\{[^/}]+}", "0199"))));
    }

    @ParameterizedTest(name = "{1} -> {0}")
    @MethodSource("everyContractPath")
    void everyContractPathReachesItsOwner(String service, String path) {
        expectUpstream(service, path);
    }

    @ParameterizedTest(name = "{1} -> {0}")
    @CsvSource({
        "store,        /api/sellers/my-stores/0199",
        "store,        /api/sellers/my-stores/0199/profile",
        "order,        /api/sellers/my-stores/0199/orders",
        "order,        /api/v1/sellers/my-stores/0199/customers/0200",
        "pos,          /api/sellers/my-stores/0199/pos/shift/open",
        "pos,          /api/v1/sellers/my-stores/0199/pos/khqr/check/T-1",
        "review,       /api/sellers/my-stores/0199/reviews",
        "review,       /api/v1/sellers/my-stores/0199/reviews/0200/reply",
        "promotion,    /api/sellers/my-stores/0199/promotions",
        "analytics,    /api/sellers/my-stores/0199/analytics",
        "notification, /api/sellers/my-stores/0199/notifications",
        "support,      /api/sellers/my-stores/0199/support-cases",
        "catalog,      /api/products/handwoven-silk-krama",
        "catalog,      /api/products/mine",
        "catalog,      /api/products/0199/stock",
        "review,       /api/products/0199/reviews",
        "review,       /api/v1/products/0199/reviews",
        "admin,        /api/admin/overview",
        "admin,        /api/admin/settings",
        "auth,         /api/admin/users",
        "catalog,      /api/admin/products",
        "order,        /api/admin/orders",
        "payment,      /api/admin/subscription-payments",
        "analytics,    /api/admin/reports/0199/download",
        "support,      /api/admin/support-cases/0199/reply"
    })
    void sharedFamiliesSplitByExactPath(String service, String path) {
        expectUpstream(service, path);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/.well-known/jwks.json",
        "/api/sellers/my-stores/0199/unknown",
        "/api/admin/unknown",
        "/api/products/0199/reviews/0200",
        "/api/v2/products",
        "/"
    })
    void pathsNoContractDeclaresStayOnLegacy(String path) {
        expectUpstream("legacy", path);
    }

    @Test
    void queryStringsAndMethodsPassThroughUnchanged() {
        expectUpstream("catalog", "/api/v1/products?page=2&limit=12&search=silk");
        clientFrom("127.0.0.1").post().uri("/api/v1/sellers/my-stores/0199/orders")
                .header("Origin", "http://localhost:3000")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).startsWith("order /api/v1/sellers/my-stores/0199/orders "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/internal/users/0199", "/internal/orders/0199", "/internal/media/from-data-uri"})
    void internalPathsStayClosedWithEverySwitchOn(String path) {
        clientFrom("127.0.0.1").get().uri(path).exchange().expectStatus().isNotFound();
    }
}
