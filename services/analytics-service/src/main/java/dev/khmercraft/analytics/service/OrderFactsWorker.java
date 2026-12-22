package dev.khmercraft.analytics.service;

import dev.khmercraft.analytics.client.OrderClient;
import dev.khmercraft.analytics.client.OrderClient.OrderSnapshot;
import dev.khmercraft.analytics.domain.StoreDay;
import dev.khmercraft.analytics.service.OrderRefreshQueue.Claim;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reads each marked order from order-service (outside any transaction, A-6), then writes its facts and rebuilds the
 * touched rollups in one transaction (Q-117). The order as it is now is the truth, so replays and late events converge
 * (ANA-2, ANA-3). A failure is retried after 30 s, doubling to 30 min, and never given up: a fact must not go missing.
 */
// TODO(decision): Q-117 — facts are refreshed from GET /internal/orders/{id} after the event, never given up; an order
// order-service does not know is dropped.
@Service
public class OrderFactsWorker {

    static final Duration FIRST_RETRY = Duration.ofSeconds(30);
    static final Duration MAX_RETRY = Duration.ofMinutes(30);
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Logger log = LoggerFactory.getLogger(OrderFactsWorker.class);

    private final OrderRefreshQueue queue;
    private final OrderClient orders;
    private final FactStore facts;
    private final Rollups rollups;
    private final TransactionTemplate transactions;
    private final int batchSize;

    public OrderFactsWorker(OrderRefreshQueue queue, OrderClient orders, FactStore facts, Rollups rollups,
            PlatformTransactionManager transactionManager,
            @Value("${khmercraft.analytics.refresh.batch-size:20}") int batchSize) {
        this.queue = queue;
        this.orders = orders;
        this.facts = facts;
        this.rollups = rollups;
        this.transactions = new TransactionTemplate(transactionManager);
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${khmercraft.analytics.refresh.interval:5s}",
            initialDelayString = "${khmercraft.analytics.refresh.interval:5s}")
    public void run() {
        refreshDue();
    }

    /** Processes one batch; answers how many orders were claimed. */
    public int refreshDue() {
        List<Claim> claimed = queue.claim(batchSize, LEASE);
        claimed.forEach(this::refresh);
        return claimed.size();
    }

    private void refresh(Claim claim) {
        try {
            Optional<OrderSnapshot> order = orders.find(claim.orderId());
            transactions.executeWithoutResult(tx -> {
                if (order.isPresent()) {
                    Set<StoreDay> touched = facts.applyOrder(order.get());
                    rollups.rebuild(touched);
                } else {
                    log.warn("order {} is unknown to order-service; no facts written", claim.orderId());
                }
                queue.done(claim);
            });
        } catch (RuntimeException failed) {
            log.warn("order {} facts not refreshed (attempt {}): {}", claim.orderId(), claim.attempts(), failed.toString());
            queue.retry(claim, backoff(claim.attempts()), failed.toString());
        }
    }

    static Duration backoff(int attempts) {
        long factor = 1L << Math.min(Math.max(attempts - 1, 0), 10);
        Duration delay = FIRST_RETRY.multipliedBy(factor);
        return delay.compareTo(MAX_RETRY) > 0 ? MAX_RETRY : delay;
    }
}
