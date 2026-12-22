package dev.khmercraft.notification.service;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** One in-app notification (§20.16 {@code {id,type,title,body,data,readAt,createdAt}}) and its owner. */
public record NotificationRow(
        UUID id, UUID userId, String type, String title, String body, Map<String, Object> data, Instant readAt,
        Instant createdAt) {
}
