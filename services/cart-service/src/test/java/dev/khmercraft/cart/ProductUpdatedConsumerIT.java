package dev.khmercraft.cart;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.cart.event.ProductUpdatedConsumer;
import dev.khmercraft.cart.service.CartCache;
import dev.khmercraft.cart.service.CartService;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.EventJson;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import dev.khmercraft.test.contract.EventContract;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

class ProductUpdatedConsumerIT extends CartIntegrationTest {

    @Autowired
    private ProcessedEvents processedEvents;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private CartService carts;

    @Autowired
    private CartCache cache;

    @BeforeEach
    void reset() {
        clearCarts();
    }

    @Test
    void supportedProductUpdatesInvalidateMatchingCartReferencesOnce() {
        postAs(USER_A, "/api/cart/items", Map.of("productId", PRODUCT, "quantity", 1));
        assertThat(cache.get(USER_A)).isPresent();
        BATCH_SIZES.clear();
        ProductUpdatedConsumer consumer =
                new ProductUpdatedConsumer(processedEvents, transactionManager, carts);
        UUID eventId = UUID.randomUUID();
        Message message = message(eventId, ProductUpdatedConsumer.EVENT_TYPE,
                Map.of("productId", PRODUCT, "storeId", SELLER, "changed", List.of("price")));

        consumer.consume(message);
        consumer.consume(message);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM processed_events WHERE consumer_group = ? AND event_id = ?",
                Integer.class, ProductUpdatedConsumer.CONSUMER_GROUP, eventId)).isEqualTo(1);
        getAs(USER_A, "/api/cart");
        assertThat(BATCH_SIZES).containsExactly(1);
    }

    @Test
    void unknownEventTypesAreSkippedWithoutAnIdempotencyClaim() {
        ProductUpdatedConsumer consumer =
                new ProductUpdatedConsumer(processedEvents, transactionManager, carts);
        UUID eventId = UUID.randomUUID();

        consumer.consume(message(eventId, "catalog.unhandled.v1", Map.of("productId", PRODUCT)));

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM processed_events WHERE consumer_group = ? AND event_id = ?",
                Integer.class, ProductUpdatedConsumer.CONSUMER_GROUP, eventId)).isZero();
    }

    @Test
    void everyDocumentedProductUpdateExampleIsAcceptedByTheConsumer() {
        EventContract contract = EventContract.load();
        assertThat(EventContract.typesNamedIn(Path.of("src/main/java")))
                .isEqualTo(contract.typesReceivedBy("cart-service"));
        assertThat(contract.examples(ProductUpdatedConsumer.EVENT_TYPE)).isNotEmpty().allSatisfy(example -> {
            assertThat(contract.violations(example.toString())).isEmpty();
            new ProductUpdatedConsumer(processedEvents, transactionManager, carts)
                    .consume(new Message(example.toString().getBytes(StandardCharsets.UTF_8)));
        });
    }

    private static Message message(UUID id, String type, Map<String, Object> data) {
        EventEnvelope envelope =
                new EventEnvelope(id, type, "catalog-service", "product/" + PRODUCT, Instant.now(), null, null, 1,
                        EventJson.toData(data));
        return new Message(EventJson.writeBytes(envelope));
    }
}
