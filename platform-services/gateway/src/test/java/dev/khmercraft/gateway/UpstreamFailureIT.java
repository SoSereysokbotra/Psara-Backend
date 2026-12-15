package dev.khmercraft.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.TestPropertySource;

/** An upstream that fails is an error in the documented envelope, never a 200 (BUG-018, BUG-019). */
@TestPropertySource(properties = {
    "khmercraft.gateway.reference-uri=http://127.0.0.1:1",
    "khmercraft.gateway.jwt.enabled=true",
    "khmercraft.gateway.jwt.jwk-set-uri=http://127.0.0.1:1/unused",
    "khmercraft.gateway.jwt.issuer=test",
    "khmercraft.gateway.jwt.audience=test"
})
class UpstreamFailureIT extends GatewayTestSupport {

    @TestConfiguration
    static class StubDecoder {

        @Bean
        @Primary
        ReactiveJwtDecoder stubJwtDecoder() {
            return JwtPrecheckFilterTest::decode;
        }
    }

    @Test
    void aDroppedUpstreamCallIsNotReportedAsSuccess() {
        int before = DROPPED_CALLS.get();

        clientFrom("127.0.0.1").post()
                .uri(DROPPED_PATH)
                .header("Authorization", "Bearer valid")
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().contentType(MediaType.APPLICATION_JSON)
                .expectBody().json("""
                        {"error":{"code":"UPSTREAM_UNAVAILABLE","message":"Service is temporarily unavailable"}}
                        """, true);

        assertThat(DROPPED_CALLS.get() - before).isOne();
    }

    @Test
    void anUpstreamThatIsNotRunningAnswersTheSameWay() {
        clientFrom("127.0.0.1").get()
                .uri("/reference/ping")
                .header(HttpHeaders.ORIGIN, "http://localhost:4200")
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:4200")
                .expectBody().jsonPath("$.error.code").isEqualTo("UPSTREAM_UNAVAILABLE");
    }

    @Test
    void versionedPathsGetAProblemDocument() {
        clientFrom("127.0.0.1").get()
                .uri("/api/v1" + DROPPED_PATH)
                .exchange()
                .expectStatus().isEqualTo(503)
                .expectHeader().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.code").isEqualTo("UPSTREAM_UNAVAILABLE")
                .jsonPath("$.instance").isEqualTo("/api/v1" + DROPPED_PATH);
    }
}
