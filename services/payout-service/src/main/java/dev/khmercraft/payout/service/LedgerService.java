package dev.khmercraft.payout.service;

import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.payout.client.OrderClient;
import dev.khmercraft.payout.client.OrderClient.OrderItem;
import dev.khmercraft.payout.client.OrderClient.SettlementOrder;
import dev.khmercraft.payout.domain.CollectedBy;
import dev.khmercraft.payout.domain.CommissionCalculator;
import dev.khmercraft.payout.domain.LedgerEntry;
import dev.khmercraft.payout.domain.LedgerStatus;
import dev.khmercraft.payout.domain.OrderRefund;
import dev.khmercraft.payout.domain.PlatformSettings;
import dev.khmercraft.payout.repo.LedgerRepository;
import dev.khmercraft.payout.repo.OrderRefundRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The payable ledger: accrual on delivery (P9-T4) and refund reversal (P9-T5). */
@Service
public class LedgerService {

    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);

    private final LedgerRepository ledger;
    private final OrderRefundRepository refunds;
    private final OrderClient orderClient;
    private final StoreDirectory stores;
    private final SettingsService settings;
    private final IdGenerator ids;
    private final Clock clock;

    public LedgerService(
            LedgerRepository ledger,
            OrderRefundRepository refunds,
            OrderClient orderClient,
            StoreDirectory stores,
            SettingsService settings,
            IdGenerator ids,
            Clock clock) {
        this.ledger = ledger;
        this.refunds = refunds;
        this.orderClient = orderClient;
        this.stores = stores;
        this.settings = settings;
        this.ids = ids;
        this.clock = clock;
    }

    private record StoreShare(UUID storeId, UUID sellerUserId, String storeName, BigDecimal gross) {
        StoreShare add(BigDecimal more) {
            return new StoreShare(storeId, sellerUserId, storeName, gross.add(more));
        }
    }

    /**
     * Accrues one ledger line per store for a delivered order. The order is always re-read from
     * order-service; any failure there propagates so the consumer retries and then dead-letters.
     *
     * @return the number of lines written; 0 when the order already has lines or is not payable (BR-22)
     */
    @Transactional
    public int accrue(UUID orderId, Instant occurredAt, Instant eventTime) {
        if (ledger.existsByOrderId(orderId)) {
            log.info("order {} already accrued; duplicate order.delivered ignored", orderId);
            return 0;
        }
        SettlementOrder order = orderClient.getOrder(orderId);
        Optional<CollectedBy> collectedBy = CommissionCalculator.collectedBy(order.paymentMethod());
        if (collectedBy.isEmpty() || !CommissionCalculator.eligible(
                order.orderStatus(), order.paymentStatus(), order.channel(), order.voided(), order.refundStatus())) {
            log.info("order {} is not payable (status {}, payment {}, method {}, channel {}, voided {}, refund {})",
                    orderId, order.orderStatus(), order.paymentStatus(), order.paymentMethod(), order.channel(),
                    order.voided(), order.refundStatus());
            return 0;
        }
        Instant deliveredAt = order.statusHistory().stream()
                .filter(change -> "DELIVERED".equals(change.status()) && change.at() != null)
                .map(OrderClient.StatusChange::at)
                .max(Comparator.naturalOrder())
                .orElse(occurredAt != null ? occurredAt : eventTime);
        Map<UUID, StoreShare> shares = sharesByStore(order);
        BigDecimal itemsTotal = shares.values().stream().map(StoreShare::gross).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal subtotal = order.subtotal() != null ? order.subtotal() : itemsTotal;
        BigDecimal total = order.totalAmount() != null ? order.totalAmount() : subtotal;
        BigDecimal orderRefunded = orZero(order.refundedAmount()).max(refunds.totalRefunded(orderId));
        PlatformSettings current = settings.current();
        Instant now = clock.instant();
        for (StoreShare share : shares.values()) {
            stores.remember(share.storeId(), share.storeName(), share.sellerUserId());
            LedgerEntry line = new LedgerEntry(ids.nextId(), new LedgerEntry.OrderShare(
                    orderId, order.orderNumber(), share.storeId(), share.sellerUserId(), order.paymentMethod(),
                    collectedBy.get(), deliveredAt, cents(subtotal), cents(total), cents(share.gross())), now);
            line.resettle(orderRefunded, current.getCommissionRate(), current.getHoldDays(), now);
            ledger.save(line);
        }
        ledger.flush();
        return shares.size();
    }

    /**
     * Records one refund event and re-settles the order's unpaid lines. Refund events carry the
     * amount of that refund, not a running total, so the order total is the sum of the rows.
     * Lines already in a payout keep their frozen figures; the refund applies if that payout is
     * cancelled, and a refund after payment is reported, not clawed back (Q-80).
     */
    @Transactional
    public void recordRefund(UUID eventId, UUID orderId, BigDecimal amount, Instant refundedAt) {
        Objects.requireNonNull(orderId, "orderId must not be null");
        if (amount == null || amount.signum() < 0) {
            throw new IllegalArgumentException("payment.refunded.v1 needs a non-negative amount");
        }
        if (refunds.existsByEventId(eventId)) {
            return;
        }
        Instant now = clock.instant();
        refunds.saveAndFlush(new OrderRefund(ids.nextId(), eventId, orderId, cents(amount),
                refundedAt != null ? refundedAt : now, now));
        BigDecimal orderRefunded = refunds.totalRefunded(orderId);
        PlatformSettings current = settings.current();
        for (LedgerEntry line : ledger.findByOrderId(orderId)) {
            if (line.getStatus() == LedgerStatus.IN_PAYOUT || line.getStatus() == LedgerStatus.PAID) {
                log.warn("refund on order {} arrived after store {} line was locked in a payout (status {})",
                        orderId, line.getStoreId(), line.getStatus());
            }
            line.resettle(orderRefunded, current.getCommissionRate(), current.getHoldDays(), now);
        }
    }

    /** Puts released lines back into the open ledger at the current settings and refunds (BR-25). */
    void reopen(Collection<LedgerEntry> lines, PlatformSettings current, Instant now) {
        for (LedgerEntry line : lines) {
            line.lockInto(LedgerStatus.PENDING, now);
            line.resettle(refunds.totalRefunded(line.getOrderId()), current.getCommissionRate(), current.getHoldDays(), now);
        }
    }

    private static Map<UUID, StoreShare> sharesByStore(SettlementOrder order) {
        Map<UUID, StoreShare> shares = new LinkedHashMap<>();
        for (OrderItem item : order.items()) {
            if (item.sellerId() == null) {
                continue;
            }
            if (item.sellerUserId() == null) {
                throw new IllegalStateException("order " + order.id() + " item has no sellerUserId");
            }
            BigDecimal amount = item.subtotal() != null
                    ? item.subtotal()
                    : orZero(item.price()).multiply(BigDecimal.valueOf(item.quantity() == null ? 0 : item.quantity()));
            shares.merge(item.sellerId(),
                    new StoreShare(item.sellerId(), item.sellerUserId(), item.storeName(), amount),
                    (existing, added) -> existing.add(added.gross()));
        }
        return shares;
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static BigDecimal cents(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
