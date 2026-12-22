package dev.khmercraft.gateway;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.TestPropertySource;

/**
 * ISS-016, spec §20.15: with the switch on, every path auth-service owns reaches it, unchanged;
 * everything else stays on the legacy upstream.
 */
@TestPropertySource(properties = "khmercraft.gateway.routes.auth-service.enabled=true")
class AuthRouteIT extends GatewayTestSupport {

    @ParameterizedTest
    @ValueSource(strings = {
        "/auth/login",
        "/auth/google/callback?code=c&state=s",
        "/api/auth/me",
        "/api/v1/auth/refresh",
        "/api/addresses",
        "/api/addresses/0199/default",
        "/api/v1/addresses",
        "/api/wishlist",
        "/api/wishlist/merge",
        "/api/v1/wishlist",
        "/api/v1/users/me/wishlist",
        "/api/admin/users?page=1",
        "/api/admin/users/0199/status",
        "/api/v1/admin/users"
    })
    void authServicePathsReachItWithTheirPathUnchanged(String path) {
        expectUpstream("auth", path);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/products?search=silk",
        "/api/admin/products",
        "/api/admin/usersettings",
        "/authors",
        "/api/authors",
        "/api/v1/users/me/orders",
        "/.well-known/jwks.json"
    })
    void everythingElseStaysOnTheLegacyUpstream(String path) {
        expectUpstream("legacy", path);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/internal/users/0199", "/internal/users/batch"})
    void internalAuthPathsStayClosed(String path) {
        clientFrom("127.0.0.1").get().uri(path).exchange().expectStatus().isNotFound();
    }
}
