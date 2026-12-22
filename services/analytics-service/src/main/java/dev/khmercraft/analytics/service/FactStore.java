package dev.khmercraft.analytics.service;

import dev.khmercraft.analytics.client.OrderClient.Line;
import dev.khmercraft.analytics.client.OrderClient.OrderSnapshot;
import dev.khmercraft.analytics.client.OrderClient.StatusChange;
import dev.khmercraft.analytics.domain.DateRange;
import dev.khmercraft.analytics.domain.RefundAllocation;
import dev.khmercraft.analytics.domain.StoreDay;
import dev.khmercraft.common.domain.IdGenerator;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * {@code fact_sales}: one row per order line, keyed by {@code order_line_id} (§21.6). A repeated write updates the
 * row's status, refunded amount and delivery time and never adds a second row (ANA-1, ANA-2). Commission stays 0:
 * payout-service owns it and no event carries it (Q-118). Runs in the caller's transaction and answers the
 * store-days whose rollups must be rebuilt.
 */
// TODO(decision): Q-118 — commission is 0 (payout-service owns it), a refund is spread over the lines in proportion and
// capped at their total, POS line ids are derived from the sale, and product names are kept on the fact.
@Component
public class FactStore {

    public static final String POS = "POS";
    private static final Logger log = LoggerFactory.getLogger(FactStore.class);

    /** One POS sale line as {@code pos.sale.completed.v1} carries it. */
    public record PosLine(UUID productId, int quantity, BigDecimal lineTotal) {
    }

    /** One refunded POS line as {@code pos.refund.completed.v1} carries it. */
    public record PosRefundLine(UUID productId, BigDecimal lineTotal) {
    }

    private final JdbcTemplate jdbc;
    private final IdGenerator ids;

    public FactStore(JdbcTemplate jdbc, IdGenerator ids) {
        this.jdbc = jdbc;
        this.ids = ids;
    }

    /** Writes an online order's lines as order-service shows them now. */
    public Set<StoreDay> applyOrder(OrderSnapshot order) {
        List<Line> lines = order.lines().stream()
                .filter(line -> line.lineId() != null && line.productId() != null && line.storeId() != null)
                .toList();
        if (lines.size() < order.lines().size()) {
            log.warn("order {}: {} line(s) without a store or product are left out of the facts", order.id(),
                    order.lines().size() - lines.size());
        }
        List<BigDecimal> refunded = RefundAllocation.allocate(order.refundedAmount(),
                lines.stream().map(Line::subtotal).toList());
        String status = order.voided() ? "VOIDED" : order.orderStatus();
        Instant deliveredAt = order.statusHistory().stream()
                .filter(change -> "DELIVERED".equals(change.status()) && change.at() != null)
                .map(StatusChange::at)
                .max(Comparator.naturalOrder())
                .orElse(null);
        Set<StoreDay> touched = new LinkedHashSet<>();
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            BigDecimal gross = cents(line.subtotal());
            jdbc.update("""
                    INSERT INTO fact_sales (id, order_id, order_line_id, order_number, store_id, product_id, buyer_id, channel,
                        payment_method, status, quantity, gross, refunded, commission, net, ordered_at, delivered_at, product_name)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?)
                    ON CONFLICT (order_line_id) DO UPDATE SET status = EXCLUDED.status, refunded = EXCLUDED.refunded,
                        net = EXCLUDED.net, delivered_at = EXCLUDED.delivered_at""",
                    ids.nextId(), order.id(), line.lineId(), order.orderNumber(), line.storeId(), line.productId(),
                    order.buyerId(), Objects.requireNonNullElse(order.channel(), "MARKETPLACE"), order.paymentMethod(), status,
                    line.quantity(), gross, refunded.get(i), gross.subtract(refunded.get(i)), Timestamp.from(order.createdAt()),
                    deliveredAt == null ? null : Timestamp.from(deliveredAt), line.productName());
            touched.add(new StoreDay(line.storeId(), DateRange.day(order.createdAt())));
        }
        return touched;
    }

    /**
     * Writes a completed POS sale. Its lines have no ids, so each is named from the sale and its position: the event
     * is the sale's only record and never changes (Q-118).
     */
    public Set<StoreDay> applyPosSale(UUID posOrderId, String orderNumber, UUID storeId, String paymentMethod,
            Instant soldAt, List<PosLine> lines) {
        for (int i = 0; i < lines.size(); i++) {
            PosLine line = lines.get(i);
            BigDecimal gross = cents(line.lineTotal());
            jdbc.update("""
                    INSERT INTO fact_sales (id, order_id, order_line_id, order_number, store_id, product_id, buyer_id, channel,
                        payment_method, status, quantity, gross, refunded, commission, net, ordered_at, delivered_at, product_name)
                    VALUES (?, ?, ?, ?, ?, ?, NULL, 'POS', ?, 'COMPLETED', ?, ?, 0, 0, ?, ?, ?,
                        (SELECT name FROM dim_product WHERE product_id = ?))
                    ON CONFLICT (order_line_id) DO NOTHING""",
                    ids.nextId(), posOrderId, posLineId(posOrderId, i), orderNumber, storeId, line.productId(), paymentMethod,
                    line.quantity(), gross, gross, Timestamp.from(soldAt), Timestamp.from(soldAt), line.productId());
        }
        return lines.isEmpty() ? Set.of() : Set.of(new StoreDay(storeId, DateRange.day(soldAt)));
    }

    /** Adds a POS refund to the sale's lines of the same product, never beyond a line's gross. */
    public Set<StoreDay> applyPosRefund(UUID posOrderId, List<PosRefundLine> lines) {
        Set<StoreDay> touched = new LinkedHashSet<>();
        for (PosRefundLine refund : lines) {
            BigDecimal left = cents(refund.lineTotal());
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    SELECT id, store_id, ordered_at, gross, refunded FROM fact_sales
                    WHERE order_id = ? AND product_id = ? ORDER BY order_line_id FOR UPDATE""", posOrderId, refund.productId());
            for (Map<String, Object> row : rows) {
                BigDecimal room = ((BigDecimal) row.get("gross")).subtract((BigDecimal) row.get("refunded"));
                BigDecimal part = left.min(room);
                if (part.signum() > 0) {
                    jdbc.update("UPDATE fact_sales SET refunded = refunded + ?, net = net - ? WHERE id = ?",
                            part, part, row.get("id"));
                    left = left.subtract(part);
                    touched.add(new StoreDay((UUID) row.get("store_id"),
                            DateRange.day(((Timestamp) row.get("ordered_at")).toInstant())));
                }
            }
            if (left.signum() > 0) {
                log.warn("POS refund on {} for product {}: {} could not be matched to a sale line", posOrderId,
                        refund.productId(), left);
            }
        }
        return touched;
    }

    static UUID posLineId(UUID posOrderId, int index) {
        return UUID.nameUUIDFromBytes(("pos-line:" + posOrderId + ":" + index).getBytes(StandardCharsets.UTF_8));
    }

    private static BigDecimal cents(BigDecimal amount) {
        return amount == null ? BigDecimal.ZERO.setScale(2) : amount.setScale(2, RoundingMode.HALF_UP);
    }
}
