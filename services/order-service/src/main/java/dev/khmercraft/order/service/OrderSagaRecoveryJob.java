package dev.khmercraft.order.service;

import dev.khmercraft.order.domain.OrderSaga;
import dev.khmercraft.order.repo.OrderRepository;
import dev.khmercraft.order.repo.OrderSagaRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reconciles orphaned stock reservations when a checkout crashes or fails compensation (P5-T15).
 */
@Component
public class OrderSagaRecoveryJob {

    private static final Logger log = LoggerFactory.getLogger(OrderSagaRecoveryJob.class);
    private static final Duration STALE_AGE = Duration.ofMinutes(2);

    private final OrderSagaRepository sagas;
    private final OrderRepository orders;
    private final CatalogOrderClient catalogClient;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public OrderSagaRecoveryJob(
            OrderSagaRepository sagas,
            OrderRepository orders,
            CatalogOrderClient catalogClient,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.sagas = sagas;
        this.orders = orders;
        this.catalogClient = catalogClient;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${khmercraft.order.recovery-interval-ms:60000}")
    public void scheduledReconcile() {
        reconcileOrphanedReservations();
    }

    public int reconcileOrphanedReservations() {
        Instant cutoff = clock.instant().minus(STALE_AGE);
        List<OrderSaga> stuck = sagas.findByStateAndUpdatedAtBefore("RESERVING", cutoff);
        int reconciled = 0;
        for (OrderSaga saga : stuck) {
            if (orders.existsById(saga.getOrderId())) {
                markState(saga.getOrderId(), "COMPLETED", null);
                reconciled++;
                continue;
            }
            if (catalogClient.releaseStockBestEffort(saga.getOrderId())) {
                markState(saga.getOrderId(), "COMPENSATED", null);
                reconciled++;
                log.info("Recovered orphaned stock reservation for order {}", saga.getOrderId());
            } else {
                markState(saga.getOrderId(), "RESERVING", "Stock release retry failed");
            }
        }
        return reconciled;
    }

    private void markState(java.util.UUID orderId, String state, String error) {
        transaction.executeWithoutResult(tx -> sagas.findByOrderId(orderId).ifPresent(saga -> {
            saga.setState(state);
            saga.setAttempts(saga.getAttempts() + 1);
            saga.setLastError(error);
            saga.setUpdatedAt(clock.instant());
        }));
    }
}
