package dev.khmercraft.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * BUG-017: services behind the gateway rate-limit by client address, so the gateway must name the
 * real caller, and a caller must not be able to choose its own address. Default: no proxy trusted.
 */
@TestPropertySource(properties = {
    "khmercraft.gateway.global-rate-limit=2",
    "khmercraft.gateway.global-rate-window=10m"
})
class ClientAddressIT extends GatewayTestSupport {

    @Test
    void upstreamReceivesTheAddressOfEachCaller() {
        assertThat(forwardedFor(clientFrom("127.0.0.1"), null)).isEqualTo("[127.0.0.1]");
        assertThat(forwardedFor(clientFrom("127.0.0.2"), null)).isEqualTo("[127.0.0.2]");
    }

    @Test
    void aClientSuppliedAddressIsReplaced() {
        assertThat(forwardedFor(clientFrom("127.0.0.2"), "203.0.113.9")).isEqualTo("[127.0.0.2]");
    }

    @Test
    void changingTheHeaderDoesNotBuyAnotherGlobalBudget() {
        WebTestClient client = clientFrom("127.0.0.3");
        forwardedFor(client, "203.0.113.1");
        forwardedFor(client, "203.0.113.2");

        client.get().uri("/probe").header("X-Forwarded-For", "203.0.113.3").exchange().expectStatus().isEqualTo(429);
    }

    static String forwardedFor(WebTestClient client, String suppliedHeader) {
        String body = client.get()
                .uri("/probe")
                .headers(headers -> {
                    if (suppliedHeader != null) {
                        headers.add("X-Forwarded-For", suppliedHeader);
                    }
                })
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        assertThat(body).startsWith("legacy /probe ");
        return body.substring("legacy /probe ".length());
    }
}
