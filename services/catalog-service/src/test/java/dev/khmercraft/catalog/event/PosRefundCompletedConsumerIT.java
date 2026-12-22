package dev.khmercraft.catalog.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.contract.EventContract;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code pos.refund.completed.v1} puts returned items back in stock (P11, Q-104). */
class PosRefundCompletedConsumerIT extends AbstractIntegrationTest {

    private final EventContract contract = EventContract.load();
    private final JsonNode example = contract.examples(PosRefundCompletedConsumer.EVENT_TYPE).getFirst();

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PosRefundCompletedConsumer consumer;

    @BeforeEach
    void productOfTheExample() {
        removeProduct();
        jdbcTemplate.update("""
                INSERT INTO products (id, store_id, seller_user_id, seller_name, name, slug, price, category, status,
                                      stock, sold_count)
                VALUES (?::uuid, ?::uuid, gen_random_uuid(), 'Seller', 'Silk Krama', 'silk-krama-pos', 12.50, 'Weaving',
                        'ACTIVE', 3, 5)
                """, productId(), example.at("/data/storeId").asText());
    }

    @AfterEach
    void removeProduct() {
        jdbcTemplate.update("DELETE FROM products WHERE id = ?::uuid", productId());
    }

    @Test
    void publishedRefundRestocksTheReturnedQuantity() {
        rabbitTemplate.send(EventTopology.EVENTS_EXCHANGE, PosRefundCompletedConsumer.EVENT_TYPE,
                message(withId(UUID.randomUUID())));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertStock(4, 4));
    }

    @Test
    void aRedeliveredRefundIsNotRestockedTwice() {
        Message message = message(withId(UUID.randomUUID()));
        consumer.consume(message);
        consumer.consume(message);

        assertStock(4, 4);
    }

    @Test
    void keptItemsAndOtherStoresProductsAreNotRestocked() {
        ObjectNode kept = withId(UUID.randomUUID());
        ((ObjectNode) kept.at("/data/lines").get(0)).put("returnToInventory", false);
        consumer.consume(message(kept));
        assertStock(3, 5);

        ObjectNode otherStore = withId(UUID.randomUUID());
        ((ObjectNode) otherStore.get("data")).put("storeId", UUID.randomUUID().toString());
        consumer.consume(message(otherStore));
        assertStock(3, 5);

        ObjectNode unknown = withId(UUID.randomUUID());
        ((ObjectNode) unknown.at("/data/lines").get(0)).put("productId", UUID.randomUUID().toString());
        consumer.consume(message(unknown));
        assertStock(3, 5);
    }

    @Test
    void aLineWithoutQuantityIsPoison() {
        ObjectNode broken = withId(UUID.randomUUID());
        ((ObjectNode) broken.at("/data/lines").get(0)).remove("quantity");
        assertThatThrownBy(() -> consumer.consume(message(broken))).isInstanceOf(IllegalArgumentException.class);

        ObjectNode noLines = withId(UUID.randomUUID());
        ((ObjectNode) noLines.get("data")).remove("lines");
        assertThatThrownBy(() -> consumer.consume(message(noLines))).isInstanceOf(IllegalArgumentException.class);
        assertStock(3, 5);
    }

    @Test
    void theExampleMatchesItsSchema() {
        assertThat(contract.violations(example.toString())).isEmpty();
        assertThat(((ArrayNode) example.at("/data/lines")).size()).isEqualTo(1);
    }

    private String productId() {
        return example.at("/data/lines/0/productId").asText();
    }

    private ObjectNode withId(UUID eventId) {
        ObjectNode event = example.deepCopy();
        event.put("id", eventId.toString());
        return event;
    }

    private static Message message(JsonNode event) {
        return new Message(event.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void assertStock(int stock, int soldCount) {
        var row = jdbcTemplate.queryForMap("SELECT stock, sold_count FROM products WHERE id = ?::uuid", productId());
        assertThat(row.get("stock")).isEqualTo(stock);
        assertThat(row.get("sold_count")).isEqualTo(soldCount);
    }
}
