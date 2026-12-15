package dev.khmercraft.gateway;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The default: identity traffic stays on the legacy upstream until the switch is turned on (ISS-016). */
class AuthRouteDisabledIT extends GatewayTestSupport {

    @ParameterizedTest
    @ValueSource(strings = {"/auth/login", "/api/auth/me", "/api/v1/auth/refresh", "/api/addresses", "/api/admin/users"})
    void authPathsGoToTheLegacyUpstream(String path) {
        expectUpstream("legacy", path);
    }
}
