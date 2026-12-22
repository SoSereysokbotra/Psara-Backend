package dev.khmercraft.notification.service;

import dev.khmercraft.common.api.LegacyTimestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * The notification JSON of §20.16: {@code {id,type,title,body,data,readAt,createdAt}}; {@code readAt} is
 * {@code null} while unread. The same shape on the list, the stream and both path families (no money in it).
 */
public record NotificationView(
        UUID id, String type, String title, String body, Map<String, Object> data, @LegacyTimestamp Instant readAt,
        @LegacyTimestamp Instant createdAt) {

    public static NotificationView of(NotificationRow row) {
        return new NotificationView(row.id(), row.type(), row.title(), row.body(), row.data(), row.readAt(), row.createdAt());
    }
}
