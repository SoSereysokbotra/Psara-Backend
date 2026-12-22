package dev.khmercraft.notification.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Which event notifies whom, saying what, and with which §21.7 email (Q-113). One rule per event type, in one
 * place. The data of each in-app notification is the event's data, so the client can link to the order, store
 * or case. An event this class does not know asks for nothing.
 */
public final class NotificationRules {

    /** Every event type the in-app consumer is bound to. */
    public static final Set<String> HANDLED = Set.of(
            "order.placed.v1", "order.status.changed.v1", "order.delivered.v1", "order.cancelled.v1",
            "payment.succeeded.v1", "payment.failed.v1", "payment.refunded.v1",
            "review.replied.v1",
            "store.created.v1", "store.updated.v1", "store.approved.v1", "store.rejected.v1",
            "payout.created.v1", "payout.paid.v1", "subscription.paid.v1",
            "slide.approved.v1", "slide.rejected.v1",
            "support.case.opened.v1", "support.message.added.v1", "support.case.resolved.v1");

    private NotificationRules() {
    }

    // TODO(decision): Q-113 — the recipient rules are a default; no seller order notification until
    // order.placed.v1 carries the store.
    public static List<Intent> intents(String type, Map<String, Object> data, EventFacts facts) {
        Facts f = new Facts(type, data, facts == null ? EventFacts.NONE : facts);
        return switch (type) {
            case "order.placed.v1" -> f.toUser("buyerId", "Order placed",
                    "Your order " + f.text("orderNumber") + " for " + f.money("totalAmount") + " has been placed.",
                    "order-placed", Map.of("orderNumber", f.text("orderNumber"), "totalAmount", f.money("totalAmount")));
            case "order.status.changed.v1" -> orderStatusChanged(f);
            case "order.delivered.v1" -> f.toUser("buyerId", "Order delivered",
                    "Your order " + f.orderNumber() + " was delivered. You can now review what you bought.",
                    "order-delivered", Map.of("orderNumber", f.orderNumber()));
            case "order.cancelled.v1" -> f.toOrderBuyer("Order cancelled",
                    "Your order " + f.orderNumber() + " was cancelled." + f.suffix("reason", " Reason: "),
                    "order-cancelled", Map.of("orderNumber", f.orderNumber(), "reason", f.textOr("reason", "")));
            case "payment.succeeded.v1" -> f.has("orderId")
                    ? f.toOrderBuyer("Payment received",
                            "We received " + f.money("amount") + " for order " + f.orderNumber() + ".", null, null)
                    : List.of();
            case "payment.failed.v1" -> f.toOrderBuyer("Payment failed",
                    "The payment for order " + f.orderNumber() + " did not go through.", null, null);
            case "payment.refunded.v1" -> f.toOrderBuyer("Refund issued",
                    f.money("amount") + " was refunded for order " + f.orderNumber() + ".", null, null);
            case "review.replied.v1" -> f.toUser("buyerId", "The seller replied to your review",
                    "Open the product to read the reply.", "review-reply", Map.of());
            case "store.created.v1" -> f.toUser("ownerId", "Welcome to Psara",
                    "Your store " + f.text("name") + " is ready. Add your products and start selling.",
                    "seller-welcome", Map.of("storeName", f.text("name")));
            case "store.approved.v1" -> f.toUser("userId", "Seller application approved",
                    "Your application to sell on Psara is approved.", "seller-approved", Map.of());
            case "store.rejected.v1" -> f.toUser("userId", "Seller application not approved",
                    "We could not approve your application to sell on Psara." + f.suffix("rejectionReason", " Reason: "),
                    "seller-rejected", Map.of("reason", f.textOr("rejectionReason", "")));
            case "payout.created.v1" -> f.toStoreOwner(f.uuid("storeId"), "Payout created",
                    "A payout of " + f.money("amount") + " is being prepared.", null, null);
            case "payout.paid.v1" -> f.toStoreOwner(f.uuid("storeId"), "Payout paid",
                    f.money("amount") + " was paid to your payout account" + f.suffixed("reference", " (reference ", ")") + ".",
                    "payout-paid", Map.of("amount", f.money("amount"), "reference", f.textOr("reference", "—")));
            case "subscription.paid.v1" -> f.toStoreOwner(f.uuid("storeId"), "Subscription activated",
                    "Your " + f.text("plan") + " plan is active until " + f.date("periodEnd") + ".",
                    "subscription-activated", Map.of("plan", f.text("plan"), "periodEnd", f.date("periodEnd")));
            case "slide.approved.v1" -> f.toStoreOwner(f.uuid("storeId"), "Slide approved",
                    "Your promotional slide was approved.", null, null);
            case "slide.rejected.v1" -> f.toStoreOwner(f.uuid("storeId"), "Slide rejected",
                    "Your promotional slide was not approved." + f.suffix("reason", " Reason: "), null, null);
            case "support.case.opened.v1" -> f.has("buyerId")
                    ? f.toStoreOwner(f.uuid("storeId"), "New support case", "A customer opened a case: " + f.text("subject"),
                            null, null)
                    : List.of();
            case "support.message.added.v1" -> supportMessage(f);
            case "support.case.resolved.v1" -> supportResolved(f);
            default -> List.of();
        };
    }

    private static List<Intent> orderStatusChanged(Facts f) {
        // DELIVERED and CANCELLED have their own events; other moves are not announced.
        return switch (f.textOr("toStatus", "")) {
            case "CONFIRMED" -> f.toOrderBuyer("Order confirmed",
                    "The seller confirmed your order " + f.orderNumber() + ".", "order-confirmed",
                    Map.of("orderNumber", f.orderNumber()));
            case "SHIPPED" -> f.toOrderBuyer("Order shipped", "Your order " + f.orderNumber() + " is on its way.",
                    "order-shipped", Map.of("orderNumber", f.orderNumber()));
            default -> List.of();
        };
    }

    /** Support's reply goes to the seller and a buyer of the case; the seller's to the buyer; the buyer's to the seller. */
    private static List<Intent> supportMessage(Facts f) {
        UUID store = f.facts.caseStoreId();
        UUID buyer = f.facts.caseBuyerId();
        if (store == null) {
            return List.of();
        }
        String preview = f.text("preview");
        Map<String, Object> variables = Map.of("preview", preview);
        String title = "New reply on your support case";
        List<Intent> intents = new ArrayList<>();
        String role = f.textOr("senderRole", "");
        if (!"SELLER".equals(role)) {
            intents.addAll(f.toStoreOwner(store, title, preview, "support-reply", variables));
        }
        if (buyer != null && !"BUYER".equals(role)) {
            intents.add(f.intent(Recipient.user(buyer), title, preview, "support-reply", variables));
        }
        return intents;
    }

    private static List<Intent> supportResolved(Facts f) {
        UUID store = f.facts.caseStoreId();
        if (store == null) {
            return List.of();
        }
        String body = f.has("resolution") ? f.text("resolution") : "Your support case was resolved.";
        List<Intent> intents = new ArrayList<>(f.toStoreOwner(store, "Support case resolved", body, null, null));
        if (f.facts.caseBuyerId() != null) {
            intents.add(f.intent(Recipient.user(f.facts.caseBuyerId()), "Support case resolved", body, null, null));
        }
        return intents;
    }

    /** Reads one event's data; a missing required field is a malformed event (poison, dead-lettered). */
    private record Facts(String type, Map<String, Object> data, EventFacts facts) {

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

        String textOr(String field, String fallback) {
            return has(field) ? data.get(field).toString().trim() : fallback;
        }

        String suffix(String field, String prefix) {
            return has(field) ? prefix + text(field) : "";
        }

        String suffixed(String field, String prefix, String end) {
            return has(field) ? prefix + text(field) + end : "";
        }

        UUID uuid(String field) {
            try {
                return UUID.fromString(text(field));
            } catch (IllegalArgumentException malformed) {
                throw new IllegalArgumentException(type + " has a malformed " + field, malformed);
            }
        }

        /** USD with two decimals (A-9), as the legacy screens showed it. */
        String money(String field) {
            try {
                return "$" + new BigDecimal(text(field)).setScale(2, RoundingMode.HALF_UP).toPlainString();
            } catch (NumberFormatException malformed) {
                throw new IllegalArgumentException(type + " has a malformed " + field, malformed);
            }
        }

        /** The date part of an ISO date or timestamp. */
        String date(String field) {
            String value = text(field);
            return value.length() >= 10 ? value.substring(0, 10) : value;
        }

        String orderNumber() {
            if (has("orderNumber")) {
                return text("orderNumber");
            }
            return facts.orderNumber() != null ? facts.orderNumber() : "";
        }

        List<Intent> toUser(String field, String title, String body, String template, Map<String, Object> variables) {
            return List.of(intent(Recipient.user(uuid(field)), title, body, template, variables));
        }

        /** The buyer of the order, known from {@code order.placed.v1}; nothing when the order was never seen (Q-113). */
        List<Intent> toOrderBuyer(String title, String body, String template, Map<String, Object> variables) {
            UUID buyer = has("buyerId") ? uuid("buyerId") : facts.orderBuyerId();
            return buyer == null ? List.of() : List.of(intent(Recipient.user(buyer), title, body, template, variables));
        }

        List<Intent> toStoreOwner(UUID storeId, String title, String body, String template, Map<String, Object> variables) {
            return List.of(intent(Recipient.storeOwner(storeId), title, body, template, variables));
        }

        Intent intent(Recipient recipient, String title, String body, String template, Map<String, Object> variables) {
            Map<String, Object> shown = new LinkedHashMap<>(data);
            if (!shown.containsKey("orderNumber") && facts.orderNumber() != null) {
                shown.put("orderNumber", facts.orderNumber());
            }
            if (!shown.containsKey("storeId") && facts.caseStoreId() != null) {
                shown.put("storeId", facts.caseStoreId().toString());
            }
            shown.values().removeIf(java.util.Objects::isNull);
            return new Intent(type, recipient, title, body, shown, template, variables);
        }
    }
}
