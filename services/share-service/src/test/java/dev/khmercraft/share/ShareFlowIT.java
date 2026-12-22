package dev.khmercraft.share;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.test.AbstractIntegrationTest;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/**
 * P12-T11 share pages end to end, with catalog-service and store-service stubbed: the preview tags and headers, the
 * legacy category rules, and one generic page for every missing, archived or malformed item that names nothing.
 */
class ShareFlowIT extends AbstractIntegrationTest {

    private static final String WEB = "https://psara.test";
    private static final String API = "https://api.psara.test";
    private static final UUID PRODUCT = UUID.fromString("018f0000-0000-7000-8000-00000000f001");
    private static final UUID PLAIN_PRODUCT = UUID.fromString("018f0000-0000-7000-8000-00000000f002");
    private static final UUID ARCHIVED = UUID.fromString("018f0000-0000-7000-8000-00000000f0aa");
    private static final UUID DOWN_PRODUCT = UUID.fromString("018f0000-0000-7000-8000-00000000f0dd");
    private static final UUID STORE = UUID.fromString("018f0000-0000-7000-8000-000000005a01");
    private static final UUID PLAIN_STORE = UUID.fromString("018f0000-0000-7000-8000-000000005b01");
    private static final UUID MUG = UUID.fromString("018f0000-0000-7000-8000-00000000c001");
    private static final UUID BOWL = UUID.fromString("018f0000-0000-7000-8000-00000000c002");
    private static final UUID SCARF = UUID.fromString("018f0000-0000-7000-8000-00000000c003");
    private static final UUID LAMP = UUID.fromString("018f0000-0000-7000-8000-00000000c004");
    private static final UUID PLAIN_ITEM = UUID.fromString("018f0000-0000-7000-8000-00000000c005");
    /** Newest first, as catalog lists them: store, id, category, sub-category, has a photo. */
    private static final List<Object[]> STORE_PRODUCTS = List.of(
            new Object[] {STORE, MUG, "Ceramics", "Mugs", false},
            new Object[] {STORE, BOWL, "Ceramics", "Bowls", true},
            new Object[] {STORE, SCARF, "Textiles", "Scarves", true},
            new Object[] {STORE, LAMP, "Home Decor", null, false},
            new Object[] {PLAIN_STORE, PLAIN_ITEM, "Ceramics", null, false});
    private static final AtomicInteger CATALOG_CALLS = new AtomicInteger();
    private static final AtomicInteger STORE_CALLS = new AtomicInteger();
    private static HttpServer stubServer;

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        if (stubServer == null) {
            stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stubServer.setExecutor(Executors.newCachedThreadPool());
            stubServer.createContext("/api/products", ShareFlowIT::catalog);
            stubServer.createContext("/api/sellers/stores/", ShareFlowIT::store);
            stubServer.start();
        }
        String stub = "http://127.0.0.1:" + stubServer.getAddress().getPort();
        registry.add("khmercraft.share.catalog-service-uri", () -> stub);
        registry.add("khmercraft.share.store-service-uri", () -> stub);
    }

    @AfterAll
    static void stopStub() {
        if (stubServer != null) {
            stubServer.stop(0);
            stubServer = null;
        }
    }

    @LocalServerPort
    private int port;

    private RestClient client;

    @BeforeEach
    void setUp() {
        CATALOG_CALLS.set(0);
        STORE_CALLS.set(0);
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .defaultStatusHandler(status -> true, (request, response) -> { })
                .build();
    }

    // ------------------------------------------------------------------ products

    @Test
    @DisplayName("A published product has an Open Graph page with the legacy headers")
    void aProductHasAPreview() {
        ResponseEntity<String> page = get("/api/share/product/" + PRODUCT);

        assertPreviewHeaders(page);
        assertThat(page.getBody())
                .contains("<title>Clay mug &lt;b&gt; | Psara</title>")
                .contains("<meta property=\"og:title\" content=\"Clay mug &lt;b&gt;\">")
                .contains("<meta property=\"og:description\" content=\"$12.50 · Angkor Clay — Hand thrown in Kampong Chhnang.\">")
                .contains("<meta property=\"og:image\" content=\"" + API + "/api/products/" + PRODUCT + "/image\">")
                .contains("<meta property=\"og:url\" content=\"" + API + "/api/share/product/" + PRODUCT + "\">")
                .contains("<meta property=\"product:price:amount\" content=\"12.50\">")
                .contains("<meta http-equiv=\"refresh\" content=\"0;url=" + WEB + "/product/" + PRODUCT + "\">")
                .doesNotContain("<b>");
        assertThat(get("/api/v1/share/product/" + PRODUCT).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aProductWithoutPhotoStoreOrDescriptionFallsBack() {
        String body = get("/api/share/product/" + PLAIN_PRODUCT).getBody();

        assertThat(body).contains("content=\"$8.00 · Dara — Handmade in Cambodia.\"")
                .contains("<meta name=\"twitter:card\" content=\"summary\">")
                .doesNotContain("og:image");
    }

    @Test
    @DisplayName("A missing, archived or malformed product is one generic page that reveals nothing")
    void aMissingProductRevealsNothing() {
        ResponseEntity<String> archived = get("/api/share/product/" + ARCHIVED);
        assertUnavailable(archived);
        assertThat(archived.getBody()).doesNotContain("Archived bowl").doesNotContain("$").doesNotContain(ARCHIVED.toString());

        ResponseEntity<String> unknown = get("/api/v1/share/product/" + UUID.randomUUID());
        assertUnavailable(unknown);
        assertThat(unknown.getBody()).isEqualTo(archived.getBody());

        int before = CATALOG_CALLS.get();
        assertUnavailable(get("/api/share/product/clay-mug"));
        assertUnavailable(get("/api/share/product/1234"));
        assertUnavailable(get("/api/share/product/" + PRODUCT + "0"));
        assertThat(CATALOG_CALLS.get()).as("a slug or malformed id is not looked up").isEqualTo(before);
    }

    @Test
    void anUnreachableCatalogIsNeverCached() {
        ResponseEntity<String> page = get("/api/share/product/" + DOWN_PRODUCT);

        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(page.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(page.getHeaders().getFirst("X-Robots-Tag")).isEqualTo("noindex");
        assertThat(page.getBody()).contains("cannot be shown right now").doesNotContain("og:");
    }

    // ------------------------------------------------------------------ stores

    @Test
    @DisplayName("An open store, found by slug, previews under its id with the newest product photo")
    void aStoreHasAPreview() {
        ResponseEntity<String> page = get("/api/share/store/angkor-clay");

        assertPreviewHeaders(page);
        assertThat(page.getBody())
                .contains("<title>Angkor Clay | Psara</title>")
                .contains("<meta property=\"og:type\" content=\"website\">")
                .contains("<meta property=\"og:description\" content=\"4 products · Pottery from Kampong Chhnang\">")
                .contains("<meta property=\"og:image\" content=\"" + API + "/api/products/" + BOWL + "/image\">")
                .contains("<meta property=\"og:url\" content=\"" + API + "/api/share/store/" + STORE + "\">")
                .contains("url=" + WEB + "/stores/" + STORE + "\"")
                .doesNotContain("product:price");
        assertThat(get("/api/v1/share/store/" + STORE).getBody()).contains("<title>Angkor Clay | Psara</title>");
    }

    @Test
    void aCategoryCountsOnlyWhenTheStoreSellsIt() {
        String bowls = get("/api/share/store/angkor-clay?category=ceramics&sub=BOWLS").getBody();
        assertThat(bowls).contains("<title>Bowls at Angkor Clay | Psara</title>")
                .contains("content=\"1 product · Pottery from Kampong Chhnang\"")
                .contains("url=" + WEB + "/stores/" + STORE + "?category=Ceramics&amp;sub=Bowls\"");

        String ceramics = get("/api/share/store/angkor-clay?category=Ceramics&sub=Plates").getBody();
        assertThat(ceramics).contains("<title>Ceramics at Angkor Clay | Psara</title>")
                .contains("content=\"2 products · ")
                .contains("/stores/" + STORE + "?category=Ceramics\"");

        String decor = get("/api/share/store/angkor-clay?category=home decor").getBody();
        assertThat(decor).contains("Home Decor at Angkor Clay").contains("?category=Home+Decor\"");

        String crafted = get("/api/share/store/angkor-clay?category=<script>alert(1)</script>&sub=x").getBody();
        assertThat(crafted).contains("<title>Angkor Clay | Psara</title>").doesNotContain("<script").doesNotContain("alert");
    }

    @Test
    void aStoreWithoutBlurbOrPhotoFallsBack() {
        String body = get("/api/share/store/" + PLAIN_STORE).getBody();
        assertThat(body).contains("content=\"1 product from Plain Store on Psara.\"").doesNotContain("og:image");
    }

    @Test
    void aMissingOrMalformedStoreRevealsNothing() {
        assertUnavailable(get("/api/share/store/closed-store"));
        int before = STORE_CALLS.get();
        assertUnavailable(client.get().uri("/api/share/store/{key}", "bad slug").retrieve().toEntity(String.class));
        assertUnavailable(get("/api/share/store/a.b"));
        assertUnavailable(get("/api/share/store/" + "x".repeat(121)));
        assertThat(STORE_CALLS.get()).as("a malformed key is not looked up").isEqualTo(before);

        ResponseEntity<String> down = get("/api/share/store/down-store");
        assertThat(down.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(down.getHeaders().getCacheControl()).isEqualTo("no-store");
    }

    @Test
    void onlyGetIsServed() {
        ResponseEntity<String> post = client.post().uri("/api/share/product/" + PRODUCT).retrieve().toEntity(String.class);
        assertThat(post.getStatusCode().is4xxClientError()).isTrue();
        assertThat(client.get().uri("/api/share").retrieve().toEntity(String.class).getStatusCode().is4xxClientError())
                .isTrue();
    }

    // ------------------------------------------------------------------ helpers

    private ResponseEntity<String> get(String path) {
        return client.get().uri(path).retrieve().toEntity(String.class);
    }

    private static void assertPreviewHeaders(ResponseEntity<String> page) {
        assertThat(page.getStatusCode()).as(page.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(page.getHeaders().getContentType().toString()).isEqualTo("text/html;charset=UTF-8");
        assertThat(page.getHeaders().getCacheControl()).isEqualTo("max-age=300, public");
        assertThat(page.getHeaders().getFirst("X-Robots-Tag")).isEqualTo("noindex");
        assertThat(page.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(page.getHeaders().get(HttpHeaders.SET_COOKIE)).isNull();
    }

    private static void assertUnavailable(ResponseEntity<String> page) {
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(page.getHeaders().getContentType().toString()).isEqualTo("text/html;charset=UTF-8");
        assertThat(page.getHeaders().getCacheControl()).isEqualTo("max-age=60, public");
        assertThat(page.getHeaders().getFirst("X-Robots-Tag")).isEqualTo("noindex");
        assertThat(page.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(page.getBody()).contains("This link is no longer available").doesNotContain("og:");
    }

    // ------------------------------------------------------------------ stubs

    private static void catalog(HttpExchange exchange) throws IOException {
        CATALOG_CALLS.incrementAndGet();
        String path = exchange.getRequestURI().getPath();
        if ("/api/products".equals(path)) {
            send(exchange, 200, list(query(exchange.getRequestURI().getRawQuery())));
            return;
        }
        String id = path.substring(path.lastIndexOf('/') + 1);
        if (PRODUCT.toString().equals(id)) {
            send(exchange, 200, product(PRODUCT, "Clay mug <b>", "Hand thrown\n in   Kampong Chhnang.", "12.5", "Angkor Clay",
                    "Sokha", true));
        } else if (PLAIN_PRODUCT.toString().equals(id)) {
            send(exchange, 200, product(PLAIN_PRODUCT, "Plain bowl", null, "8", null, "Dara", false));
        } else if (DOWN_PRODUCT.toString().equals(id)) {
            send(exchange, 500, "{}");
        } else {
            send(exchange, 404, "{\"error\":{\"code\":\"PRODUCT_NOT_FOUND\"}}");
        }
    }

    private static String list(Map<String, String> query) {
        UUID storeId = UUID.fromString(query.get("storeId"));
        String category = query.get("category");
        String sub = query.get("subcategory");
        List<Object[]> matched = STORE_PRODUCTS.stream()
                .filter(row -> row[0].equals(storeId))
                .filter(row -> category == null || ((String) row[2]).equalsIgnoreCase(category))
                .filter(row -> sub == null || (row[3] != null && ((String) row[3]).equalsIgnoreCase(sub)))
                .toList();
        String products = matched.stream()
                .map(row -> "{\"id\":\"%s\",\"name\":\"Item\",\"price\":5,\"category\":\"%s\",\"subcategory\":%s,\"hasImage\":%s}"
                        .formatted(row[1], row[2], row[3] == null ? "null" : "\"" + row[3] + "\"", row[4]))
                .collect(Collectors.joining(","));
        return "{\"products\":[" + products + "],\"total\":" + matched.size() + ",\"page\":1,\"limit\":60}";
    }

    private static String product(UUID id, String name, String description, String price, String storeName,
            String sellerName, boolean hasImage) {
        return ("{\"id\":\"%s\",\"name\":\"%s\",\"description\":%s,\"price\":%s,\"storeName\":%s,\"sellerName\":\"%s\","
                + "\"hasImage\":%s,\"status\":\"ACTIVE\"}")
                .formatted(id, name, description == null ? "null" : "\"" + description.replace("\n", "\\n") + "\"", price,
                        storeName == null ? "null" : "\"" + storeName + "\"", sellerName, hasImage);
    }

    private static void store(HttpExchange exchange) throws IOException {
        STORE_CALLS.incrementAndGet();
        String path = exchange.getRequestURI().getPath();
        String key = path.substring(path.lastIndexOf('/') + 1);
        if ("angkor-clay".equals(key) || STORE.toString().equals(key)) {
            send(exchange, 200, "{\"id\":\"%s\",\"slug\":\"angkor-clay\",\"name\":\"Angkor Clay\",\"description\":\"Long text\","
                    .formatted(STORE) + "\"tagline\":\"Pottery from Kampong Chhnang\",\"rating\":4.5}");
        } else if (PLAIN_STORE.toString().equals(key)) {
            send(exchange, 200, "{\"id\":\"%s\",\"slug\":\"plain\",\"name\":\"Plain Store\",\"description\":null,\"tagline\":\"\"}"
                    .formatted(PLAIN_STORE));
        } else if ("down-store".equals(key)) {
            send(exchange, 503, "{}");
        } else {
            send(exchange, 404, "{\"error\":{\"code\":\"STORE_NOT_FOUND\"}}");
        }
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> values = new HashMap<>();
        if (raw != null) {
            for (String pair : raw.split("&")) {
                int equals = pair.indexOf('=');
                values.put(URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
            }
        }
        return values;
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
