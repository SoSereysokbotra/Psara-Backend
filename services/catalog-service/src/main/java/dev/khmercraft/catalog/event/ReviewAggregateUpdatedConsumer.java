package dev.khmercraft.catalog.event;

import dev.khmercraft.catalog.service.ProductRatingService;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import java.math.BigDecimal;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Copies the rating aggregate of {@code review.aggregate.updated.v1} onto the product (BR-36). */
@Component
@ConditionalOnProperty(name = "khmercraft.catalog.review-aggregates.enabled", havingValue = "true")
public class ReviewAggregateUpdatedConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "catalog.review-aggregate-updated";
    public static final String EVENT_TYPE = "review.aggregate.updated.v1";

    private static final Logger log = LoggerFactory.getLogger(ReviewAggregateUpdatedConsumer.class);

    private final ProductRatingService ratings;

    public ReviewAggregateUpdatedConsumer(
            ProcessedEvents processedEvents,
            PlatformTransactionManager transactionManager,
            ProductRatingService ratings) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.ratings = ratings;
    }

    record Payload(UUID productId, UUID storeId, BigDecimal rating, Integer reviewCount) {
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
        if (payload.productId() == null || payload.rating() == null || payload.reviewCount() == null) {
            throw new IllegalArgumentException(EVENT_TYPE + " requires productId, rating and reviewCount");
        }
        if (!ratings.apply(payload.productId(), payload.rating(), payload.reviewCount())) {
            log.info("Rating event {} is for a product this service does not have", event.id());
        }
    }
}
