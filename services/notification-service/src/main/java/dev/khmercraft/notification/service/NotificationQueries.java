package dev.khmercraft.notification.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.notification.client.StoreClient;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

/**
 * The reads and the read marks of §20.16, always of the caller's own notifications: another user's notification
 * is {@code 404 NOT_FOUND} (A-7). The legacy seller feed lists the owner's notifications about one store.
 */
@Service
public class NotificationQueries {

    static final int DEFAULT_LIMIT = 20;
    static final int MAX_LIMIT = 100;
    static final int STORE_FEED_LIMIT = 20;
    private static final Logger log = LoggerFactory.getLogger(NotificationQueries.class);

    private final Inbox inbox;
    private final StoreClient stores;

    public NotificationQueries(Inbox inbox, StoreClient stores) {
        this.inbox = inbox;
        this.stores = stores;
    }

    /** §20.16 {@code {notifications[],unreadCount,total,page,limit,totalPages}}; {@code total} honours the filter. */
    public record NotificationPage(
            List<NotificationView> notifications, long unreadCount, long total, int page, int limit, long totalPages) {
    }

    public NotificationPage list(UUID userId, Integer page, Integer limit, Boolean unreadOnly) {
        int p = page == null ? 1 : page;
        int l = limit == null ? DEFAULT_LIMIT : limit;
        if (p < 1 || l < 1) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid query parameters",
                    p < 1 ? Map.of("page", "must be 1 or greater") : Map.of("limit", "must be 1 or greater"));
        }
        l = Math.min(l, MAX_LIMIT);
        boolean unread = Boolean.TRUE.equals(unreadOnly);
        long total = inbox.count(userId, unread);
        List<NotificationView> items = inbox.page(userId, unread, l, (p - 1) * l).stream().map(NotificationView::of).toList();
        long unreadCount = unread ? total : inbox.count(userId, true);
        return new NotificationPage(items, unreadCount, total, p, l, (total + l - 1) / l);
    }

    /** NOTIF-3: idempotent; the first read time stays. */
    public void markRead(UUID userId, UUID id) {
        if (!inbox.markRead(userId, id)) {
            throw new PlatformException(ErrorCode.NOT_FOUND, "Notification not found");
        }
    }

    public int markAllRead(UUID userId) {
        return inbox.markAllRead(userId);
    }

    /** The legacy seller feed: a store the caller owns, else {@code 404 STORE_NOT_FOUND}. */
    public List<NotificationRow> storeFeed(UUID userId, UUID storeId) {
        StoreClient.StoreSummary store;
        try {
            store = stores.find(storeId)
                    .filter(found -> userId.equals(found.ownerId()))
                    .orElseThrow(() -> new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found"));
        } catch (RestClientException failed) {
            log.warn("store-service lookup failed for {}: {}", storeId, failed.getMessage());
            throw new PlatformException(ErrorCode.UPSTREAM_UNAVAILABLE, "Store service is temporarily unavailable");
        }
        return inbox.aboutStore(userId, store.id(), STORE_FEED_LIMIT);
    }
}
