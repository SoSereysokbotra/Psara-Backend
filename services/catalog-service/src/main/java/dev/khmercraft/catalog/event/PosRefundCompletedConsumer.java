package dev.khmercraft.catalog.event;

import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.repo.ProductRepository;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Puts the returned items of a POS refund back on the shelf (P11, Q-104): for each {@code returnToInventory}
 * line, stock goes up and the sold count down by the quantity, as the legacy refund did. A product of another
 * store, or one this service no longer has, is skipped.
 */
@Component
public class PosRefundCompletedConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "catalog.pos-refund-completed";
    public static final String EVENT_TYPE = "pos.refund.completed.v1";

    private static final Logger log = LoggerFactory.getLogger(PosRefundCompletedConsumer.class);

    private final ProductRepository products;

    public PosRefundCompletedConsumer(
            ProcessedEvents processedEvents, PlatformTransactionManager transactionManager, ProductRepository products) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.products = products;
    }

    record Line(UUID productId, Integer quantity, Boolean returnToInventory) {
    }

    record Payload(UUID refundId, UUID storeId, List<Line> lines) {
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
        if (payload.storeId() == null || payload.lines() == null) {
            throw new IllegalArgumentException(EVENT_TYPE + " requires storeId and lines");
        }
        Map<UUID, Integer> returned = new TreeMap<>();
        for (Line line : payload.lines()) {
            if (line.productId() == null || line.quantity() == null || line.quantity() <= 0) {
                throw new IllegalArgumentException(EVENT_TYPE + " lines require productId and a positive quantity");
            }
            if (!Boolean.FALSE.equals(line.returnToInventory())) {
                returned.merge(line.productId(), line.quantity(), Integer::sum);
            }
        }
        if (returned.isEmpty()) {
            return;
        }
        Map<UUID, Product> locked = products.findByIdInForUpdate(returned.keySet()).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        returned.forEach((productId, quantity) -> {
            Product product = locked.get(productId);
            if (product == null || !payload.storeId().equals(product.getStoreId())) {
                log.warn("POS refund {} returns product {} that store {} does not have here", payload.refundId(), productId,
                        payload.storeId());
                return;
            }
            product.releaseStock(quantity);
        });
    }
}
