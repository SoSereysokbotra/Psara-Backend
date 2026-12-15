package dev.khmercraft.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import dev.khmercraft.auth.service.OAuthHttpClient;
import dev.khmercraft.messaging.EventJson;
import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.contract.EventContract;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Producer side of the event contract (TD-010): every flow that publishes an event runs over HTTP,
 * and the messages are read back from RabbitMQ, so the check covers the exact bytes a consumer gets.
 */
@TestPropertySource(properties = {
    "khmercraft.oauth.google.client-id=test-google-client",
    "khmercraft.oauth.google.client-secret=test-google-secret",
    "khmercraft.oauth.google.redirect-uri=http://localhost:8082/auth/google/callback"
})
class EventContractIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "Secret#123";
    private static final String NEW_PASSWORD = "Another#456";

    private final EventContract contract = EventContract.load();
    private final String queue = "test.event-contract." + UUID.randomUUID();
    private final List<UUID> users = new ArrayList<>();

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AmqpAdmin amqpAdmin;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @LocalServerPort
    private int port;

    @MockitoBean
    private OAuthHttpClient oauthHttpClient;

    @BeforeEach
    void captureEverythingPublished() {
        Queue capture = new Queue(queue);
        amqpAdmin.declareQueue(capture);
        amqpAdmin.declareBinding(
                BindingBuilder.bind(capture).to(EventTopology.eventsExchange()).with("#"));
    }

    @AfterEach
    void removeCaptureQueue() {
        amqpAdmin.deleteQueue(queue);
    }

    @Test
    void everyPublishedEventMatchesTheContract() {
        String buyer = uniqueEmail("buyer");
        register("/auth/register", buyer, Map.of());
        send(HttpMethod.POST, "/auth/resend-code", Map.of("email", buyer), null);
        String access = text(send(HttpMethod.POST, "/auth/verify-email",
                Map.of("email", buyer, "code", latestVariable(buyer, "code")), null), "accessToken");
        send(HttpMethod.PATCH, "/api/auth/me", Map.of(
                "name", "Sokha Chan",
                "phone", "+85512345678",
                "locale", "km",
                "avatarMediaId", UUID.randomUUID().toString()), access);
        send(HttpMethod.PATCH, "/auth/change-password", Map.of(
                "currentPassword", PASSWORD, "newPassword", NEW_PASSWORD, "confirmPassword", NEW_PASSWORD), access);
        send(HttpMethod.POST, "/auth/forgot-password", Map.of("email", buyer), null);
        String resetUrl = latestVariable(buyer, "resetUrl");
        String token = URLDecoder.decode(resetUrl.substring(resetUrl.indexOf("token=") + 6), StandardCharsets.UTF_8);
        send(HttpMethod.POST, "/auth/reset-password",
                Map.of("token", token, "password", "Third#78901", "confirmPassword", "Third#78901"), null);

        register("/auth/register-seller", uniqueEmail("seller"), Map.of(
                "storeName", "Angkor Silk Studio", "category", "Weaving", "description", "Hand-woven silk"));
        // Optional fields left out: the payload carries null here, and the contract must say so.
        UUID bareSeller = register("/auth/register-seller", uniqueEmail("bare-seller"),
                Map.of("storeName", "ផ្ទះសូត្រ", "category", "Weaving"));
        signUpWithGoogle();

        String admin = uniqueEmail("admin");
        UUID adminId = register("/auth/register", admin, Map.of());
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN', email_verified = true WHERE id = ?", adminId);
        String adminAccess = text(
                send(HttpMethod.POST, "/auth/login", Map.of("email", admin, "password", PASSWORD), null), "accessToken");
        send(HttpMethod.PATCH, "/api/admin/users/" + users.getFirst() + "/status",
                Map.of("status", "SUSPENDED", "reason", "Spam listings"), adminAccess);
        send(HttpMethod.PATCH, "/api/admin/users/" + bareSeller + "/status", Map.of("status", "SUSPENDED"), adminAccess);

        List<String> published = publishedEvents();

        assertThat(published).allSatisfy(body -> assertThat(contract.violations(body)).isEmpty());
        assertThat(published).extracting(body -> EventJson.readTree(body).path("type").asText())
                .as("each event auth-service documents is exercised here")
                .containsOnlyElementsOf(contract.typesSentBy("auth-service"));
    }

    @Test
    void everyEventTypeInTheCodeIsDocumented() {
        assertThat(EventContract.typesNamedIn(Path.of("src/main/java")))
                .isEqualTo(contract.typesSentBy("auth-service"));
    }

    private void signUpWithGoogle() {
        String email = uniqueEmail("google");
        when(oauthHttpClient.exchangeGoogleCode(eq("contract-code"), any()))
                .thenReturn(new OAuthHttpClient.GoogleTokens("contract-access", null));
        when(oauthHttpClient.googleUserInfo(eq("contract-access"), any()))
                .thenReturn(new OAuthHttpClient.GoogleUserInfo("google-" + UUID.randomUUID(), email, true, "Google Buyer"));
        RestTemplate noRedirect = new RestTemplate(new JdkClientHttpRequestFactory());
        URI start = noRedirect.getForEntity(baseUrl() + "/auth/google?returnUrl=/", Void.class)
                .getHeaders().getLocation();
        String state = UriComponentsBuilder.fromUri(start).build().getQueryParams().getFirst("state");
        noRedirect.getForEntity(UriComponentsBuilder.fromUriString(baseUrl() + "/auth/google/callback")
                .queryParam("code", "contract-code")
                .queryParam("state", state)
                .build().encode().toUriString(), Void.class);
        users.add(userId(email));
    }

    private UUID register(String path, String email, Map<String, Object> extra) {
        Map<String, Object> body = new LinkedHashMap<>(extra);
        body.put("name", "Sokha");
        body.put("email", email);
        body.put("password", PASSWORD);
        body.put("confirmPassword", PASSWORD);
        send(HttpMethod.POST, path, body, null);
        UUID id = userId(email);
        users.add(id);
        return id;
    }

    private JsonNode send(HttpMethod method, String path, Map<String, Object> body, String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (accessToken != null) {
            headers.setBearerAuth(accessToken);
        }
        ResponseEntity<JsonNode> response =
                http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).as("%s %s: %s", method, path, response).isTrue();
        return response.getBody();
    }

    /** The emailed code or link exists only in the event, so the test reads it where a consumer would. */
    private String latestVariable(String email, String variable) {
        return jdbcTemplate.queryForList("""
                SELECT payload -> 'variables' ->> ? FROM outbox_events
                WHERE event_type = 'email.requested.v1' AND payload ->> 'to' = ?
                  AND jsonb_exists(payload -> 'variables', ?)
                ORDER BY occurred_at DESC, id DESC LIMIT 1
                """, String.class, variable, email, variable).getFirst();
    }

    /** Reads the queue until every outbox row of this test's users has arrived. */
    private List<String> publishedEvents() {
        List<String> expected = new ArrayList<>();
        users.forEach(id -> expected.addAll(jdbcTemplate.queryForList(
                "SELECT id::text FROM outbox_events WHERE aggregate_id = ?", String.class, id)));
        Map<String, String> received = new LinkedHashMap<>();
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            for (Message message = rabbitTemplate.receive(queue); message != null; message = rabbitTemplate.receive(queue)) {
                String body = new String(message.getBody(), StandardCharsets.UTF_8);
                received.put(EventJson.readTree(body).path("id").asText(), body);
            }
            assertThat(received.keySet()).containsAll(expected);
        });
        received.keySet().retainAll(expected);
        return List.copyOf(received.values());
    }

    private UUID userId(String email) {
        return jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
    }

    private String baseUrl() {
        return "http://localhost:" + port;
    }

    private static String text(JsonNode body, String field) {
        return body.path(field).asText();
    }

    private static String uniqueEmail(String prefix) {
        return "contract-" + prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }
}
