package dev.khmercraft.notification.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.EventJson;
import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.messaging.MalformedEventException;
import dev.khmercraft.notification.mail.RecordingMailSender;
import dev.khmercraft.notification.service.RenderedEmail;
import dev.khmercraft.notification.service.UnknownTemplateException;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.contract.EventContract;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * {@code email.requested.v1} end-to-end (P1-T17): a published envelope renders the seeded template,
 * sends via the (fake) mail sender and writes one {@code email_logs} row; redelivery is absorbed by
 * the de-duplication claim; unknown types are skipped, unknown templates and malformed bodies fail
 * in the documented ways (EVENT_AND_SAGA_DESIGN §4).
 */
class EmailRequestedConsumerIT extends AbstractIntegrationTest {

    @TestConfiguration
    static class MailTestConfiguration {

        @Bean
        @Primary
        RecordingMailSender recordingMailSender() {
            return new RecordingMailSender();
        }
    }

    @Autowired
    RabbitTemplate rabbitTemplate;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    RecordingMailSender mailSender;

    @Autowired
    EmailRequestedConsumer consumer;

    @DynamicPropertySource
    static void schemaProperties(DynamicPropertyRegistry properties) {
        properties.add("spring.flyway.schemas", () -> "notification");
        properties.add("spring.flyway.default-schema", () -> "notification");
        properties.add("spring.flyway.create-schemas", () -> true);
    }

    private static Message message(UUID id, String type, Map<String, Object> data) {
        EventEnvelope envelope = new EventEnvelope(
                id, type, "auth-service", "user/" + UUID.randomUUID(), Instant.now(), null, null, 1, EventJson.toData(data));
        MessageProperties properties = new MessageProperties();
        properties.setMessageId(id.toString());
        properties.setType(type);
        properties.setContentType("application/json");
        return new Message(EventJson.writeBytes(envelope), properties);
    }

    private int logRowsFor(String templateCode, String toEmail) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM email_logs WHERE template_code = ? AND to_email = ?", Integer.class, templateCode, toEmail);
    }

    private List<RenderedEmail> sentTo(String to) {
        return mailSender.sent().stream().filter(sent -> sent.to().equals(to)).toList();
    }

    private int claimsFor(UUID eventId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM processed_events WHERE consumer_group = ? AND event_id = ?",
                Integer.class, EmailRequestedConsumer.CONSUMER_GROUP, eventId);
    }

    @Test
    void verifyEmailIsRenderedSentAndLogged() {
        UUID eventId = UUID.randomUUID();
        Message message = message(eventId, "email.requested.v1", Map.of(
                "template", "verify-email",
                "to", "buyer@example.com",
                "locale", "en",
                "variables", Map.of("name", "Sophea", "code", "123456", "expiresInMinutes", 10L)));

        rabbitTemplate.send(EventTopology.EVENTS_EXCHANGE, "email.requested.v1", message);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(logRowsFor("verify-email", "buyer@example.com")).isEqualTo(1);
            assertThat(sentTo("buyer@example.com")).hasSize(1);
            RenderedEmail sent = sentTo("buyer@example.com").getFirst();
            assertThat(sent.subject()).isEqualTo("Verify your email — Psara");
            assertThat(sent.html() + sent.text()).contains("Welcome to Psara").doesNotContain("KhmerCraft");
            assertThat(sent.html()).contains("123456");
            assertThat(sent.text()).contains("123456").contains("expires in 10 minutes");
        });
        assertThat(claimsFor(eventId)).isEqualTo(1);
    }

    @Test
    void passwordResetIsRenderedSentAndLogged() {
        UUID eventId = UUID.randomUUID();
        Message message = message(eventId, "email.requested.v1", Map.of(
                "template", "password-reset",
                "to", "reset@example.com",
                "locale", "en",
                "variables", Map.of(
                        "name", "Dara",
                        "resetUrl", "http://localhost:4200/reset-password?token=tok-1",
                        "expiresInMinutes", 30L)));

        rabbitTemplate.send(EventTopology.EVENTS_EXCHANGE, "email.requested.v1", message);

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(logRowsFor("password-reset", "reset@example.com")).isEqualTo(1);
            assertThat(sentTo("reset@example.com")).hasSize(1);
            RenderedEmail sent = sentTo("reset@example.com").getFirst();
            assertThat(sent.subject()).isEqualTo("Reset your password — Psara");
            assertThat(sent.html() + sent.text()).contains("your Psara password").doesNotContain("KhmerCraft");
            assertThat(sent.html()).contains("token=tok-1");
            assertThat(sent.text()).contains("token=tok-1");
        });
        assertThat(claimsFor(eventId)).isEqualTo(1);
    }

    @Test
    void duplicateDeliverySendsAndLogsOnce() {
        UUID eventId = UUID.randomUUID();
        Message message = message(eventId, "email.requested.v1", Map.of(
                "template", "verify-email",
                "to", "duplicate@example.com",
                "locale", "en",
                "variables", Map.of("name", "Nita", "code", "654321", "expiresInMinutes", 10L)));

        rabbitTemplate.send(EventTopology.EVENTS_EXCHANGE, "email.requested.v1", message);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(
                () -> assertThat(logRowsFor("verify-email", "duplicate@example.com")).isEqualTo(1));

        rabbitTemplate.send(EventTopology.EVENTS_EXCHANGE, "email.requested.v1", message);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(
                () -> assertThat(claimsFor(eventId)).isEqualTo(1));
        assertThat(logRowsFor("verify-email", "duplicate@example.com")).isEqualTo(1);
        assertThat(mailSender.sent().stream()
                        .filter(sent -> sent.to().equals("duplicate@example.com"))
                        .count())
                .isEqualTo(1);
    }

    @Test
    void unknownTypeIsSkippedWithoutClaimOrLog() {
        UUID eventId = UUID.randomUUID();
        Message message = message(eventId, "order.placed.v1", Map.of("orderId", UUID.randomUUID().toString()));

        consumer.consume(message);

        assertThat(claimsFor(eventId)).isZero();
        assertThat(logRowsFor("verify-email", "nobody@example.com")).isZero();
    }

    @Test
    void unknownTemplateIsPoisonAndReleasesClaim() {
        UUID eventId = UUID.randomUUID();
        Message message = message(eventId, "email.requested.v1", Map.of(
                "template", "no-such-template",
                "to", "poison@example.com",
                "locale", "en",
                "variables", Map.of()));

        assertThatThrownBy(() -> consumer.consume(message))
                .isInstanceOf(UnknownTemplateException.class);
        assertThat(claimsFor(eventId)).isZero();
        assertThat(logRowsFor("no-such-template", "poison@example.com")).isZero();
    }

    @Test
    void missingToIsPoison() {
        UUID eventId = UUID.randomUUID();
        Message message = message(eventId, "email.requested.v1", Map.of(
                "template", "verify-email",
                "locale", "en",
                "variables", Map.of("name", "X", "code", "111111", "expiresInMinutes", 10L)));

        assertThatThrownBy(() -> consumer.consume(message))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(claimsFor(eventId)).isZero();
    }

    @Test
    void malformedMessageIsReportedAsMalformed() {
        assertThatThrownBy(() -> consumer.consume(new Message("not json".getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(MalformedEventException.class);
    }

    /** Consumer side of the event contract (TD-010): each documented message becomes a complete email. */
    @Test
    void everyDocumentedExampleIsDelivered() {
        EventContract contract = EventContract.load();
        Set<String> documented = new TreeSet<>(contract.typesReceivedBy("notification-service"));
        documented.addAll(contract.typesSentBy("notification-service"));
        assertThat(EventContract.typesNamedIn(Path.of("src/main/java"))).isEqualTo(documented);

        assertThat(contract.examples(EmailRequestedConsumer.EVENT_TYPE)).isNotEmpty().allSatisfy(example -> {
            consumer.consume(new Message(example.toString().getBytes(StandardCharsets.UTF_8)));

            assertThat(sentTo(example.at("/data/to").asText())).singleElement().satisfies(mail ->
                    example.at("/data/variables").forEach(value ->
                            assertThat(mail.text()).contains(value.asText())));
        });
    }

    @Test
    void renderedMailCarriesNoLeftoverTemplateSyntax() {
        UUID eventId = UUID.randomUUID();
        consumer.consume(message(eventId, "email.requested.v1", Map.of(
                "template", "verify-email",
                "to", "clean@example.com",
                "locale", "en",
                "variables", Map.of("name", "Clean", "code", "222222", "expiresInMinutes", 10L))));

        List<RenderedEmail> sent = mailSender.sent().stream()
                .filter(mail -> mail.to().equals("clean@example.com"))
                .toList();
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst().html()).doesNotContain("${");
        assertThat(sent.getFirst().text()).doesNotContain("${");
        assertThat(sent.getFirst().html()).doesNotContain("{{");
    }
}
