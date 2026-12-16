package dev.khmercraft.cart.event;

import dev.khmercraft.cart.service.CartService;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import java.util.List;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Invalidates cached cart references for products changed by catalog-service. */
@Component
@ConditionalOnProperty(name = "khmercraft.cart.product-updates.enabled", havingValue = "true")
public class ProductUpdatedConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "cart.product-updated";
    public static final String EVENT_TYPE = "product.updated.v1";

    private final CartService carts;

    public ProductUpdatedConsumer(
            ProcessedEvents processedEvents,
            PlatformTransactionManager transactionManager,
            CartService carts) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.carts = carts;
    }

    record Payload(UUID productId, UUID storeId, List<String> changed) {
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
        if (payload.productId() == null || payload.storeId() == null || payload.changed() == null) {
            throw new IllegalArgumentException(EVENT_TYPE + " requires productId, storeId and changed");
        }
        carts.invalidateForProduct(payload.productId());
    }
}
