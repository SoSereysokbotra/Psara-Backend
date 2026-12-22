package dev.khmercraft.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.EventJson;
import dev.khmercraft.notification.consumer.DomainEventConsumer;
import dev.khmercraft.notification.consumer.EmailRequestedConsumer;
import dev.khmercraft.notification.domain.NotificationRules;
import dev.khmercraft.notification.mail.MailSendFailedException;
import dev.khmercraft.notification.mail.MailSender;
import dev.khmercraft.notification.service.NotificationDispatcher;
import dev.khmercraft.notification.service.NotificationStream;
import dev.khmercraft.notification.service.RenderedEmail;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.contract.EventContract;
import dev.khmercraft.test.fixture.TestUserFixture;
import dev.khmercraft.test.fixture.TestUserRole;
import dev.khmercraft.test.security.TestJwtFactory;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;

/**
 * P12 notification-service end to end, with auth-service and store-service stubbed: events become one in-app
 * notification per recipient (NOTIF-1, NOTIF-2), read marks are idempotent (NOTIF-3), email failure is isolated and
 * retried (NOTIF-4), the SSE stream resumes without duplicates, the legacy seller feed, and the cross-user 404s (A-7).
 */
@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class NotificationFlowIT extends AbstractIntegrationTest {

    private static final UUID BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000b01");
    private static final UUID OTHER_BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000b02");
    private static final UUID OWNER_A = UUID.fromString("018f0000-0000-7000-8000-000000000c11");
    private static final UUID OWNER_B = UUID.fromString("018f0000-0000-7000-8000-000000000c12");
    private static final UUID NO_MAIL = UUID.fromString("018f0000-0000-7000-8000-000000000c13");
    private static final UUID UNKNOWN_USER = UUID.fromString("018f0000-0000-7000-8000-000000000fff");
    private static final UUID STORE_A = UUID.fromString("018f0000-0000-7000-8000-000000000ca1");
    private static final UUID STORE_B = UUID.fromString("018f0000-0000-7000-8000-000000000cb1");
    private static final UUID STORE_NO_MAIL = UUID.fromString("018f0000-0000-7000-8000-000000000cc1");
    private static final UUID STORE_DOWN = UUID.fromString("018f0000-0000-7000-8000-000000000cd1");
    private static final UUID UNKNOWN_STORE = UUID.fromString("018f0000-0000-7000-8000-000000000cff");
    private static final UUID ORDER = UUID.fromString("018f0000-0000-7000-8000-000000000e01");
    private static final UUID CASE = UUID.fromString("018f0000-0000-7000-8000-0000000000c1");
    private static final Instant MORNING = Instant.parse("2026-12-25T03:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final MutableClock CLOCK = new MutableClock();
    private static final SwitchableMailSender MAIL = new SwitchableMailSender();
    private static final Map<UUID, TestUserRole> ROLES = Map.of(BUYER, TestUserRole.BUYER, OTHER_BUYER, TestUserRole.BUYER,
            OWNER_A, TestUserRole.SELLER, OWNER_B, TestUserRole.SELLER, NO_MAIL, TestUserRole.SELLER);
    private static final List<String> TABLES = List.of("notifications", "notification_dispatches", "notification_store_owners",
            "notification_orders", "notification_support_cases", "notification_preferences", "email_logs", "outbox_events",
            "processed_events");
    private static HttpServer stubServer;

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        if (stubServer == null) {
            stubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stubServer.setExecutor(Executors.newCachedThreadPool());
            stubServer.createContext("/internal/stores/", NotificationFlowIT::store);
            stubServer.createContext("/internal/users/", NotificationFlowIT::user);
            stubServer.start();
        }
        String stub = "http://127.0.0.1:" + stubServer.getAddress().getPort();
        registry.add("khmercraft.notification.store-service-uri", () -> stub);
        registry.add("khmercraft.notification.auth-service-uri", () -> stub);
        registry.add("spring.flyway.schemas", () -> "notification");
        registry.add("spring.flyway.default-schema", () -> "notification");
        registry.add("spring.flyway.create-schemas", () -> true);
    }

    @AfterAll
    static void stopStub() {
        if (stubServer != null) {
            stubServer.stop(0);
            stubServer = null;
        }
    }

    @TestConfiguration
    static class TestBeans {
        @Bean
        @Primary
        Clock testClock() {
            return CLOCK;
        }

        @Bean
        @Primary
        MailSender switchableMailSender() {
            return MAIL;
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DomainEventConsumer consumer;

    @Autowired
    private NotificationDispatcher dispatcher;

    @Autowired
    private EmailRequestedConsumer emailRequests;

    @Autowired
    private NotificationStream stream;

    private RestClient client;
    private final List<SseReader> readers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        CLOCK.set(MORNING);
        MAIL.reset();
        TABLES.forEach(table -> jdbc.update("DELETE FROM " + table));
        client = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory())
                .defaultStatusHandler(status -> true, (request, response) -> { })
                .build();
    }

    @AfterEach
    void closeStreams() {
        readers.forEach(SseReader::close);
        // The server notices a client that left on its next write.
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            stream.heartbeat();
            assertThat(stream.openStreams()).isZero();
        });
    }

    // ------------------------------------------------------------------ NOTIF-1, NOTIF-2

    @Test
    @DisplayName("NOTIF-1: order.placed writes one notification for the buyer, announces it, and emails order-placed")
    void orderPlacedNotifiesTheBuyer() {
        UUID event = consume("order.placed.v1", orderPlaced());

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM notifications");
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.get("user_id")).isEqualTo(BUYER);
            assertThat(row.get("type")).isEqualTo("order.placed.v1");
            assertThat(row.get("title")).isEqualTo("Order placed");
            assertThat(row.get("body")).isEqualTo("Your order ORD-2026-0001 for $25.50 has been placed.");
            assertThat(row.get("source_event_id")).isEqualTo(event);
        });
        List<Map<String, Object>> outbox = jdbc.queryForList("SELECT * FROM outbox_events");
        assertThat(outbox).singleElement().satisfies(row -> {
            assertThat(row.get("event_type")).isEqualTo("notification.created.v1");
            JsonNode data = data(row);
            assertThat(data.path("userId").asText()).isEqualTo(BUYER.toString());
            assertThat(data.path("notificationId").asText()).isEqualTo(rows.getFirst().get("id").toString());
            assertThat(data.path("type").asText()).isEqualTo("order.placed.v1");
            assertThat(data.has("body")).isFalse();
        });
        assertThat(count("SELECT count(*) FROM notification_dispatches WHERE status = 'PENDING' AND user_id = '" + BUYER
                + "' AND NOT in_app_pending AND email_template = 'order-placed'")).isEqualTo(1);
        assertThat(MAIL.sent()).as("no remote call inside the consumer transaction (A-6)").isEmpty();

        assertThat(dispatcher.dispatchDue()).isEqualTo(1);

        assertThat(MAIL.sent()).singleElement().satisfies(mail -> {
            assertThat(mail.to()).isEqualTo("buyer@example.com");
            assertThat(mail.subject()).contains("ORD-2026-0001");
            assertThat(mail.text()).contains("Sophea").contains("$25.50").doesNotContain("${");
        });
        assertThat(count("SELECT count(*) FROM email_logs WHERE template_code = 'order-placed' AND status = 'sent'"))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM notification_dispatches WHERE status = 'DONE'")).isEqualTo(1);
        assertThat(dispatcher.dispatchDue()).as("nothing left").isZero();

        JsonNode page = get("/api/notifications", BUYER).getBody();
        assertThat(page.path("notifications")).hasSize(1);
        JsonNode first = page.path("notifications").get(0);
        assertThat(first.path("title").asText()).isEqualTo("Order placed");
        assertThat(first.path("data").path("orderNumber").asText()).isEqualTo("ORD-2026-0001");
        assertThat(first.path("readAt").isNull()).isTrue();
        assertThat(first.path("createdAt").asText()).startsWith("2026-12-25T03:00:00");
        assertThat(page.path("unreadCount").asLong()).isEqualTo(1);
    }

    @Test
    @DisplayName("NOTIF-2: the same event delivered twice notifies and emails once")
    void duplicateEventNotifiesOnce() {
        UUID event = UUID.randomUUID();
        consumer.consume(message(event, "order.placed.v1", orderPlaced()));
        consumer.consume(message(event, "order.placed.v1", orderPlaced()));

        assertThat(count("SELECT count(*) FROM notifications")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM notification_dispatches")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM outbox_events")).isEqualTo(1);
        dispatcher.dispatchDue();
        assertThat(MAIL.sent()).hasSize(1);
    }

    @Test
    void laterOrderEventsReachTheRememberedBuyer() {
        consume("order.placed.v1", orderPlaced());
        consume("order.status.changed.v1", Map.of("orderId", ORDER.toString(), "orderNumber", "ORD-2026-0001",
                "fromStatus", "CONFIRMED", "toStatus", "SHIPPED", "actor", "SELLER", "occurredAt", MORNING.toString()));
        consume("payment.refunded.v1", Map.of("paymentId", UUID.randomUUID().toString(), "orderId", ORDER.toString(),
                "amount", "25.50", "refundedAt", MORNING.toString()));
        consume("order.status.changed.v1", Map.of("orderId", UUID.randomUUID().toString(), "orderNumber", "ORD-X",
                "fromStatus", "PENDING", "toStatus", "SHIPPED", "actor", "SELLER", "occurredAt", MORNING.toString()));

        assertThat(jdbc.queryForList("SELECT title FROM notifications WHERE user_id = ? ORDER BY title", String.class, BUYER))
                .containsExactly("Order placed", "Order shipped", "Refund issued");
        assertThat(count("SELECT count(*) FROM notifications")).as("an order never seen notifies nobody").isEqualTo(3);
        assertThat(jdbc.queryForList("SELECT email_template FROM notification_dispatches ORDER BY email_template",
                String.class)).containsExactly("order-placed", "order-shipped");
    }

    @Test
    @DisplayName("A store owner not yet known is looked up by the dispatcher, outside the consumer transaction")
    void storeOwnerIsResolvedLater() {
        UUID event = consume("payout.paid.v1", Map.of("payoutId", UUID.randomUUID().toString(), "storeId", STORE_A.toString(),
                "amount", "120", "reference", "ABA-77", "paidAt", MORNING.toString()));

        assertThat(count("SELECT count(*) FROM notifications")).isZero();
        assertThat(count("SELECT count(*) FROM notification_dispatches WHERE in_app_pending AND user_id IS NULL")).isEqualTo(1);

        dispatcher.dispatchDue();

        assertThat(jdbc.queryForList("SELECT * FROM notifications")).singleElement().satisfies(row -> {
            assertThat(row.get("user_id")).isEqualTo(OWNER_A);
            assertThat(row.get("source_event_id")).isEqualTo(event);
            assertThat(row.get("body")).isEqualTo("$120.00 was paid to your payout account (reference ABA-77).");
        });
        assertThat(MAIL.sent()).singleElement().satisfies(mail -> {
            assertThat(mail.to()).isEqualTo("owner-a@example.com");
            assertThat(mail.text()).contains("ABA-77").contains("Dara");
        });
        assertThat(jdbc.queryForObject("SELECT owner_id FROM notification_store_owners WHERE store_id = ?", UUID.class,
                STORE_A)).isEqualTo(OWNER_A);
        assertThat(count("SELECT count(*) FROM notification_dispatches WHERE status = 'DONE' AND NOT in_app_pending"))
                .isEqualTo(1);

        consume("slide.approved.v1", Map.of("slideId", UUID.randomUUID().toString(), "storeId", STORE_A.toString(),
                "startDate", "2027-01-01", "endDate", "2027-01-07", "totalPrice", "10"));
        assertThat(count("SELECT count(*) FROM notifications WHERE user_id = '" + OWNER_A + "'"))
                .as("a known owner is notified at once").isEqualTo(2);
        assertThat(count("SELECT count(*) FROM notification_dispatches")).as("no email, no dispatch").isEqualTo(1);
    }

    @Test
    void storeUpdatesAndSupportCasesAreRemembered() {
        consume("store.updated.v1", Map.of("storeId", STORE_B.toString(), "ownerUserId", OWNER_B.toString(),
                "storeName", "Mekong Pottery", "slug", "mekong", "subscriptionPlan", "FREE", "verificationStatus", "APPROVED"));
        consume("store.updated.v1", Map.of("storeId", STORE_A.toString(), "storeName", "No owner given"));
        consume("support.case.opened.v1", Map.of("caseId", CASE.toString(), "storeId", STORE_B.toString(),
                "buyerId", BUYER.toString(), "subject", "Cracked bowl", "priority", "HIGH"));
        consume("support.message.added.v1", Map.of("caseId", CASE.toString(), "senderRole", "SELLER", "preview", "So sorry"));
        consume("support.case.resolved.v1", Map.of("caseId", CASE.toString(), "resolution", "Replaced",
                "resolvedBy", UUID.randomUUID().toString()));

        assertThat(jdbc.queryForList("SELECT title FROM notifications WHERE user_id = ? ORDER BY created_at, title",
                String.class, OWNER_B)).containsExactly("New support case", "Support case resolved");
        assertThat(jdbc.queryForList("SELECT title FROM notifications WHERE user_id = ? ORDER BY title", String.class, BUYER))
                .containsExactly("New reply on your support case", "Support case resolved");
        assertThat(jdbc.queryForObject("SELECT data ->> 'storeId' FROM notifications WHERE user_id = ? AND title LIKE 'New reply%'",
                String.class, BUYER)).isEqualTo(STORE_B.toString());
        assertThat(count("SELECT count(*) FROM notification_store_owners")).isEqualTo(1);
    }

    @Test
    void anUnknownStoreOrAddressClosesTheDispatch() {
        consume("payout.created.v1", Map.of("payoutId", UUID.randomUUID().toString(), "storeId", UNKNOWN_STORE.toString(),
                "amount", "1", "lineCount", 1));
        consume("payout.paid.v1", Map.of("payoutId", UUID.randomUUID().toString(), "storeId", STORE_NO_MAIL.toString(),
                "amount", "1", "paidAt", MORNING.toString()));
        consume("store.approved.v1", Map.of("applicationId", UUID.randomUUID().toString(),
                "userId", UNKNOWN_USER.toString(), "decision", "APPROVED"));

        dispatcher.dispatchDue();

        assertThat(jdbc.queryForList("SELECT last_error FROM notification_dispatches WHERE status = 'FAILED' ORDER BY last_error",
                String.class)).hasSize(3).satisfiesExactly(
                        error -> assertThat(error).isEqualTo("no address for user " + NO_MAIL),
                        error -> assertThat(error).isEqualTo("no address for user " + UNKNOWN_USER),
                        error -> assertThat(error).isEqualTo("unknown STORE_OWNER " + UNKNOWN_STORE));
        assertThat(count("SELECT count(*) FROM notifications WHERE user_id = '" + NO_MAIL + "'"))
                .as("in-app still written").isEqualTo(1);
        assertThat(MAIL.sent()).isEmpty();
    }

    @Test
    void aStoreServiceOutageIsRetried() {
        consume("payout.created.v1", Map.of("payoutId", UUID.randomUUID().toString(), "storeId", STORE_DOWN.toString(),
                "amount", "1", "lineCount", 1));

        dispatcher.dispatchDue();

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM notification_dispatches");
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(((Timestamp) row.get("next_attempt_at")).toInstant()).isEqualTo(MORNING.plusSeconds(30));
        assertThat((String) row.get("last_error")).contains("500");
    }

    // ------------------------------------------------------------------ NOTIF-4

    @Test
    @DisplayName("NOTIF-4: a failed email leaves the notification, is logged, backs off and is retried, then given up")
    void emailFailureIsIsolatedAndRetried() {
        MAIL.failing(true);
        consume("store.created.v1", Map.of("storeId", STORE_A.toString(), "ownerId", OWNER_A.toString(),
                "name", "Angkor Silk", "slug", "angkor-silk"));
        assertThat(count("SELECT count(*) FROM notifications")).as("in-app is not held back by email").isEqualTo(1);

        dispatcher.dispatchDue();

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM notification_dispatches");
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(1);
        assertThat(((Timestamp) row.get("next_attempt_at")).toInstant()).isEqualTo(MORNING.plusSeconds(30));
        assertThat((String) row.get("last_error")).contains("SMTP down");
        assertThat(count("SELECT count(*) FROM email_logs WHERE status = 'failed' AND template_code = 'seller-welcome'"))
                .isEqualTo(1);
        assertThat(dispatcher.dispatchDue()).as("not due yet").isZero();

        CLOCK.set(MORNING.plusSeconds(31));
        MAIL.failing(false);
        assertThat(dispatcher.dispatchDue()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM notification_dispatches", String.class)).isEqualTo("DONE");
        assertThat(MAIL.sent()).singleElement().satisfies(mail -> assertThat(mail.text()).contains("Angkor Silk"));
        assertThat(count("SELECT count(*) FROM email_logs WHERE status = 'sent'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM notifications")).as("a retry writes no second notification").isEqualTo(1);
    }

    @Test
    void anEmailThatKeepsFailingIsGivenUpAfterFiveAttempts() {
        MAIL.failing(true);
        consume("store.approved.v1", Map.of("applicationId", UUID.randomUUID().toString(), "userId", OWNER_A.toString(),
                "decision", "APPROVED"));
        Instant now = MORNING;
        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThat(dispatcher.dispatchDue()).as("attempt " + attempt).isEqualTo(1);
            now = now.plus(Duration.ofHours(1));
            CLOCK.set(now);
        }
        assertThat(jdbc.queryForMap("SELECT status, attempts FROM notification_dispatches"))
                .containsEntry("status", "FAILED").containsEntry("attempts", 5);
        assertThat(dispatcher.dispatchDue()).isZero();
        assertThat(count("SELECT count(*) FROM email_logs WHERE status = 'failed'")).isEqualTo(5);
    }

    // ------------------------------------------------------------------ list, read, read-all (NOTIF-3)

    @Test
    void listPagesNewestFirstAndFiltersUnread() {
        for (int i = 1; i <= 3; i++) {
            CLOCK.set(MORNING.plusSeconds(i));
            consume("review.replied.v1", Map.of("reviewId", UUID.randomUUID().toString(), "productId", "p" + i,
                    "storeId", STORE_A.toString(), "buyerId", BUYER.toString()));
        }
        consume("review.replied.v1", Map.of("reviewId", UUID.randomUUID().toString(), "productId", "x",
                "storeId", STORE_A.toString(), "buyerId", OTHER_BUYER.toString()));

        JsonNode first = get("/api/notifications?page=1&limit=2", BUYER).getBody();
        assertThat(first.path("notifications")).hasSize(2);
        assertThat(first.path("notifications").get(0).path("data").path("productId").asText()).isEqualTo("p3");
        assertThat(first.path("total").asLong()).isEqualTo(3);
        assertThat(first.path("totalPages").asLong()).isEqualTo(2);
        assertThat(first.path("page").asInt()).isEqualTo(1);
        assertThat(first.path("limit").asInt()).isEqualTo(2);
        JsonNode second = get("/api/v1/notifications?page=2&limit=2", BUYER).getBody();
        assertThat(second.path("notifications")).singleElement()
                .satisfies(n -> assertThat(n.path("data").path("productId").asText()).isEqualTo("p1"));

        String oldest = second.path("notifications").get(0).path("id").asText();
        patch("/api/notifications/" + oldest + "/read", BUYER);
        JsonNode unread = get("/api/notifications?unreadOnly=true", BUYER).getBody();
        assertThat(unread.path("total").asLong()).isEqualTo(2);
        assertThat(unread.path("unreadCount").asLong()).isEqualTo(2);
        assertThat(get("/api/notifications", BUYER).getBody().path("total").asLong()).isEqualTo(3);

        assertThat(get("/api/notifications?limit=500", BUYER).getBody().path("limit").asInt()).isEqualTo(100);
        assertThat(get("/api/notifications", OWNER_B).getBody().path("notifications")).as("nobody else's").isEmpty();
    }

    @Test
    void invalidPagingIsRefused() {
        assertRefused(get("/api/notifications?page=0", BUYER), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertRefused(get("/api/v1/notifications?limit=0", BUYER), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
        assertRefused(get("/api/notifications?limit=ten", BUYER), HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_ERROR");
    }

    @Test
    @DisplayName("NOTIF-3: marking read is idempotent and keeps the first read time; another user's is 404")
    void markReadIsIdempotentAndPrivate() {
        consume("order.placed.v1", orderPlaced());
        String id = jdbc.queryForObject("SELECT id::text FROM notifications", String.class);

        CLOCK.set(MORNING.plusSeconds(60));
        ResponseEntity<JsonNode> read = patch("/api/notifications/" + id + "/read", BUYER);
        assertThat(read.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(read.getBody().path("read").asBoolean()).isTrue();
        CLOCK.set(MORNING.plusSeconds(120));
        assertThat(patch("/api/v1/notifications/" + id + "/read", BUYER).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(jdbc.queryForObject("SELECT read_at FROM notifications", Timestamp.class).toInstant())
                .isEqualTo(MORNING.plusSeconds(60));
        assertThat(get("/api/notifications", BUYER).getBody().path("notifications").get(0).path("readAt").asText())
                .startsWith("2026-12-25T03:01:00");

        assertRefused(patch("/api/notifications/" + id + "/read", OTHER_BUYER), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertRefused(patch("/api/notifications/" + UUID.randomUUID() + "/read", BUYER), HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertRefused(patch("/api/notifications/not-an-id/read", BUYER), HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    @Test
    void readAllMarksOnlyTheCallersUnread() {
        consume("order.placed.v1", orderPlaced());
        consume("review.replied.v1", Map.of("reviewId", UUID.randomUUID().toString(), "productId", "p",
                "storeId", STORE_A.toString(), "buyerId", BUYER.toString()));
        consume("review.replied.v1", Map.of("reviewId", UUID.randomUUID().toString(), "productId", "p",
                "storeId", STORE_A.toString(), "buyerId", OTHER_BUYER.toString()));

        ResponseEntity<JsonNode> all = post("/api/notifications/read-all", BUYER);
        assertThat(all.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(all.getBody().path("updated").asInt()).isEqualTo(2);
        assertThat(post("/api/v1/notifications/read-all", BUYER).getBody().path("updated").asInt()).isZero();
        assertThat(get("/api/notifications", BUYER).getBody().path("unreadCount").asLong()).isZero();
        assertThat(get("/api/notifications", OTHER_BUYER).getBody().path("unreadCount").asLong()).isEqualTo(1);
    }

    @Test
    void everyRouteNeedsASignedInCaller() {
        for (String path : List.of("/api/notifications", "/api/v1/notifications", "/api/notifications/stream",
                "/api/notifications/preferences", "/api/v1/notifications/preferences",
                "/api/sellers/my-stores/" + STORE_A + "/notifications")) {
            assertThat(client.get().uri(path).retrieve().toBodilessEntity().getStatusCode()).as(path)
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        assertThat(client.put().uri("/api/notifications/preferences").contentType(MediaType.APPLICATION_JSON)
                .body("{\"preferences\":[{\"type\":\"ORDER\",\"emailEnabled\":false}]}")
                .retrieve().toBodilessEntity().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ------------------------------------------------------------------ preferences (P12-T5, Q-115)

    @Test
    void preferencesAreOnUntilChangedAndChangePartially() {
        ResponseEntity<JsonNode> initial = get("/api/notifications/preferences", BUYER);
        assertThat(initial.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(initial.getBody().path("preferences")).extracting(p -> p.path("type").asText())
                .containsExactly("ORDER", "ADVERTISEMENT", "FINANCE", "SUPPORT", "REVIEW", "STORE");
        assertThat(initial.getBody().path("preferences")).allSatisfy(p -> {
            assertThat(fieldNames(p)).containsExactly("type", "emailEnabled", "inAppEnabled");
            assertThat(p.path("emailEnabled").asBoolean()).isTrue();
            assertThat(p.path("inAppEnabled").asBoolean()).isTrue();
        });

        ResponseEntity<JsonNode> changed = put("/api/notifications/preferences", BUYER,
                "{\"preferences\":[{\"type\":\"ORDER\",\"emailEnabled\":false}]}");
        assertThat(changed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(preference(changed.getBody(), "ORDER")).isEqualTo("false/true");
        assertThat(changed.getBody().path("preferences")).hasSize(6);

        JsonNode second = put("/api/v1/notifications/preferences", BUYER, "{\"preferences\":["
                + "{\"type\":\"ORDER\",\"inAppEnabled\":false},"
                + "{\"type\":\"FINANCE\",\"emailEnabled\":false,\"inAppEnabled\":true}]}").getBody();
        assertThat(preference(second, "ORDER")).as("a flag left out keeps its value").isEqualTo("false/false");
        assertThat(preference(second, "FINANCE")).isEqualTo("false/true");
        assertThat(preference(second, "REVIEW")).isEqualTo("true/true");
        assertThat(get("/api/v1/notifications/preferences", BUYER).getBody()).isEqualTo(second);

        put("/api/notifications/preferences", BUYER, "{\"preferences\":[{\"type\":\"ORDER\",\"emailEnabled\":true}]}");
        assertThat(preference(get("/api/notifications/preferences", BUYER).getBody(), "ORDER")).isEqualTo("true/false");
        assertThat(count("SELECT count(*) FROM notification_preferences")).isEqualTo(2);
        assertThat(get("/api/notifications/preferences", OTHER_BUYER).getBody().path("preferences"))
                .as("nobody else's").allSatisfy(p -> assertThat(p.path("emailEnabled").asBoolean()).isTrue());
    }

    @Test
    void invalidPreferencesAreRefusedAndNothingIsStored() {
        for (String body : List.of(
                "{\"preferences\":[]}",
                "{}",
                "{\"preferences\":[{\"type\":\"MARKETING\",\"emailEnabled\":false}]}",
                "{\"preferences\":[{\"type\":\"SYSTEM\",\"emailEnabled\":false}]}",
                "{\"preferences\":[{\"type\":\"order\",\"emailEnabled\":false}]}",
                "{\"preferences\":[{\"type\":\"ORDER\"}]}",
                "{\"preferences\":[null]}",
                "{\"preferences\":[{\"type\":\"STORE\",\"emailEnabled\":false},{\"type\":\"STORE\",\"inAppEnabled\":false}]}",
                "{\"preferences\":[{\"type\":\"REVIEW\",\"emailEnabled\":false},{\"type\":\"NOPE\",\"emailEnabled\":false}]}",
                "{\"preferences\":[{\"type\":\"ORDER\",\"emailEnabled\":\"sometimes\"}]}",
                "{\"preferences\":\"ORDER\"}",
                "not json")) {
            assertRefused(put("/api/notifications/preferences", BUYER, body), HttpStatus.UNPROCESSABLE_ENTITY,
                    "VALIDATION_ERROR");
            assertRefused(put("/api/v1/notifications/preferences", BUYER, body), HttpStatus.UNPROCESSABLE_ENTITY,
                    "VALIDATION_ERROR");
        }
        JsonNode unknown = put("/api/notifications/preferences", BUYER,
                "{\"preferences\":[{\"type\":\"REVIEW\",\"emailEnabled\":false},{\"type\":\"NOPE\"}]}").getBody();
        assertThat(unknown.at("/error/details/preferences[1].type").asText()).startsWith("must be one of ORDER, ADVERTISEMENT");
        assertThat(unknown.at("/error/details/preferences[1]").asText()).isEqualTo("must set emailEnabled or inAppEnabled");
        assertThat(count("SELECT count(*) FROM notification_preferences")).as("all or nothing").isZero();
    }

    @Test
    @DisplayName("P12-T5: a channel turned off for a category is skipped, for known and looked-up recipients alike")
    void turnedOffChannelsAreSkipped() {
        put("/api/notifications/preferences", BUYER, "{\"preferences\":[{\"type\":\"ORDER\",\"emailEnabled\":false}]}");
        consume("order.placed.v1", orderPlaced());
        assertThat(count("SELECT count(*) FROM notifications WHERE user_id = '" + BUYER + "'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM notification_dispatches")).as("no email queued").isZero();

        put("/api/notifications/preferences", BUYER,
                "{\"preferences\":[{\"type\":\"ORDER\",\"emailEnabled\":true,\"inAppEnabled\":false}]}");
        consume("order.status.changed.v1", Map.of("orderId", ORDER.toString(), "orderNumber", "ORD-2026-0001",
                "fromStatus", "PENDING", "toStatus", "CONFIRMED", "actor", "SELLER", "occurredAt", MORNING.toString()));
        assertThat(count("SELECT count(*) FROM notifications WHERE user_id = '" + BUYER + "'")).isEqualTo(1);
        dispatcher.dispatchDue();
        assertThat(MAIL.sent()).singleElement().satisfies(mail -> assertThat(mail.subject()).contains("confirmed"));

        consume("review.replied.v1", Map.of("reviewId", UUID.randomUUID().toString(), "productId", "p",
                "storeId", STORE_A.toString(), "buyerId", BUYER.toString()));
        assertThat(count("SELECT count(*) FROM notifications WHERE user_id = '" + BUYER + "'"))
                .as("another category is untouched").isEqualTo(2);

        put("/api/notifications/preferences", OWNER_A,
                "{\"preferences\":[{\"type\":\"FINANCE\",\"emailEnabled\":false,\"inAppEnabled\":false}]}");
        consume("payout.paid.v1", Map.of("payoutId", UUID.randomUUID().toString(), "storeId", STORE_A.toString(),
                "amount", "120", "reference", "ABA-77", "paidAt", MORNING.toString()));
        dispatcher.dispatchDue();
        assertThat(count("SELECT count(*) FROM notifications WHERE user_id = '" + OWNER_A + "'")).isZero();
        assertThat(MAIL.sent()).as("the review reply email only").extracting(RenderedEmail::to)
                .containsExactly("buyer@example.com", "buyer@example.com");
        assertThat(count("SELECT count(*) FROM notification_dispatches WHERE status = 'DONE' AND user_id = '" + OWNER_A
                + "' AND NOT in_app_pending")).as("closed, owner remembered").isEqualTo(1);
    }

    @Test
    void anEmailTurnedOffBeforeItsRetryIsNotSent() {
        MAIL.failing(true);
        consume("store.approved.v1", Map.of("applicationId", UUID.randomUUID().toString(), "userId", OWNER_A.toString(),
                "decision", "APPROVED"));
        dispatcher.dispatchDue();
        assertThat(jdbc.queryForObject("SELECT status FROM notification_dispatches", String.class)).isEqualTo("PENDING");

        put("/api/notifications/preferences", OWNER_A, "{\"preferences\":[{\"type\":\"STORE\",\"emailEnabled\":false}]}");
        MAIL.failing(false);
        CLOCK.set(MORNING.plusSeconds(31));
        assertThat(dispatcher.dispatchDue()).isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT status FROM notification_dispatches", String.class)).isEqualTo("DONE");
        assertThat(MAIL.sent()).isEmpty();
        assertThat(count("SELECT count(*) FROM email_logs WHERE status = 'sent'")).isZero();
    }

    @Test
    @DisplayName("P12-T5: verification and password-reset email bypass preferences")
    void criticalEmailIgnoresPreferences() {
        StringBuilder everything = new StringBuilder("{\"preferences\":[");
        for (String type : List.of("ORDER", "ADVERTISEMENT", "FINANCE", "SUPPORT", "REVIEW", "STORE")) {
            everything.append(everything.length() > 16 ? "," : "")
                    .append("{\"type\":\"").append(type).append("\",\"emailEnabled\":false,\"inAppEnabled\":false}");
        }
        assertThat(put("/api/notifications/preferences", BUYER, everything.append("]}").toString()).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        emailRequests.consume(message(UUID.randomUUID(), "email.requested.v1", Map.of("template", "verify-email",
                "to", "buyer@example.com", "locale", "en",
                "variables", Map.of("name", "Sophea", "code", "123456", "expiresInMinutes", 10))));
        emailRequests.consume(message(UUID.randomUUID(), "email.requested.v1", Map.of("template", "password-reset",
                "to", "buyer@example.com", "locale", "en",
                "variables", Map.of("name", "Sophea", "resetUrl", "https://psara.example/reset?t=x", "expiresInMinutes", 30))));

        assertThat(MAIL.sent()).hasSize(2).allSatisfy(mail -> assertThat(mail.to()).isEqualTo("buyer@example.com"));
        consume("order.placed.v1", orderPlaced());
        assertThat(count("SELECT count(*) FROM notifications")).isZero();
        assertThat(count("SELECT count(*) FROM notification_dispatches")).isZero();
    }

    // ------------------------------------------------------------------ seller feed

    @Test
    void sellerFeedListsTheOwnersNotificationsAboutTheStore() {
        consume("store.created.v1", Map.of("storeId", STORE_A.toString(), "ownerId", OWNER_A.toString(),
                "name", "Angkor Silk", "slug", "angkor-silk"));
        CLOCK.set(MORNING.plusSeconds(5));
        consume("slide.rejected.v1", Map.of("slideId", UUID.randomUUID().toString(), "storeId", STORE_A.toString(),
                "reason", "Too dark"));
        consume("store.rejected.v1", Map.of("applicationId", UUID.randomUUID().toString(), "userId", OWNER_A.toString(),
                "decision", "REJECTED"));

        ResponseEntity<JsonNode> feed = get("/api/sellers/my-stores/" + STORE_A + "/notifications", OWNER_A);
        assertThat(feed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(feed.getBody().isArray()).isTrue();
        assertThat(feed.getBody()).hasSize(2);
        JsonNode newest = feed.getBody().get(0);
        assertThat(fieldNames(newest)).containsExactlyInAnyOrder("id", "type", "icon", "title", "message", "date", "read");
        assertThat(newest.path("type").asText()).isEqualTo("ADVERTISEMENT");
        assertThat(newest.path("icon").asText()).isEqualTo("sparkles");
        assertThat(newest.path("message").asText()).endsWith("Reason: Too dark");
        assertThat(newest.path("date").asText()).startsWith("2026-12-25T03:00:05");
        assertThat(newest.path("read").asBoolean()).isFalse();
        assertThat(feed.getBody().get(1).path("type").asText()).isEqualTo("STORE");
        assertThat(get("/api/v1/sellers/my-stores/" + STORE_A + "/notifications", OWNER_A).getBody()).hasSize(2);

        assertRefused(get("/api/sellers/my-stores/" + STORE_A + "/notifications", OWNER_B), HttpStatus.NOT_FOUND,
                "STORE_NOT_FOUND");
        assertRefused(get("/api/sellers/my-stores/" + UNKNOWN_STORE + "/notifications", OWNER_A), HttpStatus.NOT_FOUND,
                "STORE_NOT_FOUND");
        assertRefused(get("/api/sellers/my-stores/not-a-store/notifications", OWNER_A), HttpStatus.NOT_FOUND,
                "STORE_NOT_FOUND");
        assertRefused(get("/api/sellers/my-stores/" + STORE_DOWN + "/notifications", OWNER_A),
                HttpStatus.SERVICE_UNAVAILABLE, "UPSTREAM_UNAVAILABLE");
    }

    // ------------------------------------------------------------------ SSE

    @Test
    @DisplayName("The stream pushes each new notification once, catches up on heartbeat, and resumes after Last-Event-ID")
    void streamDeliversAndResumesWithoutDuplicates() throws Exception {
        consume("order.placed.v1", orderPlaced());
        String before = jdbc.queryForObject("SELECT id::text FROM notifications", String.class);

        SseReader live = open(BUYER, null);
        live.awaitLine(":connected");

        CLOCK.set(MORNING.plusSeconds(10));
        consume("order.status.changed.v1", Map.of("orderId", ORDER.toString(), "orderNumber", "ORD-2026-0001",
                "fromStatus", "PENDING", "toStatus", "CONFIRMED", "actor", "SELLER", "occurredAt", MORNING.toString()));
        String confirmed = jdbc.queryForObject("SELECT id::text FROM notifications WHERE title = 'Order confirmed'",
                String.class);
        SseEvent pushed = live.awaitEvent();
        assertThat(pushed.id()).isEqualTo(confirmed);
        assertThat(pushed.name()).isEqualTo("notification");
        assertThat(JSON.readTree(pushed.data()).path("title").asText()).isEqualTo("Order confirmed");

        // Written by "another instance": no local push, so the heartbeat catches it up.
        CLOCK.set(MORNING.plusSeconds(20));
        UUID foreign = UUID.fromString("01937b3c-7d2e-7c3a-9a1f-00000000f001");
        jdbc.update("INSERT INTO notifications (id, user_id, type, title, body, data, created_at, source_event_id) "
                + "VALUES (?, ?, 'payment.failed.v1', 'Payment failed', 'x', '{}'::jsonb, ?, ?)",
                foreign, BUYER, Timestamp.from(MORNING.plusSeconds(20)), UUID.randomUUID());
        stream.heartbeat();
        assertThat(live.awaitEvent().id()).isEqualTo(foreign.toString());
        live.awaitLine(":heartbeat");
        stream.heartbeat();
        live.awaitLine(":heartbeat");
        assertThat(live.events()).as("nothing twice").extracting(SseEvent::id).containsExactly(confirmed, foreign.toString());
        assertThat(live.events()).extracting(SseEvent::id).doesNotContain(before);

        SseReader resumed = open(BUYER, before);
        resumed.awaitLine(":connected");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(resumed.events()).extracting(SseEvent::id).containsExactly(confirmed, foreign.toString()));
        stream.heartbeat();
        resumed.awaitLine(":heartbeat");
        assertThat(resumed.events()).hasSize(2);

        SseReader other = open(OTHER_BUYER, "garbage");
        other.awaitLine(":connected");
        consume("review.replied.v1", Map.of("reviewId", UUID.randomUUID().toString(), "productId", "p",
                "storeId", STORE_A.toString(), "buyerId", BUYER.toString()));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(live.events()).hasSize(3));
        stream.heartbeat();
        other.awaitLine(":heartbeat");
        assertThat(other.events()).as("another user's notifications never reach this stream").isEmpty();
    }

    @Test
    void aUserKeepsAtMostFiveStreams() {
        for (int i = 0; i < 6; i++) {
            open(OWNER_A, null).awaitLine(":connected");
        }
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(stream.openStreams()).isEqualTo(5));
        assertThat(readers.getFirst().closedByServer()).isTrue();
    }

    // ------------------------------------------------------------------ event contract

    @Test
    void theDocumentedEventsAreTheOnesHandled() {
        EventContract contract = EventContract.load();
        Set<String> documented = new TreeSet<>();
        documented.addAll(contract.typesReceivedBy("notification-service"));
        documented.addAll(contract.typesSentBy("notification-service"));
        assertThat(EventContract.typesNamedIn(Path.of("src/main/java"))).isEqualTo(documented);
        assertThat(contract.typesReceivedBy("notification-service")).containsAll(NotificationRules.HANDLED);
        for (String type : documented) {
            contract.examples(type).forEach(example -> assertThat(contract.violations(example.toString())).as(type).isEmpty());
        }

        consume("order.placed.v1", orderPlaced());
        List<Map<String, Object>> outbox = jdbc.queryForList("SELECT * FROM outbox_events");
        assertThat(outbox).singleElement().satisfies(row -> assertThat(contract.violations(envelope(row))).isEmpty());

        for (String type : NotificationRules.HANDLED) {
            contract.examples(type).forEach(example ->
                    consumer.consume(new Message(example.toString().getBytes(StandardCharsets.UTF_8))));
        }
        assertThat(count("SELECT count(*) FROM processed_events")).as("each example handled without error").isPositive();
    }

    // ------------------------------------------------------------------ helpers

    private static Map<String, Object> orderPlaced() {
        return Map.of("orderId", ORDER.toString(), "orderNumber", "ORD-2026-0001", "buyerId", BUYER.toString(),
                "paymentMethod", "COD", "totalAmount", "25.5", "occurredAt", MORNING.toString());
    }

    private UUID consume(String type, Map<String, Object> data) {
        UUID id = UUID.randomUUID();
        consumer.consume(message(id, type, data));
        return id;
    }

    private static Message message(UUID id, String type, Map<String, Object> data) {
        EventEnvelope envelope = new EventEnvelope(id, type, "test", "test/" + id, MORNING, null, null, 1,
                EventJson.toData(new HashMap<>(data)));
        MessageProperties properties = new MessageProperties();
        properties.setMessageId(id.toString());
        properties.setType(type);
        properties.setContentType("application/json");
        return new Message(EventJson.writeBytes(envelope), properties);
    }

    private static JsonNode data(Map<String, Object> row) {
        try {
            JsonNode payload = JSON.readTree(row.get("payload").toString());
            return payload.has("data") ? payload.path("data") : payload;
        } catch (IOException broken) {
            throw new IllegalStateException(broken);
        }
    }

    private static String envelope(Map<String, Object> row) {
        try {
            // The outbox row holds the data; the relay wraps it in the envelope.
            JsonNode payload = JSON.readTree(row.get("payload").toString());
            JsonNode headers = JSON.readTree(row.get("headers").toString());
            Map<String, Object> envelope = new HashMap<>();
            envelope.put("id", row.get("id").toString());
            envelope.put("type", row.get("event_type"));
            envelope.put("source", "notification-service");
            envelope.put("subject", row.get("aggregate_type") + "/" + row.get("aggregate_id"));
            envelope.put("time", ((Timestamp) row.get("occurred_at")).toInstant().toString());
            envelope.put("idempotencyKey", headers.path("idempotencyKey").asText());
            envelope.put("version", 1);
            envelope.put("data", payload);
            return JSON.writeValueAsString(envelope);
        } catch (IOException broken) {
            throw new IllegalStateException(broken);
        }
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static void assertRefused(ResponseEntity<JsonNode> response, HttpStatus status, String code) {
        assertThat(response.getStatusCode()).as(String.valueOf(response.getBody())).isEqualTo(status);
        JsonNode body = response.getBody();
        assertThat(body.has("error") ? body.at("/error/code").asText() : body.path("code").asText()).isEqualTo(code);
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private ResponseEntity<JsonNode> get(String path, UUID user) {
        return exchange(HttpMethod.GET, path, user);
    }

    private ResponseEntity<JsonNode> post(String path, UUID user) {
        return exchange(HttpMethod.POST, path, user);
    }

    private ResponseEntity<JsonNode> patch(String path, UUID user) {
        return exchange(HttpMethod.PATCH, path, user);
    }

    private ResponseEntity<JsonNode> put(String path, UUID user, String body) {
        return client.put().uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(user))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve().toEntity(JsonNode.class);
    }

    private ResponseEntity<JsonNode> exchange(HttpMethod method, String path, UUID user) {
        return client.method(method).uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(user))
                .contentType(MediaType.APPLICATION_JSON)
                .retrieve().toEntity(JsonNode.class);
    }

    /** "email/inApp" of one category in a preferences answer. */
    private static String preference(JsonNode answer, String type) {
        for (JsonNode p : answer.path("preferences")) {
            if (type.equals(p.path("type").asText())) {
                return p.path("emailEnabled").asBoolean() + "/" + p.path("inAppEnabled").asBoolean();
            }
        }
        throw new AssertionError(type + " not listed in " + answer);
    }

    private static String token(UUID user) {
        return TestJwtFactory.token(new TestUserFixture(user, ROLES.get(user), 1));
    }

    private SseReader open(UUID user, String lastEventId) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/notifications/stream"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(user))
                .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE);
        if (lastEventId != null) {
            request.header("Last-Event-ID", lastEventId);
        }
        SseReader reader = new SseReader(request.GET().build());
        readers.add(reader);
        return reader;
    }

    // ------------------------------------------------------------------ stubs

    private static void store(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String id = path.substring(path.lastIndexOf('/') + 1);
        Map<String, UUID> owners = Map.of(STORE_A.toString(), OWNER_A, STORE_B.toString(), OWNER_B,
                STORE_NO_MAIL.toString(), NO_MAIL);
        if (STORE_DOWN.toString().equals(id)) {
            send(exchange, 500, "{}");
        } else if (owners.containsKey(id)) {
            send(exchange, 200, "{\"id\":\"%s\",\"name\":\"Store\",\"slug\":\"s\",\"ownerId\":\"%s\"}".formatted(id, owners.get(id)));
        } else {
            send(exchange, 404, "{}");
        }
    }

    private static void user(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String id = path.substring(path.lastIndexOf('/') + 1);
        Map<String, String> users = Map.of(
                BUYER.toString(), "{\"id\":\"%s\",\"name\":\"Sophea\",\"email\":\"buyer@example.com\",\"status\":\"ACTIVE\"}",
                OWNER_A.toString(), "{\"id\":\"%s\",\"name\":\"Dara\",\"email\":\"owner-a@example.com\",\"status\":\"ACTIVE\"}",
                NO_MAIL.toString(), "{\"id\":\"%s\",\"name\":\"Telegram user\",\"email\":null,\"status\":\"ACTIVE\"}");
        if (users.containsKey(id)) {
            send(exchange, 200, users.get(id).formatted(id));
        } else {
            send(exchange, 404, "{}");
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    record SseEvent(String id, String name, String data) {
    }

    /** Reads one stream on its own thread: comment lines and whole events. */
    static final class SseReader {

        private static final HttpClient HTTP = HttpClient.newHttpClient();

        private final BlockingQueue<String> comments = new LinkedBlockingQueue<>();
        private final BlockingQueue<SseEvent> pending = new LinkedBlockingQueue<>();
        private final List<SseEvent> events = new CopyOnWriteArrayList<>();
        private final AtomicReference<InputStream> body = new AtomicReference<>();
        private final AtomicBoolean closing = new AtomicBoolean();
        private final AtomicBoolean ended = new AtomicBoolean();

        SseReader(HttpRequest request) {
            Thread.ofVirtual().start(() -> {
                try {
                    HttpResponse<InputStream> response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
                    body.set(response.body());
                    if (closing.get()) {
                        response.body().close();
                        return;
                    }
                    read(new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8)));
                } catch (IOException | InterruptedException stopped) {
                    // closed by the test or the server
                } finally {
                    ended.set(true);
                }
            });
        }

        private void read(BufferedReader lines) throws IOException {
            String id = null;
            String name = null;
            StringBuilder data = new StringBuilder();
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                if (line.isEmpty()) {
                    if (id != null || data.length() > 0) {
                        SseEvent event = new SseEvent(id, name, data.toString());
                        events.add(event);
                        pending.add(event);
                    }
                    id = null;
                    name = null;
                    data.setLength(0);
                } else if (line.startsWith(":")) {
                    comments.add(line);
                } else if (line.startsWith("id:")) {
                    id = line.substring(3).trim();
                } else if (line.startsWith("event:")) {
                    name = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    data.append(line.substring(5));
                }
            }
        }

        void awaitLine(String comment) {
            try {
                for (String line = comments.poll(10, TimeUnit.SECONDS); line != null;
                        line = comments.poll(10, TimeUnit.SECONDS)) {
                    if (line.equals(comment)) {
                        return;
                    }
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            throw new AssertionError("no " + comment + " on the stream");
        }

        SseEvent awaitEvent() throws InterruptedException {
            SseEvent event = pending.poll(10, TimeUnit.SECONDS);
            assertThat(event).as("an event on the stream").isNotNull();
            return event;
        }

        List<SseEvent> events() {
            return List.copyOf(events);
        }

        boolean closedByServer() {
            await().atMost(Duration.ofSeconds(10)).until(ended::get);
            return !closing.get();
        }

        void close() {
            closing.set(true);
            InputStream stream = body.get();
            if (stream != null) {
                try {
                    stream.close();
                } catch (IOException ignored) {
                    // already closed
                }
            }
        }
    }

    /** Records sent mail; fails every send while switched to failing. */
    static final class SwitchableMailSender implements MailSender {

        private final List<RenderedEmail> sent = new CopyOnWriteArrayList<>();
        private final AtomicBoolean failing = new AtomicBoolean();

        @Override
        public String send(RenderedEmail email) {
            if (failing.get()) {
                throw new MailSendFailedException("SMTP down");
            }
            sent.add(email);
            return "test-message-id";
        }

        void failing(boolean fail) {
            failing.set(fail);
        }

        void reset() {
            sent.clear();
            failing.set(false);
        }

        List<RenderedEmail> sent() {
            return List.copyOf(sent);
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
