package dev.khmercraft.admin;

import static org.assertj.core.api.Assertions.assertThat;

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
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * P12-T12 end to end with auth, store, payment, promotion and catalog stubbed: the overview in the legacy shape and
 * its 60 s cache, the sellers list with its legacy query rules, degraded answers, and the ADMIN role.
 */
class AdminFlowIT extends AbstractIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID ADMIN = UUID.fromString("018f0000-0000-7000-8000-0000000ad001");
    private static final UUID SELLER = UUID.fromString("018f0000-0000-7000-8000-0000000ad002");
    private static final UUID SILK = UUID.fromString("018f0000-0000-7000-8000-00000000a501");
    private static final UUID CLAY = UUID.fromString("018f0000-0000-7000-8000-00000000a502");
    private static final UUID SILK_OWNER = UUID.fromString("018f0000-0000-7000-8000-00000000a511");
    private static final UUID CLAY_OWNER = UUID.fromString("018f0000-0000-7000-8000-00000000a512");
    private static final MutableClock CLOCK = new MutableClock(Instant.parse("2026-11-15T03:00:00Z"));

    /** Paths whose service is down (answers 500). */
    private static final Set<String> DOWN = ConcurrentHashMap.newKeySet();
    /** The last request body per path, and the number of calls per path. */
    private static final Map<String, JsonNode> BODIES = new ConcurrentHashMap<>();
    private static final Map<String, String> QUERIES = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> CALLS = new ConcurrentHashMap<>();
    private static final AtomicInteger MISSING_TOKENS = new AtomicInteger();
    private static HttpServer stubServer;

    @TestConfiguration
    static class ClockConfiguration {

        @Bean
        @Primary
        Clock testClock() {
            return CLOCK;
        }
    }

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        if (stubServer == null) {
            stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stubServer.setExecutor(Executors.newCachedThreadPool());
            stubServer.createContext("/internal/", AdminFlowIT::respond);
            stubServer.start();
        }
        String stub = "http://127.0.0.1:" + stubServer.getAddress().getPort();
        for (String service : new String[] {"auth", "catalog", "store", "payment", "promotion"}) {
            registry.add("khmercraft.admin." + service + "-service-uri", () -> stub);
        }
    }

    @AfterAll
    static void stopStub() {
        if (stubServer != null) {
            stubServer.stop(0);
            stubServer = null;
        }
    }

    @Autowired
    private TestRestTemplate http;

    @BeforeEach
    void reset() {
        DOWN.clear();
        BODIES.clear();
        QUERIES.clear();
        CALLS.clear();
        MISSING_TOKENS.set(0);
        CLOCK.advance(Duration.ofMinutes(5));
    }

    // ------------------------------------------------------------------ overview

    @Test
    void theOverviewComposesTheFourServicesInTheLegacyShape() {
        ResponseEntity<JsonNode> answer = get("/api/admin/overview", ADMIN, TestUserRole.ADMIN);

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = answer.getBody();
        assertThat(body.path("sellers").toString()).isEqualTo("{\"accounts\":10,\"newThisMonth\":2,\"suspended\":1,"
                + "\"stores\":9,\"newStoresThisMonth\":2,\"onboarded\":8,\"verified\":3}");
        assertThat(body.path("buyers").toString()).isEqualTo("{\"accounts\":40,\"newThisMonth\":5}");
        JsonNode subscriptions = body.path("subscriptions");
        assertThat(subscriptions.path("paying").asLong()).as("paying counts the expiring ones").isEqualTo(4);
        assertThat(subscriptions.path("expiring").asLong()).isEqualTo(1);
        assertThat(subscriptions.path("lapsed").asLong()).isEqualTo(2);
        assertThat(subscriptions.path("free").asLong()).isEqualTo(3);
        assertThat(subscriptions.path("byPlan").toString()).isEqualTo("{\"STANDARD\":3,\"PREMIUM\":1}");
        assertThat(subscriptions.path("mrr").decimalValue()).isEqualByComparingTo("65.00");
        assertThat(subscriptions.at("/prices/STANDARD").decimalValue()).isEqualByComparingTo("12.00");
        assertThat(subscriptions.at("/prices/PREMIUM").decimalValue()).isEqualByComparingTo("29.00");
        assertThat(subscriptions.path("labels").toString())
                .isEqualTo("{\"STANDARD\":\"Growth\",\"PREMIUM\":\"Professional\"}");
        assertThat(subscriptions.at("/expiringSoon/0/slug").asText()).isEqualTo("angkor-silk");
        assertThat(body.at("/revenue/allTime").decimalValue()).isEqualByComparingTo("100.50");
        assertThat(body.at("/revenue/thisMonth").decimalValue()).isEqualByComparingTo("41.00");
        assertThat(body.at("/revenue/pendingPayments").asLong()).isEqualTo(1);
        assertThat(body.at("/revenue/failedThisMonth").asLong()).isEqualTo(2);
        assertThat(body.path("requests").toString()).isEqualTo("{\"verification\":2,\"slides\":4,\"total\":6}");
        assertThat(body.path("slides").toString()).isEqualTo("{\"live\":6,\"pending\":4}");
        assertThat(body.path("series").findValuesAsText("month"))
                .containsExactly("2026-06", "2026-07", "2026-08", "2026-09", "2026-10", "2026-11");
        assertThat(body.path("series").findValuesAsText("label"))
                .containsExactly("Jun", "Jul", "Aug", "Sep", "Oct", "Nov");
        assertThat(body.at("/series/3/newStores").asLong()).isEqualTo(1);
        assertThat(body.at("/series/3/planPayments").asLong()).isZero();
        assertThat(body.at("/series/3/revenue").decimalValue()).isEqualByComparingTo("0");
        assertThat(body.at("/series/5/newStores").asLong()).isEqualTo(2);
        assertThat(body.at("/series/5/planPayments").asLong()).isEqualTo(2);
        assertThat(body.at("/series/5/revenue").decimalValue()).isEqualByComparingTo("41.00");
        assertThat(body.path("degraded")).isEmpty();
        assertThat(body.path("generatedAt").asText()).isNotBlank();

        assertThat(QUERIES.get("/internal/admin/user-stats")).as("this month starts at midnight in Phnom Penh")
                .isEqualTo("since=2026-10-31T17:00:00Z");
        assertThat(QUERIES.get("/internal/admin/store-stats"))
                .isEqualTo("since=2026-10-31T17:00:00Z&seriesFrom=2026-05-31T17:00:00Z");
        assertThat(MISSING_TOKENS.get()).as("every call carries a service token").isZero();

        JsonNode v1 = get("/api/v1/admin/overview", ADMIN, TestUserRole.ADMIN).getBody();
        assertThat(v1.at("/revenue/allTime").toString()).isEqualTo("{\"amount\":\"100.50\",\"currency\":\"USD\"}");
        assertThat(v1.at("/subscriptions/mrr/amount").asText()).isEqualTo("65.00");
        assertThat(v1.at("/series/5/revenue/amount").asText()).isEqualTo("41.00");
        assertThat(v1.path("sellers")).isEqualTo(body.path("sellers"));
    }

    @Test
    void aCompleteOverviewIsKeptSixtySecondsAndADegradedOneIsNot() {
        get("/api/admin/overview", ADMIN, TestUserRole.ADMIN);
        get("/api/admin/overview", ADMIN, TestUserRole.ADMIN);
        assertThat(calls("/internal/admin/user-stats")).as("the second answer comes from the cache").isEqualTo(1);

        CLOCK.advance(Duration.ofSeconds(61));
        DOWN.add("/internal/admin/subscription-stats");
        JsonNode degraded = get("/api/admin/overview", ADMIN, TestUserRole.ADMIN).getBody();
        assertThat(calls("/internal/admin/user-stats")).isEqualTo(2);
        assertThat(degraded.path("degraded").toString()).isEqualTo("[\"payments\"]");
        assertThat(degraded.path("revenue").isNull()).isTrue();
        assertThat(degraded.at("/subscriptions/mrr").isNull()).isTrue();
        assertThat(degraded.at("/subscriptions/free").asLong()).isEqualTo(3);
        assertThat(degraded.at("/series/5/revenue").isNull()).isTrue();
        assertThat(degraded.at("/series/5/newStores").asLong()).isEqualTo(2);

        DOWN.clear();
        JsonNode recovered = get("/api/admin/overview", ADMIN, TestUserRole.ADMIN).getBody();
        assertThat(calls("/internal/admin/user-stats")).as("a degraded answer was not kept").isEqualTo(3);
        assertThat(recovered.path("degraded")).isEmpty();
    }

    @Test
    void everyServiceDownStillAnswersWithEachSectionNamed() {
        DOWN.addAll(Set.of("/internal/admin/user-stats", "/internal/admin/store-stats",
                "/internal/admin/subscription-stats", "/internal/admin/slide-stats"));

        JsonNode body = get("/api/admin/overview", ADMIN, TestUserRole.ADMIN).getBody();

        assertThat(body.path("degraded").toString()).isEqualTo("[\"users\",\"stores\",\"payments\",\"slides\"]");
        assertThat(body.path("buyers").isNull()).isTrue();
        assertThat(body.path("subscriptions").isNull()).isTrue();
        assertThat(body.at("/sellers/accounts").isNull()).isTrue();
        assertThat(body.at("/requests/total").isNull()).isTrue();
        assertThat(body.path("series")).hasSize(6);
    }

    // ------------------------------------------------------------------ sellers

    @Test
    void sellersJoinTheOwnerBillingPaymentsAndProductCount() {
        ResponseEntity<JsonNode> answer = get("/api/admin/sellers", ADMIN, TestUserRole.ADMIN);

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = answer.getBody();
        assertThat(body.path("pagination").toString())
                .isEqualTo("{\"page\":1,\"limit\":20,\"total\":2,\"totalPages\":1}");
        JsonNode silk = body.at("/sellers/0");
        assertThat(silk.path("storeId").asText()).isEqualTo(SILK.toString());
        assertThat(silk.path("storeName").asText()).isEqualTo("Angkor Silk");
        assertThat(silk.path("productCount").asLong()).isEqualTo(7);
        assertThat(silk.at("/owner/email").asText()).isEqualTo("silk@example.dev");
        assertThat(silk.at("/owner/joinedAt").asText()).startsWith("2026-01-02");
        JsonNode billing = silk.path("billing");
        assertThat(billing.path("status").asText()).isEqualTo("paying");
        assertThat(billing.path("plan").asText()).isEqualTo("PREMIUM");
        assertThat(billing.path("effectivePlan").asText()).isEqualTo("PREMIUM");
        assertThat(billing.path("planLabel").asText()).isEqualTo("Professional");
        assertThat(billing.path("monthlyPrice").decimalValue()).isEqualByComparingTo("29.00");
        assertThat(billing.path("totalPaid").decimalValue()).isEqualByComparingTo("58.00");
        assertThat(billing.path("paidCount").asLong()).isEqualTo(2);
        assertThat(billing.path("lastAttemptStatus").asText()).isEqualTo("PAID");

        JsonNode clay = body.at("/sellers/1");
        assertThat(clay.path("productCount").asLong()).as("no products is 0").isZero();
        assertThat(clay.path("owner").isNull()).as("an account that is gone").isTrue();
        assertThat(clay.at("/billing/effectivePlan").asText()).as("an expired plan is Starter").isEqualTo("STARTER");
        assertThat(clay.at("/billing/planLabel").asText()).isEqualTo("Starter");
        assertThat(clay.at("/billing/monthlyPrice").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(clay.at("/billing/totalPaid").decimalValue()).isEqualByComparingTo("0.00");
        assertThat(clay.at("/billing/paidCount").asLong()).isZero();
        assertThat(body.path("degraded")).isEmpty();

        JsonNode v1 = get("/api/v1/admin/sellers", ADMIN, TestUserRole.ADMIN).getBody();
        assertThat(v1.at("/sellers/0/billing/totalPaid").toString())
                .isEqualTo("{\"amount\":\"58.00\",\"currency\":\"USD\"}");
    }

    @Test
    void theLegacyQueryRulesReachStoreService() {
        get("/api/admin/sellers?billing=expiring&q= silk &page=2&limit=500", ADMIN, TestUserRole.ADMIN);
        JsonNode search = BODIES.get("/internal/admin/stores/search");
        assertThat(search.path("billing").asText()).isEqualTo("expiring");
        assertThat(search.path("q").asText()).isEqualTo("silk");
        assertThat(search.path("ownerIds").toString()).contains(SILK_OWNER.toString());
        assertThat(search.path("page").asInt()).isEqualTo(2);
        assertThat(search.path("limit").asInt()).as("at most 100").isEqualTo(100);
        assertThat(search.path("includeIds").isNull()).isTrue();
        assertThat(QUERIES.get("/internal/users/ids")).isEqualTo("q=silk");

        JsonNode page = get("/api/admin/sellers?billing=gold&page=x&limit=0", ADMIN, TestUserRole.ADMIN).getBody();
        search = BODIES.get("/internal/admin/stores/search");
        assertThat(search.path("billing").asText()).as("an unknown bucket is all").isEqualTo("all");
        assertThat(search.path("page").asInt()).isEqualTo(1);
        assertThat(search.path("limit").asInt()).isEqualTo(20);
        assertThat(page.at("/pagination/limit").asInt()).isEqualTo(20);

        get("/api/admin/sellers?storeIds=" + SILK + ",not-an-id", ADMIN, TestUserRole.ADMIN);
        assertThat(BODIES.get("/internal/admin/stores/search").path("includeIds").toString())
                .isEqualTo("[\"" + SILK + "\"]");
        get("/api/admin/sellers?storeIds=", ADMIN, TestUserRole.ADMIN);
        assertThat(BODIES.get("/internal/admin/stores/search").path("includeIds")).as("given but empty finds none")
                .isEmpty();

        String longText = "x".repeat(120);
        get("/api/admin/sellers?q=" + longText, ADMIN, TestUserRole.ADMIN);
        assertThat(BODIES.get("/internal/admin/stores/search").path("q").asText()).hasSize(80);
    }

    @Test
    void enrichmentThatFailsIsNamedAndAStoreServiceFailureIs503() {
        DOWN.addAll(Set.of("/internal/users/batch", "/internal/admin/subscription-stats/by-store",
                "/internal/admin/product-counts"));
        JsonNode degraded = get("/api/admin/sellers", ADMIN, TestUserRole.ADMIN).getBody();
        assertThat(degraded.path("degraded").toString()).isEqualTo("[\"owners\",\"payments\",\"products\"]");
        JsonNode silk = degraded.at("/sellers/0");
        assertThat(silk.path("owner").isNull()).isTrue();
        assertThat(silk.path("productCount").isNull()).isTrue();
        assertThat(silk.at("/billing/status").asText()).isEqualTo("paying");
        assertThat(silk.at("/billing/totalPaid").isNull()).isTrue();
        assertThat(silk.at("/billing/monthlyPrice").isNull()).isTrue();

        DOWN.clear();
        DOWN.add("/internal/users/ids");
        assertThat(get("/api/admin/sellers?q=silk", ADMIN, TestUserRole.ADMIN).getBody().path("degraded").toString())
                .isEqualTo("[\"owners\"]");

        DOWN.add("/internal/admin/stores/search");
        ResponseEntity<JsonNode> down = get("/api/admin/sellers", ADMIN, TestUserRole.ADMIN);
        assertThat(down.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(down.getBody().at("/error/code").asText()).isEqualTo("UPSTREAM_UNAVAILABLE");
        assertThat(down.getBody().toString()).doesNotContain("store-service").doesNotContain("Exception");
    }

    @Test
    void anEmptyPageAsksNothingMore() {
        get("/api/admin/sellers?storeIds=not-an-id", ADMIN, TestUserRole.ADMIN);
        assertThat(calls("/internal/users/batch")).isZero();
        assertThat(calls("/internal/admin/product-counts")).isZero();
    }

    // ------------------------------------------------------------------ security

    @Test
    void onlyAnAdminGetsIn() {
        for (String path : new String[] {"/api/admin/overview", "/api/v1/admin/overview", "/api/admin/sellers",
            "/api/v1/admin/sellers"}) {
            assertThat(get(path, SELLER, TestUserRole.SELLER).getStatusCode()).as(path).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(http.getForEntity(path, JsonNode.class).getStatusCode()).as(path)
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        assertThat(calls("/internal/admin/user-stats")).isZero();
        assertThat(http.exchange("/api/admin/settings", HttpMethod.PUT, new HttpEntity<>(Map.of(), bearer(ADMIN,
                TestUserRole.ADMIN)), JsonNode.class).getStatusCode()).as("not built yet")
                .isIn(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND);
    }

    // ------------------------------------------------------------------ helpers

    private ResponseEntity<JsonNode> get(String path, UUID user, TestUserRole role) {
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(bearer(user, role)), JsonNode.class);
    }

    private static HttpHeaders bearer(UUID user, TestUserRole role) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestJwtFactory.token(new TestUserFixture(user, role, 1)));
        return headers;
    }

    private static int calls(String path) {
        AtomicInteger count = CALLS.get(path);
        return count == null ? 0 : count.get();
    }

    private static void respond(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        CALLS.computeIfAbsent(path, key -> new AtomicInteger()).incrementAndGet();
        if (exchange.getRequestHeaders().getFirst(ServiceTokens.HEADER) == null) {
            MISSING_TOKENS.incrementAndGet();
        }
        if (exchange.getRequestURI().getRawQuery() != null) {
            QUERIES.put(path, java.net.URLDecoder.decode(exchange.getRequestURI().getRawQuery(), StandardCharsets.UTF_8));
        }
        byte[] request = exchange.getRequestBody().readAllBytes();
        if (request.length > 0) {
            BODIES.put(path, JSON.readTree(request));
        }
        if (DOWN.contains(path)) {
            send(exchange, 500, "{\"error\":{\"code\":\"INTERNAL_ERROR\"}}");
            return;
        }
        String body = switch (path) {
            case "/internal/admin/user-stats" -> "{\"sellerAccounts\":10,\"sellersSince\":2,\"suspendedSellers\":1,"
                    + "\"buyerAccounts\":40,\"buyersSince\":5}";
            case "/internal/admin/store-stats" -> "{\"stores\":9,\"storesSince\":2,\"onboarded\":8,\"verified\":3,"
                    + "\"pendingApplications\":2,\"billing\":{\"paying\":3,\"expiring\":1,\"lapsed\":2,\"free\":3,"
                    + "\"standard\":3,\"premium\":1},\"storesPerMonth\":[{\"month\":\"2026-09\",\"count\":1},"
                    + "{\"month\":\"2026-11\",\"count\":2}],\"expiringSoon\":[{\"storeId\":\"" + SILK + "\","
                    + "\"storeName\":\"Angkor Silk\",\"slug\":\"angkor-silk\",\"plan\":\"PREMIUM\","
                    + "\"expiresAt\":\"2026-11-18T00:00:00Z\"}]}";
            case "/internal/admin/subscription-stats" -> "{\"allTime\":100.5,\"thisMonth\":41,\"pendingPayments\":1,"
                    + "\"failedThisMonth\":2,\"perMonth\":[{\"month\":\"2026-11\",\"total\":41.00,\"count\":2}],"
                    + "\"prices\":{\"STANDARD\":12.00,\"PREMIUM\":29.00}}";
            case "/internal/admin/slide-stats" -> "{\"pending\":4,\"live\":6}";
            case "/internal/users/ids" -> "{\"ids\":[\"" + SILK_OWNER + "\"]}";
            case "/internal/users/batch" -> "{\"users\":[{\"id\":\"" + SILK_OWNER + "\",\"name\":\"Dara\","
                    + "\"email\":\"silk@example.dev\",\"phone\":null,\"role\":\"SELLER\",\"status\":\"ACTIVE\","
                    + "\"createdAt\":\"2026-01-02T03:04:05Z\"}]}";
            case "/internal/admin/stores/search" -> storePage(BODIES.get(path));
            case "/internal/admin/subscription-stats/by-store" -> "{\"stores\":[{\"storeId\":\"" + SILK + "\","
                    + "\"totalPaid\":58.00,\"paidCount\":2,\"lastPaidAt\":\"2026-11-01T00:00:00Z\","
                    + "\"lastAttemptStatus\":\"PAID\",\"lastAttemptAt\":\"2026-11-01T00:00:00Z\"}],"
                    + "\"prices\":{\"STANDARD\":12.00,\"PREMIUM\":29.00}}";
            case "/internal/admin/product-counts" -> "{\"counts\":[{\"storeId\":\"" + SILK + "\",\"count\":7}]}";
            default -> null;
        };
        if (body == null) {
            send(exchange, 404, "{}");
        } else {
            send(exchange, 200, body);
        }
    }

    private static String storePage(JsonNode search) {
        if (search != null && search.path("includeIds").isArray() && search.path("includeIds").isEmpty()) {
            return "{\"stores\":[],\"total\":0}";
        }
        return "{\"stores\":[{\"id\":\"" + SILK + "\",\"name\":\"Angkor Silk\",\"slug\":\"angkor-silk\","
                + "\"category\":\"Weaving\",\"location\":\"Siem Reap\",\"createdAt\":\"2026-03-01T00:00:00Z\","
                + "\"onboardingStatus\":\"COMPLETED\",\"verificationStatus\":\"VERIFIED\",\"ownerId\":\"" + SILK_OWNER
                + "\",\"plan\":\"PREMIUM\",\"planExpiresAt\":\"2027-01-01T00:00:00Z\",\"billingStatus\":\"paying\"},"
                + "{\"id\":\"" + CLAY + "\",\"name\":\"Kampot Clay\",\"slug\":\"kampot-clay\",\"category\":null,"
                + "\"location\":null,\"createdAt\":\"2026-02-01T00:00:00Z\",\"onboardingStatus\":\"PENDING\","
                + "\"verificationStatus\":\"UNVERIFIED\",\"ownerId\":\"" + CLAY_OWNER + "\",\"plan\":\"STANDARD\","
                + "\"planExpiresAt\":\"2026-10-01T00:00:00Z\",\"billingStatus\":\"lapsed\"}],\"total\":2}";
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    /** A clock the test moves forward, so the 60 s overview cache can be tested without waiting. */
    static final class MutableClock extends Clock {

        private volatile Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration step) {
            now = now.plus(step);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
