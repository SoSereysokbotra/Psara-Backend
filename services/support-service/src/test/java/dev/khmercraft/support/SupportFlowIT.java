package dev.khmercraft.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.support.service.SupportEvents;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.contract.EventContract;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/**
 * P12 support-service end to end with store-service stubbed: seller cases (STORE-13, STORE-14), buyer cases
 * (SUPPORT-1), the admin status machine and queue (SUPPORT-2, SUPPORT-4), replies by role (SUPPORT-3), the
 * cross-tenant 404s (A-7) and the published events.
 */
class SupportFlowIT extends AbstractIntegrationTest {

    private static final UUID SELLER_A = UUID.fromString("018f0000-0000-7000-8000-000000000c11");
    private static final UUID SELLER_B = UUID.fromString("018f0000-0000-7000-8000-000000000c12");
    private static final UUID BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000b01");
    private static final UUID ADMIN = UUID.fromString("018f0000-0000-7000-8000-0000000000a1");
    private static final UUID STORE_A = UUID.fromString("018f0000-0000-7000-8000-000000000ca1");
    private static final UUID STORE_B = UUID.fromString("018f0000-0000-7000-8000-000000000cb1");
    private static final UUID UNKNOWN_STORE = UUID.fromString("018f0000-0000-7000-8000-000000000cff");
    private static final UUID ORDER = UUID.fromString("018f0000-0000-7000-8000-000000000e01");
    /** Friday 25 December 2026, 10:00 in Phnom Penh. */
    private static final Instant MORNING = Instant.parse("2026-12-25T03:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final MutableClock CLOCK = new MutableClock();
    private static final Map<UUID, TestUserRole> ROLES = Map.of(
            SELLER_A, TestUserRole.SELLER, SELLER_B, TestUserRole.SELLER, BUYER, TestUserRole.BUYER, ADMIN, TestUserRole.ADMIN);
    private static HttpServer stubServer;

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        if (stubServer == null) {
            stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stubServer.setExecutor(Executors.newCachedThreadPool());
            stubServer.createContext("/internal/stores/", SupportFlowIT::store);
            stubServer.start();
        }
        registry.add("khmercraft.support.store-service-uri", () -> "http://127.0.0.1:" + stubServer.getAddress().getPort());
    }

    @AfterAll
    static void stopStub() {
        if (stubServer != null) {
            stubServer.stop(0);
            stubServer = null;
        }
    }

    @TestConfiguration
    static class ClockConfiguration {
        @Bean
        @Primary
        Clock testClock() {
            return CLOCK;
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    private RestClient client;

    @BeforeEach
    void setUp() {
        CLOCK.set(MORNING);
        for (String table : List.of("support_messages", "support_cases", "outbox_events", "processed_events")) {
            jdbc.update("DELETE FROM " + table);
        }
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .defaultStatusHandler(status -> true, (request, response) -> { })
                .build();
    }

    // ------------------------------------------------------------------ seller

    @Test
    @DisplayName("STORE-13: a seller's case is numbered, OPEN, and starts its thread with the description")
    void sellerOpensACase() {
        ResponseEntity<JsonNode> created = post(a(""), SELLER_A,
                Map.of("subject", "  Payout is late  ", "description", "My payout for November has not arrived."));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode body = created.getBody();
        assertThat(body.path("caseNumber").asText()).matches("CASE-2026-\\d{4,}");
        assertThat(body.path("subject").asText()).isEqualTo("Payout is late");
        assertThat(body.path("category").asText()).as("legacy default").isEqualTo("OTHER");
        assertThat(body.path("priority").asText()).as("legacy default").isEqualTo("MEDIUM");
        assertThat(body.path("status").asText()).isEqualTo("OPEN");
        assertThat(body.path("storeId").asText()).isEqualTo(STORE_A.toString());
        assertThat(body.path("sellerUserId").asText()).isEqualTo(SELLER_A.toString());
        assertThat(body.has("buyerUserId")).isFalse();
        assertThat(body.has("_id")).isFalse();
        assertThat(body.path("createdAt").asText()).isEqualTo("2026-12-25T03:00:00.000Z");
        assertThat(body.path("messages")).hasSize(1);
        JsonNode first = body.path("messages").get(0);
        assertThat(first.path("senderRole").asText()).isEqualTo("SELLER");
        assertThat(first.path("senderName").asText()).isEqualTo("Store Owner");
        assertThat(first.path("text").asText()).isEqualTo("My payout for November has not arrived.");

        ResponseEntity<JsonNode> second = post(v1(""), SELLER_A, Map.of("subject", "Banner rejected",
                "category", "ADVERTISEMENT", "priority", "HIGH", "description", "Why?", "orderId", ORDER.toString()));
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getBody().path("category").asText()).isEqualTo("ADVERTISEMENT");
        assertThat(second.getBody().path("priority").asText()).isEqualTo("HIGH");
        assertThat(second.getBody().path("orderId").asText()).isEqualTo(ORDER.toString());
        assertThat(sequence(second)).as("numbered one after the other").isEqualTo(sequence(created) + 1);
    }

    @Test
    @DisplayName("STORE-13: concurrent cases never share a number")
    void concurrentCasesGetDistinctNumbers() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<ResponseEntity<JsonNode>>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                int n = i;
                futures.add(pool.submit(() -> post(a(""), SELLER_A, Map.of("subject", "Case " + n, "description", "d"))));
            }
            Set<String> numbers = new HashSet<>();
            for (Future<ResponseEntity<JsonNode>> future : futures) {
                ResponseEntity<JsonNode> response = future.get();
                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
                numbers.add(response.getBody().path("caseNumber").asText());
            }
            assertThat(numbers).hasSize(8);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("Legacy list: a bare array, newest activity first, filtered by status, cut only when paged")
    void sellerListsCases() {
        String older = id(post(a(""), SELLER_A, Map.of("subject", "Older", "description", "d")));
        CLOCK.set(MORNING.plusSeconds(60));
        String newer = id(post(a(""), SELLER_A, Map.of("subject", "Newer", "description", "d")));
        CLOCK.set(MORNING.plusSeconds(120));
        post(b(""), SELLER_B, Map.of("subject", "Other store", "description", "d"));

        ResponseEntity<JsonNode> listed = get(a(""), SELLER_A);
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listed.getBody().isArray()).isTrue();
        assertThat(ids(listed.getBody())).containsExactly(newer, older);
        assertThat(listed.getBody().get(0).path("messages")).as("each case with its thread").hasSize(1);

        CLOCK.set(MORNING.plusSeconds(180));
        assertThat(post(a("/" + older + "/reply"), SELLER_A, Map.of("text", "Any news?")).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ids(get(a(""), SELLER_A).getBody())).as("a reply is activity").containsExactly(older, newer);

        assertThat(ids(get(a("?status=IN_PROGRESS"), SELLER_A).getBody())).containsExactly(older);
        assertThat(ids(get(a("?status=OPEN"), SELLER_A).getBody())).containsExactly(newer);
        assertThat(ids(get(a("?page=2&limit=1"), SELLER_A).getBody())).as("legacy path, paged").containsExactly(newer);
        assertRefused(get(a("?status=SNOOZED"), SELLER_A), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertRefused(get(a("?page=0"), SELLER_A), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");

        ResponseEntity<JsonNode> page = get(v1("?limit=1"), SELLER_A);
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page.getBody().path("total").asLong()).isEqualTo(2);
        assertThat(page.getBody().path("page").asInt()).isEqualTo(1);
        assertThat(page.getBody().path("limit").asInt()).isEqualTo(1);
        assertThat(page.getBody().path("hasNext").asBoolean()).isTrue();
        assertThat(ids(page.getBody().path("items"))).containsExactly(older);
        assertThat(get(v1("?limit=500"), SELLER_A).getBody().path("limit").asInt()).as("capped").isEqualTo(100);
    }

    @Test
    @DisplayName("Validation: every problem of a new case is named, in both envelopes")
    void sellerCaseValidation() {
        ResponseEntity<JsonNode> legacy = post(a(""), SELLER_A,
                Map.of("subject", " ", "category", "COMPLAINT", "priority", "ASAP", "orderId", "order-1"));
        assertRefused(legacy, HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        JsonNode details = legacy.getBody().at("/error/details");
        assertThat(details.has("subject")).isTrue();
        assertThat(details.has("description")).isTrue();
        assertThat(details.has("category")).isTrue();
        assertThat(details.has("priority")).isTrue();
        assertThat(details.has("orderId")).isTrue();

        ResponseEntity<JsonNode> v1 = post(v1(""), SELLER_A, Map.of("subject", "x".repeat(201), "description", "d"));
        assertRefused(v1, HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertThat(v1.getHeaders().getContentType().toString()).contains("problem+json");
        assertRefused(post(a(""), SELLER_A, null), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertThat(count("SELECT count(*) FROM support_cases")).isZero();
    }

    @Test
    @DisplayName("A-7, BR-56: another seller's store, and another store's case, are not found")
    void crossTenant() {
        String caseOfB = id(post(b(""), SELLER_B, Map.of("subject", "B's case", "description", "d")));
        String caseOfA = id(post(a(""), SELLER_A, Map.of("subject", "A's case", "description", "d")));

        assertRefused(get(a(""), SELLER_B), HttpStatus.NOT_FOUND, "STORE_NOT_FOUND");
        assertRefused(get(v1(""), SELLER_B), HttpStatus.NOT_FOUND, "STORE_NOT_FOUND");
        assertRefused(post(a(""), SELLER_B, Map.of("subject", "s", "description", "d")), HttpStatus.NOT_FOUND, "STORE_NOT_FOUND");
        assertRefused(post(a("/" + caseOfA + "/reply"), SELLER_B, Map.of("text", "hi")), HttpStatus.NOT_FOUND,
                "STORE_NOT_FOUND");
        assertRefused(post(a("/" + caseOfB + "/reply"), SELLER_A, Map.of("text", "hi")), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertRefused(post(v1("/" + caseOfB + "/reply"), SELLER_A, Map.of("message", "hi")), HttpStatus.NOT_FOUND,
                "NOT_FOUND");
        assertRefused(post(a("/" + UUID.randomUUID() + "/reply"), SELLER_A, Map.of("text", "hi")), HttpStatus.NOT_FOUND,
                "NOT_FOUND");
        assertRefused(post(a("/not-a-uuid/reply"), SELLER_A, Map.of("text", "hi")), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertRefused(get("/api/sellers/my-stores/" + UNKNOWN_STORE + "/support-cases", SELLER_A), HttpStatus.NOT_FOUND,
                "STORE_NOT_FOUND");
        assertRefused(get("/api/sellers/my-stores/not-a-uuid/support-cases", SELLER_A), HttpStatus.NOT_FOUND,
                "STORE_NOT_FOUND");
        assertThat(ids(get(b(""), SELLER_B).getBody())).containsExactly(caseOfB);
        assertThat(count("SELECT count(*) FROM support_messages")).as("nothing was added").isEqualTo(2);
        assertThat(client.get().uri(a("")).retrieve().toEntity(JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ------------------------------------------------------------------ replies

    @Test
    @DisplayName("SUPPORT-3, STORE-14: replies carry their writer's role; a closed case takes none")
    void replies() {
        String caseId = id(post(a(""), SELLER_A, Map.of("subject", "Order stuck", "category", "ORDER", "description", "d")));

        CLOCK.set(MORNING.plusSeconds(60));
        ResponseEntity<JsonNode> legacy = post(a("/" + caseId + "/reply"), SELLER_A, Map.of("text", "Still waiting"));
        assertThat(legacy.getStatusCode()).as("legacy status").isEqualTo(HttpStatus.OK);
        assertThat(legacy.getBody().path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(legacy.getBody().path("updatedAt").asText()).isEqualTo("2026-12-25T03:01:00.000Z");

        CLOCK.set(MORNING.plusSeconds(120));
        ResponseEntity<JsonNode> support = post(admin("/" + caseId + "/reply"), ADMIN, Map.of("message", "Can you send the order number?"));
        assertThat(support.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(support.getBody().path("status").asText()).isEqualTo("WAITING_FOR_SELLER");

        CLOCK.set(MORNING.plusSeconds(180));
        ResponseEntity<JsonNode> v1 = post(v1("/" + caseId + "/reply"), SELLER_A, Map.of("message", "KC-261225-ABC123"));
        assertThat(v1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(v1.getBody().path("status").asText()).isEqualTo("IN_PROGRESS");
        JsonNode thread = v1.getBody().path("messages");
        assertThat(thread).hasSize(4);
        List<String> roles = new ArrayList<>();
        List<String> names = new ArrayList<>();
        thread.forEach(message -> {
            roles.add(message.path("senderRole").asText());
            names.add(message.path("senderName").asText());
        });
        assertThat(roles).containsExactly("SELLER", "SELLER", "ADMIN", "SELLER");
        assertThat(names).containsExactly("Store Owner", "Store Owner", "Psara Support", "Store Owner");
        assertThat(thread.get(3).path("text").asText()).isEqualTo("KC-261225-ABC123");

        assertRefused(post(a("/" + caseId + "/reply"), SELLER_A, Map.of("text", "   ")), HttpStatus.UNPROCESSABLE_ENTITY,
                "VALIDATION_ERROR");
        assertRefused(post(admin("/" + caseId + "/reply"), ADMIN, Map.of()), HttpStatus.UNPROCESSABLE_ENTITY,
                "VALIDATION_ERROR");

        assertThat(patch(admin("/" + caseId), ADMIN, Map.of("status", "CLOSED")).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertRefused(post(a("/" + caseId + "/reply"), SELLER_A, Map.of("text", "Hello?")), HttpStatus.CONFLICT, "CASE_CLOSED");
        assertRefused(post(v1("/" + caseId + "/reply"), SELLER_A, Map.of("message", "Hello?")), HttpStatus.CONFLICT,
                "CASE_CLOSED");
        assertRefused(post(admin("/" + caseId + "/reply"), ADMIN, Map.of("message", "Hello?")), HttpStatus.CONFLICT,
                "CASE_CLOSED");
        assertThat(count("SELECT count(*) FROM support_messages")).isEqualTo(4);
    }

    // ------------------------------------------------------------------ buyer

    @Test
    @DisplayName("SUPPORT-1: a buyer's case is the store's: its seller and the admins see it, other sellers do not")
    void buyerOpensACase() {
        ResponseEntity<JsonNode> created = post("/api/support-cases", BUYER, Map.of("storeId", STORE_A.toString(),
                "subject", "Damaged krama", "category", "ORDER", "description", "It arrived torn.", "orderId", ORDER.toString()));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode body = created.getBody();
        String caseId = body.path("id").asText();
        assertThat(body.path("buyerUserId").asText()).isEqualTo(BUYER.toString());
        assertThat(body.path("sellerUserId").asText()).as("the store's owner").isEqualTo(SELLER_A.toString());
        assertThat(body.path("storeId").asText()).isEqualTo(STORE_A.toString());
        assertThat(body.path("status").asText()).isEqualTo("OPEN");
        assertThat(body.at("/messages/0/senderRole").asText()).isEqualTo("BUYER");
        assertThat(body.at("/messages/0/senderName").asText()).isEqualTo("Customer");

        assertThat(ids(get(a(""), SELLER_A).getBody())).containsExactly(caseId);
        assertThat(ids(get(b(""), SELLER_B).getBody())).isEmpty();
        assertRefused(get(a(""), SELLER_B), HttpStatus.NOT_FOUND, "STORE_NOT_FOUND");
        assertThat(ids(get(admin(""), ADMIN).getBody().path("items"))).containsExactly(caseId);

        ResponseEntity<JsonNode> answered = post(a("/" + caseId + "/reply"), SELLER_A, Map.of("text", "Sorry, a new one is on its way."));
        assertThat(answered.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(answered.getBody().path("messages")).hasSize(2);

        assertThat(post("/api/v1/support-cases", BUYER, Map.of("storeId", STORE_B.toString(), "subject", "s",
                "description", "d")).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertRefused(post("/api/support-cases", BUYER, Map.of("storeId", UNKNOWN_STORE.toString(), "subject", "s",
                "description", "d")), HttpStatus.NOT_FOUND, "STORE_NOT_FOUND");
        ResponseEntity<JsonNode> invalid = post("/api/support-cases", BUYER, Map.of("subject", "s"));
        assertRefused(invalid, HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertThat(invalid.getBody().at("/error/details").has("storeId")).isTrue();
        assertRefused(post("/api/v1/support-cases", BUYER, Map.of("storeId", "store-a", "subject", "s", "description", "d")),
                HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
    }

    // ------------------------------------------------------------------ admin

    @Test
    @DisplayName("SUPPORT-2, SUPPORT-4: the admin status machine, its resolution, and an unknown case")
    void adminMovesCases() {
        String caseId = id(post(a(""), SELLER_A, Map.of("subject", "Listing hidden", "category", "MODERATION", "description", "d")));

        ResponseEntity<JsonNode> waiting = patch(admin("/" + caseId), ADMIN, Map.of("status", "WAITING_FOR_SELLER"));
        assertThat(waiting.getStatusCode()).as("OPEN → WAITING_FOR_SELLER").isEqualTo(HttpStatus.OK);
        assertThat(waiting.getBody().path("status").asText()).isEqualTo("WAITING_FOR_SELLER");
        assertRefused(patch(admin("/" + caseId), ADMIN, Map.of("status", "WAITING_FOR_SELLER")), HttpStatus.CONFLICT,
                "ALREADY_IN_STATUS");
        assertRefused(patch(admin("/" + caseId), ADMIN, Map.of("status", "OPEN")), HttpStatus.CONFLICT, "ILLEGAL_TRANSITION");
        assertRefused(patch(admin("/" + caseId), ADMIN, Map.of("status", "IN_PROGRESS", "resolution", "early")),
                HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");

        CLOCK.set(MORNING.plusSeconds(300));
        ResponseEntity<JsonNode> resolved = patch(v1Admin("/" + caseId), ADMIN,
                Map.of("status", "RESOLVED", "resolution", "The listing is visible again."));
        assertThat(resolved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resolved.getBody().path("resolution").asText()).isEqualTo("The listing is visible again.");
        assertThat(resolved.getBody().path("resolvedBy").asText()).isEqualTo(ADMIN.toString());
        assertThat(resolved.getBody().path("resolvedAt").asText()).isEqualTo("2026-12-25T03:05:00.000Z");

        ResponseEntity<JsonNode> reopened = patch(admin("/" + caseId), ADMIN, Map.of("status", "IN_PROGRESS"));
        assertThat(reopened.getBody().path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(reopened.getBody().has("resolution")).as("reopening clears it").isFalse();
        assertThat(reopened.getBody().has("resolvedAt")).isFalse();

        CLOCK.set(MORNING.plusSeconds(600));
        ResponseEntity<JsonNode> closed = patch(admin("/" + caseId), ADMIN, Map.of("status", "CLOSED"));
        assertThat(closed.getBody().path("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.getBody().path("resolvedAt").asText()).isEqualTo("2026-12-25T03:10:00.000Z");
        assertThat(closed.getBody().has("resolution")).isFalse();
        for (String to : List.of("OPEN", "IN_PROGRESS", "WAITING_FOR_SELLER", "RESOLVED", "DRAFT")) {
            assertRefused(patch(admin("/" + caseId), ADMIN, Map.of("status", to)), HttpStatus.CONFLICT, "ILLEGAL_TRANSITION");
        }

        // SUPPORT-4 and validation.
        assertRefused(patch(admin("/" + UUID.randomUUID()), ADMIN, Map.of("status", "CLOSED")), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertRefused(patch(v1Admin("/" + UUID.randomUUID()), ADMIN, Map.of("status", "CLOSED")), HttpStatus.NOT_FOUND,
                "NOT_FOUND");
        assertRefused(patch(admin("/not-a-uuid"), ADMIN, Map.of("status", "CLOSED")), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertRefused(post(admin("/" + UUID.randomUUID() + "/reply"), ADMIN, Map.of("message", "hi")), HttpStatus.NOT_FOUND,
                "NOT_FOUND");
        assertRefused(patch(admin("/" + caseId), ADMIN, Map.of("status", "SNOOZED")), HttpStatus.UNPROCESSABLE_ENTITY,
                "VALIDATION_ERROR");
        assertRefused(patch(admin("/" + caseId), ADMIN, Map.of()), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
    }

    @Test
    @DisplayName("The admin queue: every store's cases, filtered and paged; ADMIN only")
    void adminQueue() {
        String a1 = id(post(a(""), SELLER_A, Map.of("subject", "A1", "description", "d")));
        CLOCK.set(MORNING.plusSeconds(60));
        String b1 = id(post(b(""), SELLER_B, Map.of("subject", "B1", "description", "d")));
        CLOCK.set(MORNING.plusSeconds(120));
        String a2 = id(post(a(""), SELLER_A, Map.of("subject", "A2", "description", "d")));
        patch(admin("/" + a1), ADMIN, Map.of("status", "RESOLVED"));

        JsonNode all = get(admin(""), ADMIN).getBody();
        assertThat(all.path("total").asLong()).isEqualTo(3);
        assertThat(ids(all.path("items"))).as("resolving a1 is activity").containsExactly(a2, a1, b1);
        assertThat(ids(get(admin("?status=RESOLVED"), ADMIN).getBody().path("items"))).containsExactly(a1);
        assertThat(ids(get(v1Admin("?storeId=" + STORE_A), ADMIN).getBody().path("items"))).containsExactly(a2, a1);
        assertThat(ids(get(admin("?storeId=" + STORE_A + "&status=OPEN"), ADMIN).getBody().path("items"))).containsExactly(a2);
        JsonNode second = get(admin("?page=2&limit=2"), ADMIN).getBody();
        assertThat(ids(second.path("items"))).containsExactly(b1);
        assertThat(second.path("hasNext").asBoolean()).isFalse();
        assertRefused(get(admin("?storeId=nope"), ADMIN), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertRefused(get(admin("?limit=0"), ADMIN), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");

        for (UUID notAdmin : List.of(SELLER_A, BUYER)) {
            assertThat(get(admin(""), notAdmin).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(patch(admin("/" + a2), notAdmin, Map.of("status", "CLOSED")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(post(v1Admin("/" + a2 + "/reply"), notAdmin, Map.of("message", "x")).getStatusCode())
                    .isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    // ------------------------------------------------------------------ events

    @Test
    @DisplayName("A-14: opening, each reply and the first settling are published through the outbox")
    void eventsAreWrittenToTheOutbox() {
        String sellerCase = id(post(a(""), SELLER_A, Map.of("subject", "Billing", "priority", "URGENT", "description", "d")));
        CLOCK.set(MORNING.plusSeconds(1));
        String buyerCase = id(post("/api/support-cases", BUYER, Map.of("storeId", STORE_B.toString(), "subject", "Late",
                "description", "d")));
        CLOCK.set(MORNING.plusSeconds(2));
        post(admin("/" + sellerCase + "/reply"), ADMIN, Map.of("message", "x".repeat(300)));
        CLOCK.set(MORNING.plusSeconds(3));
        patch(admin("/" + sellerCase), ADMIN, Map.of("status", "RESOLVED", "resolution", "Refunded"));
        CLOCK.set(MORNING.plusSeconds(4));
        patch(admin("/" + sellerCase), ADMIN, Map.of("status", "CLOSED"));
        CLOCK.set(MORNING.plusSeconds(5));
        patch(admin("/" + buyerCase), ADMIN, Map.of("status", "CLOSED"));

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT event_type, payload::text AS payload FROM outbox_events ORDER BY occurred_at, id");
        List<String> types = rows.stream().map(row -> (String) row.get("event_type")).toList();
        assertThat(types).containsExactly(SupportEvents.CASE_OPENED, SupportEvents.CASE_OPENED, SupportEvents.MESSAGE_ADDED,
                SupportEvents.CASE_RESOLVED, SupportEvents.CASE_RESOLVED);
        JsonNode sellerOpened = data(rows.get(0));
        assertThat(sellerOpened.path("caseId").asText()).isEqualTo(sellerCase);
        assertThat(sellerOpened.path("storeId").asText()).isEqualTo(STORE_A.toString());
        assertThat(sellerOpened.path("priority").asText()).isEqualTo("URGENT");
        assertThat(sellerOpened.has("buyerId")).isFalse();
        assertThat(data(rows.get(1)).path("buyerId").asText()).isEqualTo(BUYER.toString());
        JsonNode added = data(rows.get(2));
        assertThat(added.path("senderRole").asText()).isEqualTo("ADMIN");
        assertThat(added.path("preview").asText()).hasSize(120).endsWith("…");
        JsonNode resolved = data(rows.get(3));
        assertThat(resolved.path("resolution").asText()).isEqualTo("Refunded");
        assertThat(resolved.path("resolvedBy").asText()).isEqualTo(ADMIN.toString());
        assertThat(data(rows.get(4)).has("resolution")).as("closed without a resolution").isFalse();
    }

    @Test
    void theDocumentedEventsAreTheOnesPublished() {
        EventContract contract = EventContract.load();
        Set<String> documented = new TreeSet<>();
        documented.addAll(contract.typesReceivedBy("support-service"));
        documented.addAll(contract.typesSentBy("support-service"));
        assertThat(EventContract.typesNamedIn(Path.of("src/main/java"))).isEqualTo(documented);
        for (String type : documented) {
            contract.examples(type).forEach(example -> assertThat(contract.violations(example.toString())).as(type).isEmpty());
        }
    }

    // ------------------------------------------------------------------ helpers

    private static JsonNode data(Map<String, Object> row) {
        try {
            JsonNode payload = JSON.readTree((String) row.get("payload"));
            return payload.has("data") ? payload.path("data") : payload;
        } catch (IOException broken) {
            throw new IllegalStateException(broken);
        }
    }

    private static long sequence(ResponseEntity<JsonNode> response) {
        String number = response.getBody().path("caseNumber").asText();
        return Long.parseLong(number.substring(number.lastIndexOf('-') + 1));
    }

    private static String id(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode()).as(String.valueOf(response.getBody())).isEqualTo(HttpStatus.CREATED);
        return response.getBody().path("id").asText();
    }

    private static List<String> ids(JsonNode cases) {
        List<String> ids = new ArrayList<>();
        cases.forEach(c -> ids.add(c.path("id").asText()));
        return ids;
    }

    private static String a(String path) {
        return "/api/sellers/my-stores/" + STORE_A + "/support-cases" + path;
    }

    private static String b(String path) {
        return "/api/sellers/my-stores/" + STORE_B + "/support-cases" + path;
    }

    private static String v1(String path) {
        return "/api/v1/sellers/my-stores/" + STORE_A + "/support-cases" + path;
    }

    private static String admin(String path) {
        return "/api/admin/support-cases" + path;
    }

    private static String v1Admin(String path) {
        return "/api/v1/admin/support-cases" + path;
    }

    private static void assertRefused(ResponseEntity<JsonNode> response, HttpStatus status, String code) {
        assertThat(response.getStatusCode()).as(String.valueOf(response.getBody())).isEqualTo(status);
        assertThat(code(response)).isEqualTo(code);
    }

    private static String code(ResponseEntity<JsonNode> response) {
        JsonNode body = response.getBody();
        return body.has("error") ? body.at("/error/code").asText() : body.path("code").asText();
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private ResponseEntity<JsonNode> get(String path, UUID user) {
        return exchange(HttpMethod.GET, path, user, null);
    }

    private ResponseEntity<JsonNode> post(String path, UUID user, Object body) {
        return exchange(HttpMethod.POST, path, user, body);
    }

    private ResponseEntity<JsonNode> patch(String path, UUID user, Object body) {
        return exchange(HttpMethod.PATCH, path, user, body);
    }

    private ResponseEntity<JsonNode> exchange(HttpMethod method, String path, UUID user, Object body) {
        RestClient.RequestBodySpec request = client.method(method).uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestJwtFactory.token(new TestUserFixture(user, ROLES.get(user), 1)))
                .contentType(MediaType.APPLICATION_JSON);
        if (body != null) {
            request.body(body);
        }
        return request.retrieve().toEntity(JsonNode.class);
    }

    // ------------------------------------------------------------------ stubs

    private static void store(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String id = path.substring(path.lastIndexOf('/') + 1);
        if (STORE_A.toString().equals(id)) {
            send(exchange, 200, storeJson(STORE_A, "Angkor Silk Studio", SELLER_A));
        } else if (STORE_B.toString().equals(id)) {
            send(exchange, 200, storeJson(STORE_B, "Mekong Pottery", SELLER_B));
        } else {
            send(exchange, 404, "{}");
        }
    }

    private static String storeJson(UUID id, String name, UUID owner) {
        return "{\"id\":\"%s\",\"name\":\"%s\",\"slug\":\"s\",\"ownerId\":\"%s\"}".formatted(id, name, owner);
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    static final class MutableClock extends Clock {

        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.now());

        void set(Instant instant) {
            now.set(instant);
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
            return now.get();
        }
    }
}
