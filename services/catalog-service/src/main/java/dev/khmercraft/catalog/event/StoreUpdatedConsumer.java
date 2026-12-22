package dev.khmercraft.catalog.event;

import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.repo.ProductRepository;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import java.util.List;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Syncs denormalized {@code storeName} and {@code sellerName} on products when {@code store.updated.v1} arrives. */
@Component
public class StoreUpdatedConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "catalog.store-updated";
    public static final String EVENT_TYPE = "store.updated.v1";

    private final ProductRepository products;

    public StoreUpdatedConsumer(
            ProcessedEvents processedEvents,
            PlatformTransactionManager transactionManager,
            ProductRepository products) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.products = products;
    }

    record Payload(UUID storeId, String storeName) {
    }

    @RabbitListener(queues = CONSUMER_GROUP)
    public void onMessage(Message message) {
        consume(message);
    }

    @Override
    protected boolean supports(String type) {
        return EVENT_TYPE.equals(type);
    }

    @Override
    protected void handle(EventEnvelope event) {
        Payload payload = event.dataAs(Payload.class);
        if (payload.storeId() == null || payload.storeName() == null || payload.storeName().isBlank()) {
            throw new IllegalArgumentException(EVENT_TYPE + " requires storeId and storeName");
        }
        List<Product> matching = products.findByStoreId(payload.storeId());
        for (Product product : matching) {
            product.updateSellerNames(payload.storeName(), payload.storeName());
        }
        products.saveAll(matching);
    }
}
