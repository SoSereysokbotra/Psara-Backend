package dev.khmercraft.cart;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.cart.service.CartCache;
import dev.khmercraft.cart.service.CatalogClient.CatalogProduct;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "spring.application.name=cart-service")
public abstract class CartIntegrationTest extends AbstractIntegrationTest {

    protected static final UUID PRODUCT = UUID.fromString("01937b3c-7d2e-7c3a-9a1f-0000000000a1");
    protected static final UUID FREE_DELIVERY_PRODUCT =
            UUID.fromString("01937b3c-7d2e-7c3a-9a1f-0000000000a2");
    protected static final UUID DRAFT_PRODUCT = UUID.fromString("01937b3c-7d2e-7c3a-9a1f-0000000000a3");
    protected static final UUID ARCHIVED_PRODUCT =
            UUID.fromString("01937b3c-7d2e-7c3a-9a1f-0000000000a4");
    protected static final UUID CONTRACT_PRODUCT =
            UUID.fromString("01937b3c-7d2e-7c3a-9a1f-0000000000a5");
    protected static final UUID SELLER =
            UUID.fromString("01937b3c-7d2e-7c3a-9a1f-0000000000b1");
    protected static final UUID USER_A =
            UUID.fromString("01937b3c-7d2e-7c3a-9a1f-0000000000c1");
    protected static final UUID USER_B =
            UUID.fromString("01937b3c-7d2e-7c3a-9a1f-0000000000c2");

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ServiceTokens CATALOG_SIDE =
            new ServiceTokens("catalog-service", SERVICE_TOKEN_SECRET, Clock.systemUTC());
    protected static final Map<UUID, CatalogProduct> PRODUCTS = new ConcurrentHashMap<>();
    protected static final List<Integer> BATCH_SIZES = new CopyOnWriteArrayList<>();
    protected static volatile CountDownLatch catalogResponseComplete;
    protected static volatile String catalogResponseBody;
    protected static volatile int catalogStatus;
    protected static volatile long catalogDelayMillis;
    private static final HttpServer CATALOG = startCatalog();

    @Autowired
    protected TestRestTemplate http;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private CartCache cartCache;

    @DynamicPropertySource
    static void catalogAddress(DynamicPropertyRegistry properties) {
        properties.add("khmercraft.cart.catalog.base-url",
                () -> "http://127.0.0.1:" + CATALOG.getAddress().getPort());
    }

    protected static void resetCatalog() {
        PRODUCTS.clear();
        PRODUCTS.put(PRODUCT, product(PRODUCT, "Silk Krama", "silk-krama", "20.00", 8, "ACTIVE"));
        PRODUCTS.put(FREE_DELIVERY_PRODUCT,
                product(FREE_DELIVERY_PRODUCT, "Clay Bowl", "clay-bowl", "25.00", 8, "ACTIVE"));
        PRODUCTS.put(DRAFT_PRODUCT, product(DRAFT_PRODUCT, "Draft Scarf", "draft-scarf", "18.50", 8, "DRAFT"));
        PRODUCTS.put(ARCHIVED_PRODUCT,
                product(ARCHIVED_PRODUCT, "Old Basket", "old-basket", "12.00", 8, "ARCHIVED"));
        PRODUCTS.put(CONTRACT_PRODUCT,
                product(CONTRACT_PRODUCT, "Handwoven Silk Krama", "handwoven-silk-krama", "42.00", 8, "ACTIVE"));
        catalogStatus = 200;
        catalogResponseComplete = null;
        catalogResponseBody = null;
        catalogDelayMillis = 0;
        BATCH_SIZES.clear();
    }

    protected void clearCarts() {
        jdbc.update("DELETE FROM cart_items");
        jdbc.update("DELETE FROM carts");
        cartCache.invalidate(USER_A);
        cartCache.invalidate(USER_B);
        resetCatalog();
    }

    protected ResponseEntity<JsonNode> get(String path) {
        return http.getForEntity(path, JsonNode.class);
    }

    protected ResponseEntity<JsonNode> getAs(UUID userId, String path) {
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(userId)), JsonNode.class);
    }

    protected ResponseEntity<JsonNode> postAs(UUID userId, String path, Object body) {
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers(userId)), JsonNode.class);
    }

    protected ResponseEntity<JsonNode> patchAs(UUID userId, String path, Object body) {
        return http.exchange(path, HttpMethod.PATCH, new HttpEntity<>(body, headers(userId)), JsonNode.class);
    }

    protected ResponseEntity<JsonNode> deleteAs(UUID userId, String path) {
        return http.exchange(path, HttpMethod.DELETE, new HttpEntity<>(headers(userId)), JsonNode.class);
    }

    protected static HttpHeaders headers(UUID userId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(userId, TestUserRole.BUYER, 1)));
        return headers;
    }

    protected static String code(ResponseEntity<JsonNode> response) {
        return response.getBody().at("/error/code").asText();
    }

    protected static JsonNode contract(String name) {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.isDirectory(directory.resolve("contracts"))) {
            directory = directory.getParent();
        }
        if (directory == null) {
            throw new IllegalStateException("Could not locate the repository root (contracts/)");
        }
        try {
            return JSON.readTree(Files.readString(directory.resolve("contracts")
                    .resolve("fixtures").resolve(name)));
        } catch (IOException missing) {
            throw new UncheckedIOException(missing);
        }
    }

    protected static CatalogProduct product(
            UUID id, String name, String slug, String price, int stock, String status) {
        return new CatalogProduct(id, name, slug, new java.math.BigDecimal(price),
                "https://cdn.test/" + slug + ".webp", stock, status, SELLER, "Angkor Silk", "Angkor Silk Studio");
    }

    private static HttpServer startCatalog() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/internal/products/batch", CartIntegrationTest::products);
            server.start();
            return server;
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static void products(HttpExchange exchange) throws IOException {
        boolean known = CATALOG_SIDE.verify(exchange.getRequestHeaders().getFirst(ServiceTokens.HEADER))
                .filter("cart-service"::equals)
                .isPresent();
        if (!known) {
            answer(exchange, 401, JSON.createObjectNode().put("error", "unauthorized"));
            return;
        }
        JsonNode request = JSON.readTree(exchange.getRequestBody());
        BATCH_SIZES.add(request.path("ids").size());
        if (catalogDelayMillis > 0) {
            try {
                Thread.sleep(catalogDelayMillis);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                answer(exchange, 503, JSON.createObjectNode().put("error", "interrupted"));
                return;
            }
        }
        if (catalogStatus != 200) {
            answer(exchange, catalogStatus, JSON.createObjectNode().put("error", "unavailable"));
            return;
        }
        if (catalogResponseBody != null) {
            answer(exchange, 200, JSON.readTree(catalogResponseBody));
            return;
        }
        JsonNode ids = request.path("ids");
        List<CatalogProduct> found = new ArrayList<>();
        ids.forEach(id -> {
            CatalogProduct product = PRODUCTS.get(UUID.fromString(id.asText()));
            if (product != null) {
                found.add(product);
            }
        });
        CountDownLatch completion = catalogResponseComplete;
        if (completion != null) {
            completion.countDown();
        }
        answer(exchange, 200, JSON.createObjectNode().set("products", JSON.valueToTree(found)));
    }

    private static void answer(HttpExchange exchange, int status, JsonNode body) throws IOException {
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
