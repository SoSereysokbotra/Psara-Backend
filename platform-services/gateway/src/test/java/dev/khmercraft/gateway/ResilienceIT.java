package dev.khmercraft.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;
import reactor.core.publisher.Flux;

/**
 * P13-T5 (spec §10.9, Q-129): only idempotent reads are retried, a breaker per route opens after repeated calls the
 * gateway got no answer to and then fails fast without touching that service, other routes keep working, slow
 * answers are not cut, and a refusal by the gateway itself never counts against a service. Each test uses its own
 * route so the breakers do not share state; the breaker opens after 3 calls here (10 by default).
 */
@TestPropertySource(properties = {
    "khmercraft.gateway.routes.catalog-service.enabled=true",
    "khmercraft.gateway.routes.cart-service.enabled=true",
    "khmercraft.gateway.routes.order-service.enabled=true",
    "khmercraft.gateway.routes.review-service.enabled=true",
    "khmercraft.gateway.routes.support-service.enabled=true",
    "khmercraft.gateway.max-body-size=1KB",
    "resilience4j.circuitbreaker.configs.default.sliding-window-size=3",
    "resilience4j.circuitbreaker.configs.default.minimum-number-of-calls=3",
    "resilience4j.circuitbreaker.configs.default.wait-duration-in-open-state=1h"
})
class ResilienceIT extends GatewayTestSupport {

    private static final String ORIGIN = "http://localhost:3000";

    @Test
    void aReadThatGetsNoAnswerIsTriedThreeTimes() {
        int before = DROPPED_CALLS.get();

        client().get().uri("/api/v1/categories?" + DROP_QUERY).exchange()
                .expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.code").isEqualTo("UPSTREAM_UNAVAILABLE");

        assertThat(DROPPED_CALLS.get() - before).isEqualTo(3);
    }

    @Test
    void aWriteIsNeverRetried() {
        int before = DROPPED_CALLS.get();

        client().post().uri("/api/v1/cart/items?" + DROP_QUERY).header("Origin", ORIGIN).exchange()
                .expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.code").isEqualTo("UPSTREAM_UNAVAILABLE");

        assertThat(DROPPED_CALLS.get() - before).isOne();
    }

    @Test
    void anOpenBreakerFailsFastWithoutCallingTheService() {
        int before = DROPPED_CALLS.get();
        for (int i = 0; i < 3; i++) {
            client().post().uri("/api/orders?" + DROP_QUERY).header("Origin", ORIGIN).exchange()
                    .expectStatus().isEqualTo(503);
        }
        assertThat(DROPPED_CALLS.get() - before).isEqualTo(3);

        client().get().uri("/api/orders").exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectBody().json("""
                        {"error":{"code":"UPSTREAM_UNAVAILABLE","message":"Service is temporarily unavailable"}}
                        """, JsonCompareMode.STRICT);
        client().get().uri("/api/v1/orders").exchange()
                .expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.code").isEqualTo("UPSTREAM_UNAVAILABLE");
        assertThat(DROPPED_CALLS.get() - before).isEqualTo(3);

        expectUpstream("support", "/api/support-cases");
    }

    @Test
    void aSlowAnswerIsNotCut() {
        client().get().uri("/api/v1/products/0199/reviews?" + SLOW_QUERY).exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("review /api/v1/products/0199/reviews?" + SLOW_QUERY + " slow");
    }

    @Test
    void bodiesTheGatewayRefusesDoNotOpenTheBreaker() {
        for (int i = 0; i < 4; i++) {
            client().post().uri("/api/v1/cart")
                    .header("Origin", ORIGIN)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(BodyInserters.fromDataBuffers(Flux.range(0, 3)
                            .map(chunk -> (DataBuffer) DefaultDataBufferFactory.sharedInstance.wrap(new byte[512]))))
                    .exchange()
                    .expectStatus().isEqualTo(413);
        }

        expectUpstream("cart", "/api/v1/cart");
    }

    private WebTestClient client() {
        return clientFrom("127.0.0.1");
    }
}
