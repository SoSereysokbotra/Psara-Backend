package dev.khmercraft.gateway;

import static dev.khmercraft.gateway.ClientAddressIT.forwardedFor;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/** {@code TRUST_PROXY=true}: one reverse proxy sits in front of the gateway (BUG-017). */
@TestPropertySource(properties = {
    "khmercraft.gateway.trust-proxy=true",
    "khmercraft.gateway.global-rate-limit=2",
    "khmercraft.gateway.global-rate-window=10m"
})
class TrustedProxyClientAddressIT extends GatewayTestSupport {

    private static final String PROXY = "127.0.0.1";

    @Test
    void onlyTheEntryAddedByTheProxyIsUsed() {
        // A proxy appends the caller it saw; anything before that was sent by the caller.
        assertThat(forwardedFor(clientFrom(PROXY), "203.0.113.66, 198.51.100.7")).isEqualTo("[198.51.100.7]");
    }

    @Test
    void callersBehindTheProxyHaveSeparateGlobalBudgets() {
        WebTestClient proxy = clientFrom(PROXY);
        forwardedFor(proxy, "198.51.100.7");
        forwardedFor(proxy, "198.51.100.7");

        proxy.get().uri("/probe").header("X-Forwarded-For", "198.51.100.7").exchange().expectStatus().isEqualTo(429);
        assertThat(forwardedFor(proxy, "198.51.100.8")).isEqualTo("[198.51.100.8]");
    }

    @Test
    void aMissingOrUnusableHeaderFallsBackToTheConnection() {
        assertThat(forwardedFor(clientFrom(PROXY), null)).isEqualTo("[" + PROXY + "]");
        assertThat(forwardedFor(clientFrom(PROXY), "not-an-address.example")).isEqualTo("[" + PROXY + "]");
    }
}
