package dev.khmercraft.notification.service;

import dev.khmercraft.notification.domain.Delivery;
import dev.khmercraft.notification.domain.EventFacts;
import dev.khmercraft.notification.domain.Intent;
import dev.khmercraft.notification.domain.NotificationRules;
import dev.khmercraft.notification.domain.Recipient;
import dev.khmercraft.notification.service.ReadModels.CaseFacts;
import dev.khmercraft.notification.service.ReadModels.OrderFacts;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Turns one domain event into notifications (P12-T3), inside the consumer's de-duplication transaction and
 * without calling another service: the facts later events leave out are remembered here, a recipient known
 * locally gets the in-app notification at once, and an email or an unknown store owner is queued for
 * {@link NotificationDispatcher}. A channel the recipient turned off for the category is skipped (Q-115).
 */
@Service
public class NotificationIntake {

    private final ReadModels readModels;
    private final Inbox inbox;
    private final Dispatches dispatches;
    private final NotificationPreferences preferences;

    public NotificationIntake(ReadModels readModels, Inbox inbox, Dispatches dispatches, NotificationPreferences preferences) {
        this.readModels = readModels;
        this.inbox = inbox;
        this.dispatches = dispatches;
        this.preferences = preferences;
    }

    /** Must run in the consumer transaction. */
    public void accept(UUID eventId, String type, Map<String, Object> data) {
        EventFacts facts = remember(type, data);
        for (Intent intent : NotificationRules.intents(type, data, facts)) {
            Optional<UUID> user = locally(intent.recipient());
            if (user.isPresent()) {
                Delivery delivery = preferences.delivery(user.get(), intent.type());
                if (delivery.inApp()) {
                    inbox.add(eventId, user.get(), intent.type(), intent.title(), intent.body(), intent.data());
                }
                if (intent.sendsEmail() && delivery.email()) {
                    dispatches.enqueue(eventId, intent, user.get(), false);
                }
            } else {
                dispatches.enqueue(eventId, intent, null, true);
            }
        }
    }

    private Optional<UUID> locally(Recipient recipient) {
        return switch (recipient.kind()) {
            case USER -> Optional.of(recipient.ref());
            case STORE_OWNER -> readModels.storeOwner(recipient.ref());
        };
    }

    private EventFacts remember(String type, Map<String, Object> data) {
        switch (type) {
            case "order.placed.v1" -> readModels.rememberOrder(uuid(data, "orderId"), uuid(data, "buyerId"),
                    text(data, "orderNumber"));
            case "store.created.v1" -> readModels.rememberStoreOwner(uuid(data, "storeId"), uuid(data, "ownerId"));
            case "store.updated.v1" -> {
                if (present(data, "ownerUserId")) {
                    readModels.rememberStoreOwner(uuid(data, "storeId"), uuid(data, "ownerUserId"));
                }
            }
            case "support.case.opened.v1" -> readModels.rememberCase(uuid(data, "caseId"), uuid(data, "storeId"),
                    present(data, "buyerId") ? uuid(data, "buyerId") : null, text(data, "subject"));
            default -> {
                // nothing to remember
            }
        }
        if (type.startsWith("order.") || type.startsWith("payment.")) {
            if (present(data, "orderId")) {
                Optional<OrderFacts> order = readModels.order(uuid(data, "orderId"));
                return order.map(o -> new EventFacts(o.buyerId(), o.orderNumber(), null, null)).orElse(EventFacts.NONE);
            }
        } else if (type.startsWith("support.") && present(data, "caseId")) {
            Optional<CaseFacts> found = readModels.supportCase(uuid(data, "caseId"));
            return found.map(c -> new EventFacts(null, null, c.storeId(), c.buyerId())).orElse(EventFacts.NONE);
        }
        return EventFacts.NONE;
    }

    private static boolean present(Map<String, Object> data, String field) {
        Object value = data.get(field);
        return value != null && !value.toString().isBlank();
    }

    private static String text(Map<String, Object> data, String field) {
        if (!present(data, field)) {
            throw new IllegalArgumentException("event data requires " + field);
        }
        return data.get(field).toString();
    }

    private static UUID uuid(Map<String, Object> data, String field) {
        try {
            return UUID.fromString(text(data, field));
        } catch (IllegalArgumentException malformed) {
            throw new IllegalArgumentException("event data has a malformed " + field, malformed);
        }
    }
}
