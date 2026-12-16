package dev.khmercraft.store.event;

import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import dev.khmercraft.store.service.SellerStoreService;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Reacts to {@code user.registered.v1} when it carries the wish for a store; a buyer's does not. */
@Component
public class SellerRegisteredConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "store.seller-registered";
    public static final String EVENT_TYPE = "user.registered.v1";

    private final SellerStoreService sellerStores;

    public SellerRegisteredConsumer(
            ProcessedEvents processedEvents,
            PlatformTransactionManager transactionManager,
            SellerStoreService sellerStores) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.sellerStores = sellerStores;
    }

    record Payload(UUID userId, SellerStoreService.RequestedStore sellerIntent) {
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
        SellerStoreService.RequestedStore intent = payload.sellerIntent();
        if (intent == null) {
            return;
        }
        if (payload.userId() == null || intent.storeId() == null || intent.slug() == null
                || intent.storeName() == null) {
            throw new IllegalArgumentException(
                    EVENT_TYPE + " with a sellerIntent requires userId, storeId, slug and storeName");
        }
        sellerStores.create(payload.userId(), intent);
    }
}
