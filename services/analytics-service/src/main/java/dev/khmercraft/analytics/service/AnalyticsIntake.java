package dev.khmercraft.analytics.service;

import dev.khmercraft.analytics.domain.StoreDay;
import dev.khmercraft.analytics.service.FactStore.PosLine;
import dev.khmercraft.analytics.service.FactStore.PosRefundLine;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * What each consumed event changes (P12-T7). Runs in the consumer transaction, with the event's de-duplication claim,
 * and makes no remote call (A-6): an online order is only marked for refresh (Q-117).
 */
@Service
public class AnalyticsIntake {

    /** Every event type the analytics queue is bound to. */
    public static final Set<String> HANDLED = Set.of(
            "order.placed.v1", "order.status.changed.v1", "order.cancelled.v1", "order.delivered.v1",
            "payment.succeeded.v1", "payment.failed.v1", "payment.refunded.v1",
            "store.created.v1", "store.updated.v1",
            "product.created.v1", "product.archived.v1", "stock.decremented.v1", "stock.restored.v1",
            "user.registered.v1", "user.suspended.v1",
            "pos.sale.completed.v1", "pos.refund.completed.v1");

    private final OrderRefreshQueue refreshes;
    private final Dimensions dimensions;
    private final FactStore facts;
    private final Rollups rollups;

    public AnalyticsIntake(OrderRefreshQueue refreshes, Dimensions dimensions, FactStore facts, Rollups rollups) {
        this.refreshes = refreshes;
        this.dimensions = dimensions;
        this.facts = facts;
        this.rollups = rollups;
    }

    public void accept(String type, Map<String, Object> data, Instant at) {
        Fields f = new Fields(type, data);
        switch (type) {
            case "order.placed.v1", "order.status.changed.v1", "order.cancelled.v1", "order.delivered.v1",
                    "payment.failed.v1", "payment.refunded.v1" -> refreshes.mark(f.uuid("orderId"));
            case "payment.succeeded.v1" -> {
                if (f.has("orderId")) {
                    refreshes.mark(f.uuid("orderId"));
                }
            }
            case "store.created.v1" -> dimensions.storeCreated(f.uuid("storeId"), f.uuid("ownerId"), f.text("name"), at);
            case "store.updated.v1" -> dimensions.storeUpdated(f.uuid("storeId"), f.uuid("ownerUserId"), f.text("storeName"),
                    f.optional("subscriptionPlan"), f.optional("verificationStatus"), at);
            case "product.created.v1", "product.archived.v1" -> dimensions.product(f.uuid("productId"), f.uuid("storeId"),
                    f.text("name"), f.optional("category"), f.text("status"), f.integerOrNull("stock"), at);
            case "stock.decremented.v1", "stock.restored.v1" -> dimensions.stock(f.uuid("productId"), f.integer("newStock"));
            case "user.registered.v1" -> dimensions.userRegistered(f.uuid("userId"), f.text("role"), at);
            case "user.suspended.v1" -> dimensions.userSuspended(f.uuid("userId"));
            case "pos.sale.completed.v1" -> rebuild(facts.applyPosSale(f.uuid("posOrderId"), f.text("orderNumber"),
                    f.uuid("storeId"), f.text("paymentMethod"), at, posLines(f)));
            case "pos.refund.completed.v1" -> rebuild(facts.applyPosRefund(f.uuid("posOrderId"), refundLines(f)));
            default -> {
                // not an analytics event
            }
        }
    }

    private void rebuild(Set<StoreDay> touched) {
        rollups.rebuild(touched);
    }

    private static List<PosLine> posLines(Fields f) {
        List<PosLine> lines = new ArrayList<>();
        for (Map<String, Object> line : f.lines()) {
            Fields l = new Fields("pos.sale.completed.v1 line", line);
            lines.add(new PosLine(l.uuid("productId"), l.integer("quantity"), l.money("lineTotal")));
        }
        return lines;
    }

    private static List<PosRefundLine> refundLines(Fields f) {
        List<PosRefundLine> lines = new ArrayList<>();
        for (Map<String, Object> line : f.lines()) {
            Fields l = new Fields("pos.refund.completed.v1 line", line);
            lines.add(new PosRefundLine(l.uuid("productId"), l.money("lineTotal")));
        }
        return lines;
    }

    /** One event's data; a missing or malformed required field makes the event poison (dead-lettered). */
    private record Fields(String type, Map<String, Object> data) {

        boolean has(String field) {
            Object value = data.get(field);
            return value != null && !value.toString().isBlank();
        }

        String text(String field) {
            if (!has(field)) {
                throw new IllegalArgumentException(type + " requires " + field);
            }
            return data.get(field).toString().trim();
        }

        String optional(String field) {
            return has(field) ? data.get(field).toString().trim() : null;
        }

        UUID uuid(String field) {
            try {
                return UUID.fromString(text(field));
            } catch (IllegalArgumentException malformed) {
                throw new IllegalArgumentException(type + " has a malformed " + field, malformed);
            }
        }

        int integer(String field) {
            Integer value = integerOrNull(field);
            if (value == null) {
                throw new IllegalArgumentException(type + " requires " + field);
            }
            return value;
        }

        Integer integerOrNull(String field) {
            if (!has(field)) {
                return null;
            }
            try {
                return new BigDecimal(data.get(field).toString()).intValueExact();
            } catch (ArithmeticException | NumberFormatException malformed) {
                throw new IllegalArgumentException(type + " has a malformed " + field, malformed);
            }
        }

        BigDecimal money(String field) {
            try {
                return new BigDecimal(text(field));
            } catch (NumberFormatException malformed) {
                throw new IllegalArgumentException(type + " has a malformed " + field, malformed);
            }
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> lines() {
            Object value = data.get("lines");
            if (!(value instanceof List<?> list)) {
                throw new IllegalArgumentException(type + " requires lines");
            }
            List<Map<String, Object>> lines = new ArrayList<>();
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> map)) {
                    throw new IllegalArgumentException(type + " has a malformed line");
                }
                lines.add((Map<String, Object>) map);
            }
            return lines;
        }
    }
}
