package dev.khmercraft.store.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.store.StoreIntegrationTest;
import dev.khmercraft.test.contract.EventContract;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;

/** BUG-044: a paid subscription period reaches the store's own plan and expiry. */
class SubscriptionPaidConsumerIT extends StoreIntegrationTest {

    private final JsonNode example = EventContract.load().examples(SubscriptionPaidConsumer.EVENT_TYPE).getFirst();

    @Autowired
    private RabbitTemplate rabbit;

    @Autowired
    private SubscriptionPaidConsumer consumer;

    @Test
    void aPaidPeriodBecomesTheStoresPlanUntilItsEnd() {
        clayStore();
        rabbit.send(EventTopology.EVENTS_EXCHANGE, SubscriptionPaidConsumer.EVENT_TYPE,
                message(paid(CLAY_STORE, "PREMIUM", "2027-01-31T03:40:00Z")));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(plan(CLAY_STORE)).isEqualTo("PREMIUM|2027-01-31 03:40:00+00"));
    }

    @Test
    void anOlderOrRepeatedPeriodChangesNothingAndAnUnknownStoreIsSkipped() {
        clayStore();
        ObjectNode newer = paid(CLAY_STORE, "STANDARD", "2027-03-01T00:00:00Z");
        consumer.consume(message(newer));
        consumer.consume(message(newer));
        consumer.consume(message(paid(CLAY_STORE, "PREMIUM", "2027-02-01T00:00:00Z")));
        consumer.consume(message(paid(UUID.randomUUID(), "PREMIUM", "2027-04-01T00:00:00Z")));

        assertThat(plan(CLAY_STORE)).isEqualTo("STANDARD|2027-03-01 00:00:00+00");
    }

    @Test
    void anEventWithoutItsPeriodIsPoison() {
        clayStore();
        ObjectNode broken = paid(CLAY_STORE, "STANDARD", "2027-03-01T00:00:00Z");
        ((ObjectNode) broken.get("data")).remove("periodEnd");
        assertThatThrownBy(() -> consumer.consume(message(broken))).isInstanceOf(IllegalArgumentException.class);
        assertThat(plan(CLAY_STORE)).startsWith("STARTER|");
    }

    private String plan(UUID store) {
        return jdbc.queryForObject("SELECT subscription_plan || '|' || coalesce((plan_expires_at AT TIME ZONE 'UTC')::text"
                + " || '+00', '') FROM stores WHERE id = ?", String.class, store);
    }

    private ObjectNode paid(UUID store, String plan, String periodEnd) {
        ObjectNode event = example.deepCopy();
        event.put("id", UUID.randomUUID().toString());
        ObjectNode data = (ObjectNode) event.get("data");
        data.put("storeId", store.toString());
        data.put("plan", plan);
        data.put("periodEnd", periodEnd);
        return event;
    }

    private static Message message(JsonNode event) {
        return new Message(event.toString().getBytes(StandardCharsets.UTF_8));
    }
}
