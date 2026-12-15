package dev.khmercraft.reference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.contract.EventContract;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class ReferenceServiceIT extends AbstractIntegrationTest {

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    AmqpAdmin amqpAdmin;

    @Autowired
    RabbitTemplate rabbitTemplate;

    @DynamicPropertySource
    static void schemaProperties(DynamicPropertyRegistry properties) {
        properties.add("spring.flyway.schemas", () -> "reference_service");
        properties.add("spring.flyway.default-schema", () -> "reference_service");
        properties.add("spring.flyway.create-schemas", () -> true);
    }

    @Test
    void healthProbeIsHealthy() {
        ResponseEntity<String> response = http.getForEntity("/actuator/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void thePublishedEventMatchesTheContract() {
        EventContract contract = EventContract.load();
        Queue queue = new Queue("test.event-contract");
        amqpAdmin.declareQueue(queue);
        amqpAdmin.declareBinding(
                BindingBuilder.bind(queue).to(EventTopology.eventsExchange()).with("#"));

        http.postForEntity("/reference/ping", null, Map.class);

        Message message = rabbitTemplate.receive(queue.getName(), 10_000);
        assertThat(message).isNotNull();
        assertThat(contract.violations(new String(message.getBody(), StandardCharsets.UTF_8))).isEmpty();
        assertThat(EventContract.typesNamedIn(Path.of("src/main/java")))
                .isEqualTo(contract.typesSentBy("reference-service"));
    }

    @Test
    void requestPersistsStateAppendsAndPublishesOutboxEventWithTheSameTrace() {
        ResponseEntity<Map> response = http.postForEntity("/reference/ping", null, Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        UUID pingId = UUID.fromString(response.getBody().get("id").toString());
        String traceId = response.getBody().get("traceId").toString();
        assertThat(traceId).hasSize(32);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM reference_pings WHERE id = ?", Integer.class, pingId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM outbox_events WHERE aggregate_id = ? AND event_type = ?",
                        Integer.class,
                        pingId,
                        "platform.reference.pinged.v1"))
                .isEqualTo(1);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbcTemplate.queryForObject(
                        "SELECT published_at IS NOT NULL FROM outbox_events WHERE aggregate_id = ?",
                        Boolean.class,
                        pingId))
                .isTrue());

        String traceparent = jdbcTemplate.queryForObject(
                "SELECT headers ->> 'traceparent' FROM outbox_events WHERE aggregate_id = ?", String.class, pingId);
        assertThat(traceparent).isNotNull().startsWith("00-" + traceId + "-").endsWith("-01");
    }
}
