package dev.khmercraft.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.khmercraft.admin.client.UpstreamUnavailableException;
import dev.khmercraft.admin.consumer.AdminActionConsumer;
import dev.khmercraft.messaging.MalformedEventException;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.contract.EventContract;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * P12-T13 (§21.5, Q-124): {@code admin.action.performed.v1} from an owning service becomes one {@code admin_audit_log}
 * row with the actor's email from auth-service; a redelivery adds nothing; auth-service down means a retry, never a
 * row without an email; malformed data is dead-lettered at once. The listener is driven by hand.
 */
@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class AdminAuditIT extends AbstractIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID UNKNOWN_ACTOR = UUID.fromString("018f0000-0000-7000-8000-0000000adfff");
    private static final AtomicBoolean AUTH_DOWN = new AtomicBoolean();
    private static final Map<String, AtomicInteger> LOOKUPS = new ConcurrentHashMap<>();
    private static HttpServer authStub;

    private final EventContract contract = EventContract.load();

    @DynamicPropertySource
    static void stubProperties(DynamicPropertyRegistry registry) throws IOException {
        if (authStub == null) {
            authStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            authStub.setExecutor(Executors.newCachedThreadPool());
            authStub.createContext("/internal/users/", AdminAuditIT::user);
            authStub.start();
        }
        registry.add("khmercraft.admin.auth-service-uri", () -> "http://127.0.0.1:" + authStub.getAddress().getPort());
    }

    @AfterAll
    static void stopStub() {
        if (authStub != null) {
            authStub.stop(0);
            authStub = null;
        }
    }

    @Autowired
    private AdminActionConsumer consumer;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        AUTH_DOWN.set(false);
        jdbc.update("DELETE FROM admin_audit_log");
        jdbc.update("DELETE FROM processed_events");
    }

    @Test
    void anEventBecomesOneRowAndARepeatAddsNothing() {
        UUID actor = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        ObjectNode event = event(eventId, "auth-service", "2026-12-22T05:00:00Z", data(actor, "USER_SUSPENDED", "user",
                user.toString(), Map.of("status", "ACTIVE"), Map.of("status", "SUSPENDED"), "Spam listings",
                "203.0.113.7", "Mozilla/5.0"));

        consumer.onMessage(message(event));
        consumer.onMessage(message(event));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_log", Long.class)).isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap("SELECT id, actor_user_id, actor_email, action, entity_type, "
                + "entity_id, before::text AS before, after::text AS after, reason, host(ip) AS ip, user_agent, "
                + "created_at FROM admin_audit_log");
        assertThat(row.get("id")).isEqualTo(eventId);
        assertThat(row.get("actor_user_id")).isEqualTo(actor);
        assertThat(row.get("actor_email")).isEqualTo(actor + "@admins.example.dev");
        assertThat(row.get("action")).isEqualTo("USER_SUSPENDED");
        assertThat(row.get("entity_type")).isEqualTo("user");
        assertThat(row.get("entity_id")).isEqualTo(user.toString());
        assertThat(row.get("before")).isEqualTo("{\"status\": \"ACTIVE\"}");
        assertThat(row.get("after")).isEqualTo("{\"status\": \"SUSPENDED\"}");
        assertThat(row.get("reason")).isEqualTo("Spam listings");
        assertThat(row.get("ip")).isEqualTo("203.0.113.7");
        assertThat(row.get("user_agent")).isEqualTo("Mozilla/5.0");
        assertThat(((Timestamp) row.get("created_at")).toInstant()).hasToString("2026-12-22T05:00:00Z");

        // A second action by the same admin reads the cached email.
        consumer.onMessage(message(event(UUID.randomUUID(), "catalog-service", "2026-12-22T05:01:00Z",
                data(actor, "PRODUCT_UNPUBLISHED", "product", UUID.randomUUID().toString(), null, null, null, null,
                        null))));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_log", Long.class)).isEqualTo(2);
        assertThat(LOOKUPS.get(actor.toString()).get()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_log WHERE before IS NULL AND after IS NULL "
                + "AND ip IS NULL", Long.class)).isEqualTo(1);
    }

    @Test
    void anUnknownAdminAndAnAddressThatIsNotOneStillLeaveARow() {
        consumer.onMessage(message(event(UUID.randomUUID(), "payment-service", "2026-12-22T06:00:00Z",
                data(UNKNOWN_ACTOR, "PLAN_PRICES_UPDATED", "plan-prices", null, Map.of("STANDARD", "12.00"),
                        Map.of("STANDARD", "15.00"), null, "not-an-address", "x".repeat(600)))));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT actor_email, entity_id, ip, length(user_agent) AS ua FROM admin_audit_log");
        assertThat(row.get("actor_email")).isEqualTo("(unknown)");
        assertThat(row.get("entity_id")).isNull();
        assertThat(row.get("ip")).isNull();
        assertThat(row.get("ua")).as("cut to 512").isEqualTo(512);
    }

    @Test
    void withAuthDownTheMessageFailsAndItsRetryWritesTheRow() {
        UUID actor = UUID.randomUUID();
        ObjectNode event = event(UUID.randomUUID(), "store-service", "2026-12-22T07:00:00Z",
                data(actor, "SELLER_APPLICATION_REVIEWED", "seller-application", UUID.randomUUID().toString(),
                        Map.of("status", "SUBMITTED"), Map.of("status", "REJECTED"), "Missing documents", "::1",
                        null));
        AUTH_DOWN.set(true);

        assertThatThrownBy(() -> consumer.onMessage(message(event))).isInstanceOf(UpstreamUnavailableException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_log", Long.class)).isZero();

        AUTH_DOWN.set(false);
        consumer.onMessage(message(event));
        assertThat(jdbc.queryForObject("SELECT host(ip) FROM admin_audit_log", String.class)).isEqualTo("::1");
    }

    @Test
    void dataWithoutAnActionIsMalformedAndNeverRetried() {
        ObjectNode event = event(UUID.randomUUID(), "auth-service", "2026-12-22T08:00:00Z",
                data(UUID.randomUUID(), " ", "user", null, null, null, null, null, null));

        assertThatThrownBy(() -> consumer.onMessage(message(event))).isInstanceOf(MalformedEventException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_log", Long.class)).isZero();
    }

    @Test
    void everyContractExampleIsStoredAndTheCodeNamesOnlyDocumentedTypes() throws IOException {
        List<JsonNode> examples = contract.examples(AdminActionConsumer.ADMIN_ACTION_PERFORMED);
        assertThat(examples).isNotEmpty();
        for (JsonNode example : examples) {
            consumer.onMessage(new Message(JSON.writeValueAsBytes(example), new MessageProperties()));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_log", Long.class))
                .isEqualTo(examples.size());

        Set<String> documented = new HashSet<>(contract.typesReceivedBy("admin-service"));
        documented.addAll(contract.typesSentBy("admin-service"));
        assertThat(EventContract.typesNamedIn(Path.of("src/main/java"))).isEqualTo(documented);
    }

    // ------------------------------------------------------------------ helpers

    private static ObjectNode data(UUID actor, String action, String entityType, String entityId, Object before,
            Object after, String reason, String ip, String userAgent) {
        ObjectNode data = JSON.createObjectNode();
        data.put("actorUserId", actor.toString());
        data.put("action", action);
        data.put("entityType", entityType);
        data.put("entityId", entityId);
        data.set("before", JSON.valueToTree(before));
        data.set("after", JSON.valueToTree(after));
        data.put("reason", reason);
        data.put("ip", ip);
        data.put("userAgent", userAgent);
        return data;
    }

    private static ObjectNode event(UUID id, String source, String time, ObjectNode data) {
        ObjectNode event = JSON.createObjectNode();
        event.put("id", id.toString());
        event.put("type", AdminActionConsumer.ADMIN_ACTION_PERFORMED);
        event.put("source", source);
        event.put("subject", "admin-action/" + data.path("actorUserId").asText());
        event.put("time", time);
        event.put("version", 1);
        event.set("data", data);
        return event;
    }

    private static Message message(ObjectNode event) {
        try {
            return new Message(JSON.writeValueAsBytes(event), new MessageProperties());
        } catch (IOException unexpected) {
            throw new IllegalStateException(unexpected);
        }
    }

    /** auth's {@code GET /internal/users/{id}}: every id but one is an admin with a made-up address. */
    private static void user(HttpExchange exchange) throws IOException {
        String id = exchange.getRequestURI().getPath().substring("/internal/users/".length());
        LOOKUPS.computeIfAbsent(id, key -> new AtomicInteger()).incrementAndGet();
        if (AUTH_DOWN.get()) {
            send(exchange, 500, "{\"error\":{\"code\":\"INTERNAL_ERROR\"}}");
        } else if (UNKNOWN_ACTOR.toString().equals(id)) {
            send(exchange, 404, "{\"error\":{\"code\":\"USER_NOT_FOUND\"}}");
        } else {
            send(exchange, 200, "{\"id\":\"" + id + "\",\"name\":\"Admin\",\"email\":\"" + id
                    + "@admins.example.dev\",\"phone\":null,\"role\":\"ADMIN\",\"status\":\"ACTIVE\"}");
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
}
