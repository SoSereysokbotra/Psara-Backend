package dev.khmercraft.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.gateway.config.GatewayJwtProperties;
import dev.khmercraft.gateway.filter.JwtPrecheckFilter;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

/** The pre-check decides only who the caller is; it never runs the chain again after an upstream failure (BUG-018). */
class JwtPrecheckFilterTest {

    private static final String USER_ID = "01937b3c-7d2e-7c3a-9a1f-2b4c6d8e0f12";

    private final List<HttpHeaders> upstreamCalls = new ArrayList<>();

    @Test
    void aFailedUpstreamCallIsNotRepeated() {
        IllegalStateException upstreamFailure = new IllegalStateException("connection reset");

        StepVerifier.create(filter("valid", Mono.error(upstreamFailure)))
                .expectErrorMatches(error -> error == upstreamFailure)
                .verify();

        assertThat(upstreamCalls).hasSize(1);
    }

    @Test
    void aValidTokenAddsTheTrustedHeaders() {
        StepVerifier.create(filter("valid", Mono.empty())).verifyComplete();

        assertThat(upstreamCalls).singleElement().satisfies(headers -> {
            assertThat(headers.getFirst("X-User-Id")).isEqualTo(USER_ID);
            assertThat(headers.getFirst("X-User-Role")).isEqualTo("BUYER");
            assertThat(headers.getFirst("X-Token-Version")).isEqualTo("3");
        });
    }

    @Test
    void anInvalidTokenIsForwardedOnceAsAnonymous() {
        StepVerifier.create(filter("forged", Mono.empty())).verifyComplete();

        assertThat(upstreamCalls).singleElement()
                .satisfies(headers -> assertThat(headers.containsKey("X-User-Id")).isFalse());
    }

    private Mono<Void> filter(String token, Mono<Void> upstreamResult) {
        GatewayJwtProperties properties = new GatewayJwtProperties();
        properties.setEnabled(true);
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("decoder", (ReactiveJwtDecoder) JwtPrecheckFilterTest::decode);
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/orders").header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
        return new JwtPrecheckFilter(properties, beans.getBeanProvider(ReactiveJwtDecoder.class))
                .filter(exchange, forwarded -> Mono.defer(() -> {
                    upstreamCalls.add(forwarded.getRequest().getHeaders());
                    return upstreamResult;
                }));
    }

    static Mono<Jwt> decode(String token) {
        return "valid".equals(token)
                ? Mono.just(Jwt.withTokenValue(token)
                        .header("alg", "RS256").subject(USER_ID).claim("role", "BUYER").claim("ver", 3L).build())
                : Mono.error(new BadJwtException("invalid"));
    }
}
