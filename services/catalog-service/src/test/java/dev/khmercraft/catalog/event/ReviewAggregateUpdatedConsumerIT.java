package dev.khmercraft.catalog.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.khmercraft.messaging.EventTopology;
import dev.khmercraft.test.AbstractIntegrationTest;
import dev.khmercraft.test.contract.EventContract;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** {@code review.aggregate.updated.v1} from the exchange to the product row, with the P8 flag on. */
@TestPropertySource(properties = "khmercraft.catalog.review-aggregates.enabled=true")
class ReviewAggregateUpdatedConsumerIT extends AbstractIntegrationTest {

    private final EventContract contract = EventContract.load();
    private final JsonNode example = contract.examples(ReviewAggregateUpdatedConsumer.EVENT_TYPE).getFirst();

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ReviewAggregateUpdatedConsumer consumer;

    @BeforeEach
    void productOfTheExample() {
        removeProduct();
        jdbcTemplate.update("""
                INSERT INTO products (id, store_id, seller_user_id, seller_name, name, slug, price, category, status)
                VALUES (?::uuid, gen_random_uuid(), gen_random_uuid(), 'Seller', 'Reviewed', 'reviewed', 5, 'Weaving', 'ACTIVE')
                """, productId());
    }

    @AfterEach
    void removeProduct() {
        jdbcTemplate.update("DELETE FROM products WHERE id = ?::uuid", productId());
    }

    @Test
    void publishedAggregateReachesTheProduct() {
        rabbitTemplate.send(EventTopology.EVENTS_EXCHANGE, ReviewAggregateUpdatedConsumer.EVENT_TYPE,
                message(withId(UUID.randomUUID())));

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertRating(
                example.at("/data/rating").decimalValue(), example.at("/data/reviewCount").asInt()));
    }

    @Test
    void aRedeliveredEventIsNotAppliedAgain() {
        Message message = message(withId(UUID.randomUUID()));
        consumer.consume(message);
        jdbcTemplate.update("UPDATE products SET rating = 1, review_count = 1 WHERE id = ?::uuid", productId());

        consumer.consume(message);

        assertRating(BigDecimal.ONE, 1);
    }

    @Test
    void anUnknownProductIsIgnoredAndAMissingFieldIsPoison() {
        ObjectNode unknown = withId(UUID.randomUUID());
        ((ObjectNode) unknown.get("data")).put("productId", UUID.randomUUID().toString());
        consumer.consume(message(unknown));
        assertRating(BigDecimal.ZERO, 0);

        ObjectNode incomplete = withId(UUID.randomUUID());
        ((ObjectNode) incomplete.get("data")).remove("rating");
        assertThatThrownBy(() -> consumer.consume(message(incomplete))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theDocumentedEventsAreTheOnesConsumed() {
        java.util.Set<String> documented = new java.util.TreeSet<>();
        documented.addAll(contract.typesReceivedBy("catalog-service"));
        documented.addAll(contract.typesSentBy("catalog-service"));
        assertThat(EventContract.typesNamedIn(Path.of("src/main/java"))).isEqualTo(documented);
        assertThat(contract.violations(example.toString())).isEmpty();
    }

    private String productId() {
        return example.at("/data/productId").asText();
    }

    private ObjectNode withId(UUID eventId) {
        ObjectNode event = example.deepCopy();
        event.put("id", eventId.toString());
        return event;
    }

    private static Message message(JsonNode event) {
        return new Message(event.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void assertRating(BigDecimal rating, int reviewCount) {
        var row = jdbcTemplate.queryForMap("SELECT rating, review_count FROM products WHERE id = ?::uuid", productId());
        assertThat((BigDecimal) row.get("rating")).isEqualByComparingTo(rating);
        assertThat(row.get("review_count")).isEqualTo(reviewCount);
    }
}
