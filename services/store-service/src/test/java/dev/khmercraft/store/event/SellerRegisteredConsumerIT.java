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
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/** The store half of AUTH-12: {@code user.registered.v1} with a sellerIntent opens the store. */
class SellerRegisteredConsumerIT extends StoreIntegrationTest {

    private final EventContract contract = EventContract.load();
    private final List<JsonNode> examples = contract.examples(SellerRegisteredConsumer.EVENT_TYPE);

    @Autowired
    private RabbitTemplate rabbit;

    @Autowired
    private AmqpAdmin admin;

    @Autowired
    private SellerRegisteredConsumer consumer;

    @Test
    void auth12ARegisteredSellerGetsTheStoreTheyWerePromised() {
        ObjectNode event = seller(STRANGER, UUID.randomUUID());
        rabbit.send(EventTopology.EVENTS_EXCHANGE, SellerRegisteredConsumer.EVENT_TYPE, message(event));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(get("/api/sellers/stores/angkor-silk-studio").getStatusCode().value()).isEqualTo(200));

        UUID owner = UUID.fromString(event.at("/data/userId").asText());
        JsonNode store = getAs(owner, "/api/sellers/my-stores").getBody().path(0);
        assertThat(store.path("id")).isEqualTo(event.at("/data/sellerIntent/storeId"));
        assertThat(store.path("storeName").asText()).isEqualTo("Angkor Silk Studio");
        assertThat(store.path("category").asText()).isEqualTo("Weaving");
        assertThat(store.path("onboardingStatus").asText()).isEqualTo("COMPLETED");
        assertThat(store.path("subscriptionPlan").asText()).isEqualTo("STARTER");
        assertThat(store.path("verificationStatus").asText()).isEqualTo("UNVERIFIED");
    }

    @Test
    void theStoreAndItsEventAreWrittenTogetherAndOnlyOnce() {
        ObjectNode event = seller(UUID.randomUUID(), UUID.randomUUID());
        consumer.consume(message(event));
        consumer.consume(message(event));
        event.put("id", UUID.randomUUID().toString());
        consumer.consume(message(event));

        assertThat(count("stores")).isEqualTo(1);
        List<String> published = jdbc.queryForList(
                "SELECT payload::text FROM outbox_events WHERE event_type = 'store.created.v1'", String.class);
        assertThat(published).hasSize(1);
        assertThat(published.getFirst()).contains(event.at("/data/sellerIntent/storeId").asText())
                .contains("angkor-silk-studio").doesNotContain("seller@example.com");
    }

    @Test
    void thePublishedEventMatchesTheContract() {
        Queue capture = new Queue("test.store-events." + UUID.randomUUID());
        admin.declareQueue(capture);
        admin.declareBinding(BindingBuilder.bind(capture).to(EventTopology.eventsExchange()).with("store.#"));
        try {
            consumer.consume(message(seller(UUID.randomUUID(), UUID.randomUUID())));
            Message published = rabbit.receive(capture.getName(), 15_000);
            assertThat(published).isNotNull();
            assertThat(contract.violations(new String(published.getBody(), StandardCharsets.UTF_8))).isEmpty();
        } finally {
            admin.deleteQueue(capture.getName());
        }
    }

    @Test
    void aTakenSlugGetsTheNextFreeNumber() {
        for (int i = 0; i < 3; i++) {
            consumer.consume(message(seller(UUID.randomUUID(), UUID.randomUUID())));
        }
        assertThat(jdbc.queryForList("SELECT slug FROM stores ORDER BY slug", String.class))
                .containsExactly("angkor-silk-studio", "angkor-silk-studio-2", "angkor-silk-studio-3");
    }

    @Test
    void anotherSellersStoreIdIsRefusedAndThatStoreStaysAsItIs() {
        UUID store = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        consumer.consume(message(seller(owner, store)));

        Message clash = message(seller(UUID.randomUUID(), store));
        assertThatThrownBy(() -> consumer.consume(clash)).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.queryForObject("SELECT user_id FROM stores WHERE id = ?", UUID.class, store))
                .isEqualTo(owner);
    }

    @Test
    void aSellerWhoseApplicationWasApprovedStartsVerified() {
        UUID owner = UUID.randomUUID();
        jdbc.update("INSERT INTO seller_applications (id, user_id, first_name, last_name, phone_number, province, "
                + "primary_category, status) VALUES (gen_random_uuid(), ?, 'Dara', 'Kim', '+85512000000', 'Kampot', "
                + "'Weaving', 'APPROVED')", owner);
        consumer.consume(message(seller(owner, UUID.randomUUID())));
        assertThat(get("/api/sellers/stores/angkor-silk-studio").getBody().path("isVerified").asBoolean()).isTrue();
    }

    @Test
    void aBuyerGetsNoStoreAndAnIncompleteWishIsPoison() {
        ObjectNode buyer = examples.get(0).deepCopy();
        buyer.put("id", UUID.randomUUID().toString());
        consumer.consume(message(buyer));

        ObjectNode incomplete = seller(UUID.randomUUID(), UUID.randomUUID());
        ((ObjectNode) incomplete.at("/data/sellerIntent")).remove("slug");
        assertThatThrownBy(() -> consumer.consume(message(incomplete))).isInstanceOf(IllegalArgumentException.class);

        assertThat(count("stores")).isZero();
    }

    @Test
    void theContractNamesExactlyTheEventsOfThisService() {
        TreeSet<String> documented = new TreeSet<>(contract.typesReceivedBy("store-service"));
        documented.addAll(contract.typesSentBy("store-service"));
        assertThat(EventContract.typesNamedIn(Path.of("src/main/java"))).isEqualTo(documented);
        examples.forEach(example -> assertThat(contract.violations(example.toString())).isEmpty());
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private ObjectNode seller(UUID owner, UUID store) {
        ObjectNode event = examples.get(1).deepCopy();
        event.put("id", UUID.randomUUID().toString());
        ((ObjectNode) event.get("data")).put("userId", owner.toString());
        ((ObjectNode) event.at("/data/sellerIntent")).put("storeId", store.toString());
        return event;
    }

    private static Message message(JsonNode event) {
        return new Message(event.toString().getBytes(StandardCharsets.UTF_8));
    }
}
