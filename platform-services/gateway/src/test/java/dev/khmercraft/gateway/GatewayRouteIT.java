package dev.khmercraft.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "khmercraft.gateway.global-rate-limit=2",
            "khmercraft.gateway.global-rate-window=10m",
            "khmercraft.gateway.fallback-rate-limit=2",
            "khmercraft.gateway.fallback-rate-window=10m",
            "khmercraft.gateway.allowed-origins=http://localhost:4200",
            "management.health.redis.enabled=false"
        })
class GatewayRouteIT {

    private static final String REDIS_PASSWORD = "gateway-test-password";
    private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
            .withExposedPorts(6379)
            .withCommand("redis-server", "--requirepass", REDIS_PASSWORD);
    private static final AtomicInteger LEGACY_REQUESTS = new AtomicInteger();
    private static final DisposableServer LEGACY = HttpServer.create()
            .host("127.0.0.1")
            .port(0)
            .handle((request, response) -> {
                LEGACY_REQUESTS.incrementAndGet();
                String correlation = request.requestHeaders().get("X-Correlation-ID");
                String userId = request.requestHeaders().get("X-User-Id");
                String traceparent = request.requestHeaders().get("traceparent");
                String body = request.uri() + "|" + correlation + "|" + (userId == null ? "<missing>" : userId)
                        + "|" + (traceparent == null ? "<missing>" : traceparent);
                return response.sendString(reactor.core.publisher.Mono.just(body));
            })
            .bindNow();

    static {
        REDIS.start();
    }

    @Autowired
    WebTestClient webTestClient;

    @Autowired
    ReactiveRedisConnectionFactory redisConnectionFactory;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> REDIS_PASSWORD);
        registry.add("khmercraft.gateway.legacy.uri", () -> "http://127.0.0.1:" + LEGACY.port());
        registry.add("khmercraft.gateway.reference-uri", () -> "http://127.0.0.1:" + LEGACY.port());
    }

    @BeforeEach
    void clearRedisCounters() {
        redisConnectionFactory.getReactiveConnection().serverCommands().flushDb().block();
    }

    @AfterAll
    static void stopDependencies() {
        LEGACY.disposeNow();
        REDIS.stop();
    }

    @Test
    void routesUnknownLegacyPathsAndPropagatesValidatedCorrelationId() {
        String id = UUID.randomUUID().toString();

        webTestClient.get()
                .uri("/api/products?search=silk")
                .header("X-Correlation-ID", id)
                .header("X-User-Id", "attacker-controlled")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("X-Correlation-ID", id)
                .expectBody(String.class)
                .value(body -> {
                    assertThat(body).contains("/api/products?search=silk", id);
                    assertThat(body).endsWith("|<missing>");
                });
    }

    @Test
    void generatesCorrelationIdWhenTheClientDoesNotSupplyOne() {
        webTestClient.get()
                .uri("/legacy-probe")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value("X-Correlation-ID", value -> assertThat(UUID.fromString(value)).isNotNull())
                .expectBody(String.class)
                .value(body -> assertThat(body).contains("/legacy-probe|").endsWith("|<missing>"));
    }

    @Test
    void sendsReferenceRequestsThroughTheGatewayAndPropagatesW3cTraceContext() {
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

        webTestClient.post()
                .uri("/reference/ping")
                .header("traceparent", traceparent)
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body)
                        .contains("/reference/ping", "|00-4bf92f3577b34da6a3ce929d0e0e4736-"));
    }

    @Test
    void rejectsInternalPathsBeforeTheyReachTheLegacyUpstream() {
        int before = LEGACY_REQUESTS.get();

        webTestClient.get()
                .uri("/internal/users/00000000-0000-4000-8000-000000000001")
                .exchange()
                .expectStatus().isNotFound();

        webTestClient.get()
                .uri("/internal%2Fusers/00000000-0000-4000-8000-000000000001")
                .exchange()
                .expectStatus().is4xxClientError();

        assertThat(LEGACY_REQUESTS.get()).isEqualTo(before);
    }

    @Test
    void appliesTheGlobalRedisRateLimitAndReturnsRetryAfter() {
        webTestClient.get().uri("/rate-1").exchange().expectStatus().isOk();
        webTestClient.get().uri("/rate-2").exchange().expectStatus().isOk();
        webTestClient.get()
                .uri("/rate-3")
                .exchange()
                .expectStatus().isEqualTo(429)
                .expectHeader().exists("Retry-After")
                .expectBody()
                .jsonPath("$.error.code").isEqualTo("RATE_LIMITED");
    }

    @Test
    void allowsOnlyConfiguredOriginsAndBlocksCrossOriginCookieMutations() {
        webTestClient.options()
                .uri("/cors")
                .header("Origin", "http://localhost:4200")
                .header("Access-Control-Request-Method", "POST")
                .exchange()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:4200");

        webTestClient.options()
                .uri("/cors")
                .header("Origin", "https://attacker.example")
                .header("Access-Control-Request-Method", "POST")
                .exchange()
                .expectHeader().doesNotExist("Access-Control-Allow-Origin");

        webTestClient.post()
                .uri("/mutation")
                .cookie("khmercraft_access", "legacy-token")
                .header("Origin", "https://attacker.example")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void allowsCookieMutationsFromTheConfiguredWebAppOrigin() {
        webTestClient.post()
                .uri("/auth/logout")
                .cookie("khmercraft_access", "legacy-token")
                .header("Origin", "http://localhost:4200")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:4200");

        webTestClient.post()
                .uri("/auth/logout")
                .cookie("khmercraft_access", "legacy-token")
                .header("Referer", "http://localhost:4200/account?tab=profile")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void refusesCookieMutationsFromRefererSitesOutsideTheAllowlist() {
        for (String referer : List.of(
                "https://attacker.example/http://localhost:4200/",
                "http://localhost:4200@attacker.example/",
                "http://localhost:42000/",
                "https://localhost:4200/")) {
            clearRedisCounters();
            webTestClient.post()
                    .uri("/auth/logout")
                    .cookie("khmercraft_access", "legacy-token")
                    .header("Referer", referer)
                    .exchange()
                    .expectStatus().isForbidden();
        }
    }

    @Test
    void checksTheOriginWhenOnlyTheRefreshCookieIsLeft() {
        // BUG-015: the access cookie lasts 15 minutes, the refresh cookie 7 days. Only requests without
        // an Origin header reach this check from a foreign site; CORS refuses a foreign Origin earlier.
        webTestClient.post()
                .uri("/auth/refresh")
                .cookie("khmercraft_refresh", "refresh-token")
                .header("Referer", "https://attacker.example/page")
                .exchange()
                .expectStatus().isForbidden();
        webTestClient.post()
                .uri("/auth/refresh")
                .cookie("khmercraft_refresh", "refresh-token")
                .exchange()
                .expectStatus().isForbidden();
        clearRedisCounters();
        webTestClient.post()
                .uri("/auth/refresh")
                .cookie("khmercraft_refresh", "refresh-token")
                .header("Origin", "http://localhost:4200")
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void refusesCookieMutationsThatNameNoOrigin() {
        webTestClient.post()
                .uri("/auth/logout")
                .cookie("khmercraft_access", "legacy-token")
                .exchange()
                .expectStatus().isForbidden();
        webTestClient.post()
                .uri("/auth/logout")
                .cookie("khmercraft_access", "legacy-token")
                .header("Origin", "null")
                .exchange()
                .expectStatus().isForbidden();
    }
}
