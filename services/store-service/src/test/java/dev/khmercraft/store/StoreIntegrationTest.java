package dev.khmercraft.store;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.security.ServiceTokens;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * An empty store database, and a catalog-service that answers with the shared files of
 * {@code contracts/fixtures/internal}. InternalCatalogIT holds the real service to the same files.
 */
public abstract class StoreIntegrationTest extends AbstractIntegrationTest {

    protected static final UUID SILK_STORE = UUID.fromString("018f0000-0000-7000-8000-000000000001");
    protected static final UUID SILK_OWNER = UUID.fromString("018f0000-0000-7000-8000-000000000011");
    protected static final UUID CLAY_STORE = UUID.fromString("018f0000-0000-7000-8000-000000000002");
    protected static final UUID CLAY_OWNER = UUID.fromString("018f0000-0000-7000-8000-000000000012");
    protected static final UUID STRANGER = UUID.fromString("018f0000-0000-7000-8000-000000000099");
    protected static final UUID KRAMA = UUID.fromString("018f0000-0000-7000-8000-0000000000a1");
    protected static final UUID DRAFT = UUID.fromString("018f0000-0000-7000-8000-0000000000a2");

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ServiceTokens CATALOG_SIDE =
            new ServiceTokens("catalog-service", SERVICE_TOKEN_SECRET, Clock.systemUTC());
    private static final HttpServer CATALOG = startCatalog();

    /** The status with which the stand-in catalog answers; tests may set it to a failure. */
    protected static volatile int catalogStatus;
    protected static final List<Integer> BATCH_SIZES = new ArrayList<>();

    @Autowired
    protected TestRestTemplate http;

    @Autowired
    protected JdbcTemplate jdbc;

    @DynamicPropertySource
    static void catalogAddress(DynamicPropertyRegistry properties) {
        properties.add("khmercraft.store.catalog.base-url",
                () -> "http://127.0.0.1:" + CATALOG.getAddress().getPort());
    }

    @BeforeEach
    void emptyStores() {
        jdbc.update("DELETE FROM stores");
        jdbc.update("DELETE FROM seller_applications");
        jdbc.update("DELETE FROM outbox_events");
        catalogStatus = 200;
        BATCH_SIZES.clear();
    }

    /** An open store with every field set, also the private ones. */
    protected void silkStore() {
        jdbc.update("""
                INSERT INTO stores (id, user_id, store_name, slug, store_description, store_tagline, announcement,
                    theme, appearance, show_contact, featured_product_ids, avatar_url, cover_urls, subscription_plan,
                    plan_expires_at, payment_method, onboarding_status, location, phone_number, verification_status,
                    verified_at, category, pos_khqr, rating, review_count, created_at)
                VALUES (?, ?, 'Angkor Silk Studio', 'angkor-silk-studio', 'Handwoven silk', 'Silk since 1990',
                    'Open on Sunday', 'GOLD',
                    '{"style":"warm","font":"serif","brandColor":"#0f5132","shade":-10}', TRUE,
                    '["018f0000-0000-7000-8000-0000000000a1"]', 'https://cdn.test/logo.webp',
                    '["https://cdn.test/banner.webp"]', 'PREMIUM', '2099-01-01T00:00:00Z', 'ABA', 'COMPLETED',
                    'Siem Reap', '+85512345678', 'VERIFIED', '2026-11-02T08:00:00Z', 'Weaving',
                    '{"accountId":"private@bank"}', 4.6, 12, '2026-11-01T08:00:00Z')
                """, SILK_STORE, SILK_OWNER);
    }

    /** An open store with only what registration sets. */
    protected void clayStore() {
        jdbc.update("""
                INSERT INTO stores (id, user_id, store_name, slug, onboarding_status, phone_number, created_at)
                VALUES (?, ?, 'Kampot Pottery', 'kampot-pottery', 'COMPLETED', '+85598765432', '2026-11-05T08:00:00Z')
                """, CLAY_STORE, CLAY_OWNER);
    }

    protected ResponseEntity<JsonNode> get(String path) {
        return http.getForEntity(path, JsonNode.class);
    }

    protected ResponseEntity<JsonNode> getAs(UUID user, String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(user, TestUserRole.SELLER, 1)));
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
    }

    protected static String code(ResponseEntity<JsonNode> response) {
        return response.getBody().at("/error/code").asText();
    }

    protected static JsonNode contract(String name) {
        Path directory = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(directory.resolve("contracts"))) {
            directory = directory.getParent();
        }
        try {
            return JSON.readTree(Files.readString(directory.resolve("contracts/fixtures").resolve(name)));
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }

    private static HttpServer startCatalog() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/internal/products/batch", exchange -> {
                JsonNode ids = JSON.readTree(exchange.getRequestBody()).path("ids");
                BATCH_SIZES.add(ids.size());
                List<JsonNode> found = new ArrayList<>();
                contract("internal/products-batch-response.json").path("products").forEach(product -> {
                    ids.forEach(id -> {
                        if (id.equals(product.path("id"))) {
                            found.add(product);
                        }
                    });
                });
                answer(exchange, JSON.createObjectNode().set("products", JSON.valueToTree(found)));
            });
            server.createContext("/internal/sellers",
                    exchange -> answer(exchange, contract("internal/sellers-response.json")));
            server.start();
            return server;
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static void answer(HttpExchange exchange, JsonNode body) throws IOException {
        boolean known = CATALOG_SIDE.verify(exchange.getRequestHeaders().getFirst(ServiceTokens.HEADER))
                .filter("store-service"::equals).isPresent();
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(known ? catalogStatus : 401, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
