package dev.khmercraft.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.HttpServer;

/** Gateway on a random port with Redis and echo upstreams that live for the whole test JVM. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class GatewayTestSupport {

    private static final String REDIS_PASSWORD = "gateway-test-password";
    private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
            .withExposedPorts(6379)
            .withCommand("redis-server", "--requirepass", REDIS_PASSWORD);
    /** Upstreams count a call to a path ending like this and drop the connection instead of answering. */
    static final String DROPPED_PATH = "/test/dropped";

    /** Upstreams also drop a call whose query has this, so a real route path can be made to fail. */
    static final String DROP_QUERY = "drop=true";
    /** Upstreams answer a call whose query has this after {@link #SLOW_ANSWER}. */
    static final String SLOW_QUERY = "slow=true";
    static final Duration SLOW_ANSWER = Duration.ofMillis(1500);
    /** Upstreams read the whole body of a call to a path ending like this and answer with its length. */
    static final String BODY_PATH = "/test/body";

    static final AtomicInteger DROPPED_CALLS = new AtomicInteger();
    static final AtomicInteger BODY_CALLS = new AtomicInteger();
    static final DisposableServer LEGACY = upstream("legacy");
    /** One echo upstream per domain service, keyed and answering by its short name ("order" for order-service). */
    static final Map<String, DisposableServer> SERVICES = services();

    static {
        REDIS.start();
    }

    @LocalServerPort
    int port;

    @Autowired
    ReactiveRedisConnectionFactory redisConnectionFactory;

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> REDIS_PASSWORD);
        registry.add("khmercraft.gateway.legacy.uri", () -> "http://127.0.0.1:" + LEGACY.port());
        SERVICES.forEach((name, server) -> registry.add(
                "khmercraft.gateway.routes." + name + "-service.uri", () -> "http://127.0.0.1:" + server.port()));
    }

    @BeforeEach
    void clearRedisCounters() {
        redisConnectionFactory.getReactiveConnection().serverCommands().flushDb().block();
    }

    /** A client whose connection really comes from the given loopback address, e.g. 127.0.0.2. */
    WebTestClient clientFrom(String address) {
        HttpClient http = HttpClient.create().bindAddress(() -> new InetSocketAddress(address, 0));
        return WebTestClient.bindToServer(new ReactorClientHttpConnector(http))
                .baseUrl("http://127.0.0.1:" + port)
                .build();
    }

    void expectUpstream(String name, String path) {
        clientFrom("127.0.0.1").get()
                .uri(path)
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).startsWith(name + " " + path + " "));
    }

    private static Map<String, DisposableServer> services() {
        Map<String, DisposableServer> servers = new TreeMap<>();
        for (String name : List.of("admin", "analytics", "auth", "cart", "catalog", "media", "notification", "order",
                "payment", "payout", "pos", "promotion", "review", "share", "store", "support")) {
            servers.put(name, upstream(name));
        }
        return Map.copyOf(servers);
    }

    /** Answers {@code <name> <path> <X-Forwarded-For values>}. */
    private static DisposableServer upstream(String name) {
        return HttpServer.create()
                .host("127.0.0.1")
                .port(0)
                .handle((request, response) -> {
                    if (request.uri().endsWith(DROPPED_PATH) || request.uri().contains(DROP_QUERY)) {
                        DROPPED_CALLS.incrementAndGet();
                        response.withConnection(connection -> connection.channel().close());
                        return Mono.never();
                    }
                    if (request.uri().contains(SLOW_QUERY)) {
                        return response.sendString(Mono.just(name + " " + request.uri() + " slow")
                                .delayElement(SLOW_ANSWER));
                    }
                    if (request.uri().endsWith(BODY_PATH)) {
                        BODY_CALLS.incrementAndGet();
                        return response.sendString(request.receive().aggregate().asByteArray()
                                .map(body -> name + " " + request.uri() + " " + body.length)
                                .defaultIfEmpty(name + " " + request.uri() + " 0"));
                    }
                    return response.sendString(Mono.just(
                            name + " " + request.uri() + " " + request.requestHeaders().getAll("X-Forwarded-For")));
                })
                .bindNow();
    }
}
