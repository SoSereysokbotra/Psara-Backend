package dev.khmercraft.store.event;

import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import dev.khmercraft.store.domain.Store;
import dev.khmercraft.store.repo.StoreRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Applies store-level rating aggregates from {@code review.aggregate.updated.v1} (Q-73, BR-36). */
@Component
public class ReviewAggregateUpdatedConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "store.review-aggregate-updated";
    public static final String EVENT_TYPE = "review.aggregate.updated.v1";

    private static final Logger log = LoggerFactory.getLogger(ReviewAggregateUpdatedConsumer.class);

    private final StoreRepository stores;
    private final Clock clock;

    public ReviewAggregateUpdatedConsumer(
            ProcessedEvents processedEvents,
            PlatformTransactionManager transactionManager,
            StoreRepository stores,
            Clock clock) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.stores = stores;
        this.clock = clock;
    }

    record Payload(
            UUID productId,
            UUID storeId,
            BigDecimal rating,
            Integer reviewCount,
            BigDecimal storeRating,
            Integer storeReviewCount) {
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
        if (payload.storeId() == null) {
            throw new IllegalArgumentException(EVENT_TYPE + " requires storeId");
        }
        BigDecimal effectiveRating = payload.storeRating() != null ? payload.storeRating() : payload.rating();
        Integer effectiveCount = payload.storeReviewCount() != null ? payload.storeReviewCount() : payload.reviewCount();
        if (effectiveRating == null || effectiveCount == null) {
            throw new IllegalArgumentException(EVENT_TYPE + " requires store rating and count");
        }
        Store store = stores.findById(payload.storeId()).orElse(null);
        if (store == null) {
            log.info("Rating event {} is for a store this service does not have", event.id());
            return;
        }
        store.updateRating(effectiveRating, effectiveCount, clock.instant());
        stores.save(store);
    }
}
