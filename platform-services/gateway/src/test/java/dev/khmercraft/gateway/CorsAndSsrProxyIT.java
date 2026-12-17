package dev.khmercraft.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {
    "khmercraft.gateway.global-rate-limit=2",
    "khmercraft.gateway.ssr.enabled=true",
    "khmercraft.gateway.ssr.trusted-ips=127.0.0.1",
    "khmercraft.gateway.ssr.secret=test-ssr-secret"
})
class CorsAndSsrProxyIT extends GatewayTestSupport {

    @Test
    void corsAllowsAngularAndNextJsDefaultsAndRejectsUnknownOrigin() {
        clientFrom("127.0.0.1").get().uri("/api/products")
                .header("Origin", "http://localhost:3000")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:3000")
                .expectHeader().valueEquals("Access-Control-Allow-Credentials", "true");

        clientFrom("127.0.0.1").get().uri("/api/products")
                .header("Origin", "http://localhost:4200")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:4200");

        clientFrom("127.0.0.1").get().uri("/api/products")
                .header("Origin", "http://evil.example")
                .exchange()
                .expectHeader().doesNotExist("Access-Control-Allow-Origin");
    }

    @Test
    void trustedSsrServerGetsPerVisitorRateLimitAndForwardsVisitorIp() {
        for (int i = 0; i < 2; i++) {
            clientFrom("127.0.0.1").get().uri("/api/products")
                    .header("X-Psara-Proxy-Secret", "test-ssr-secret")
                    .header("X-Psara-Client-IP", "203.0.113.10")
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody(String.class)
                    .value(body -> assertThat(body).isEqualTo("legacy /api/products [203.0.113.10]"));
        }

        // Third request for visitor 203.0.113.10 hits the 2-request limit...
        clientFrom("127.0.0.1").get().uri("/api/products")
                .header("X-Psara-Proxy-Secret", "test-ssr-secret")
                .header("X-Psara-Client-IP", "203.0.113.10")
                .exchange()
                .expectStatus().isEqualTo(429);

        // ...while a second visitor through the same Next.js SSR server has an independent budget.
        clientFrom("127.0.0.1").get().uri("/api/products")
                .header("X-Psara-Proxy-Secret", "test-ssr-secret")
                .header("X-Psara-Client-IP", "203.0.113.11")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).isEqualTo("legacy /api/products [203.0.113.11]"));
    }

    @Test
    void forgedSsrHeadersFromWrongSecretOrUntrustedPeerAreIgnored() {
        clientFrom("127.0.0.1").get().uri("/api/products")
                .header("X-Psara-Proxy-Secret", "wrong-secret")
                .header("X-Psara-Client-IP", "203.0.113.99")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).isEqualTo("legacy /api/products [127.0.0.1]"));

        clientFrom("127.0.0.2").get().uri("/api/products")
                .header("X-Psara-Proxy-Secret", "test-ssr-secret")
                .header("X-Psara-Client-IP", "203.0.113.99")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).isEqualTo("legacy /api/products [127.0.0.2]"));
    }
}
