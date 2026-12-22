package dev.khmercraft.promotion.event;

import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import dev.khmercraft.promotion.service.SlideService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * P10-T9: a settled slide payment sets {@code isPaid} once (BR-47). Order payments carry no
 * {@code slideId} and are acknowledged without effect.
 */
@Component
public class PaymentSucceededConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "promotion.payment-succeeded";
    public static final String PAYMENT_SUCCEEDED = "payment.succeeded.v1";

    private final SlideService slides;

    public PaymentSucceededConsumer(
            ProcessedEvents processedEvents, PlatformTransactionManager transactionManager, SlideService slides) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.slides = slides;
    }

    record Payload(UUID paymentId, UUID slideId, BigDecimal amount, Instant paidAt) {
    }

    @RabbitListener(queues = CONSUMER_GROUP)
    public void onMessage(Message message) {
        consume(message);
    }

    @Override
    protected boolean supports(String type) {
        return PAYMENT_SUCCEEDED.equals(type);
    }

    @Override
    protected void handle(EventEnvelope event) {
        Payload payload = event.dataAs(Payload.class);
        if (payload.slideId() == null) {
            return;
        }
        slides.settle(payload.slideId(), payload.paymentId(), payload.amount(), payload.paidAt());
    }
}
