package dev.khmercraft.store.event;

import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import dev.khmercraft.store.domain.Store;
import dev.khmercraft.store.domain.SubscriptionPlan;
import dev.khmercraft.store.repo.StoreRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Keeps the store's plan and its expiry in step with payment-service (BUG-044): a paid period from
 * {@code subscription.paid.v1} becomes the store's plan until {@code periodEnd}, as the legacy payment callback did.
 */
@Component
public class SubscriptionPaidConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "store.subscription-paid";
    public static final String EVENT_TYPE = "subscription.paid.v1";

    private static final Logger log = LoggerFactory.getLogger(SubscriptionPaidConsumer.class);

    private final StoreRepository stores;
    private final Clock clock;

    public SubscriptionPaidConsumer(ProcessedEvents processedEvents, PlatformTransactionManager transactionManager,
            StoreRepository stores, Clock clock) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.stores = stores;
        this.clock = clock;
    }

    record Payload(UUID storeId, SubscriptionPlan plan, Instant periodEnd) {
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
        if (payload.storeId() == null || payload.plan() == null || payload.periodEnd() == null) {
            throw new IllegalArgumentException(EVENT_TYPE + " requires storeId, plan and periodEnd");
        }
        Store store = stores.findById(payload.storeId()).orElse(null);
        if (store == null) {
            log.info("Subscription event {} is for a store this service does not have", event.id());
            return;
        }
        if (store.applyPaidPlan(payload.plan(), payload.periodEnd(), clock.instant())) {
            stores.save(store);
        }
    }
}
