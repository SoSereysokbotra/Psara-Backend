package dev.khmercraft.catalog.event;

import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Idempotently records {@code media.ready.v1} events for catalog media awareness. */
@Component
public class MediaReadyConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "catalog.media-ready";
    public static final String EVENT_TYPE = "media.ready.v1";

    private static final Logger log = LoggerFactory.getLogger(MediaReadyConsumer.class);

    public MediaReadyConsumer(ProcessedEvents processedEvents, PlatformTransactionManager transactionManager) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
    }

    record Payload(UUID mediaId, UUID ownerUserId, String kind) {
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
        if (payload.mediaId() == null) {
            throw new IllegalArgumentException(EVENT_TYPE + " requires mediaId");
        }
        log.debug("Catalog observed media.ready.v1 for {}", payload.mediaId());
    }
}
