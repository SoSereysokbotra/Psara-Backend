package dev.khmercraft.notification.domain;

import java.util.UUID;

/**
 * What notification-service already knows about the order or case an event names (from earlier events), since
 * later order, payment and support events do not repeat the buyer or the store. A {@code null} is unknown.
 */
public record EventFacts(UUID orderBuyerId, String orderNumber, UUID caseStoreId, UUID caseBuyerId) {

    public static final EventFacts NONE = new EventFacts(null, null, null, null);
}
