package dev.khmercraft.notification.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.notification.domain.Delivery;
import dev.khmercraft.notification.domain.NotificationCategory;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A user's notification preferences (§5.10, P12-T5): per category, whether email and in-app notifications are
 * wanted. Without a stored row both are. Intake and the dispatcher ask {@link #delivery} before writing an in-app
 * notification or sending an email; {@code email.requested.v1} (verify-email, password-reset) never asks, so the
 * critical emails always go out.
 */
// TODO(decision): Q-115 — the routes, the categories as preference types, and partial updates are a default.
@Service
public class NotificationPreferences {

    private static final String TYPES = NotificationCategory.CHOOSABLE.stream().map(Enum::name)
            .collect(Collectors.joining(", "));

    /** One category's choice, as listed and stored. */
    public record Preference(String type, boolean emailEnabled, boolean inAppEnabled) {
    }

    /** One requested change; a null flag keeps the current value. */
    public record Change(String type, Boolean emailEnabled, Boolean inAppEnabled) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public NotificationPreferences(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** The channels the user accepts for an event of this type; a type with no choosable category gets both. */
    public Delivery delivery(UUID userId, String eventType) {
        NotificationCategory category = NotificationCategory.of(eventType);
        if (category == NotificationCategory.SYSTEM) {
            return Delivery.ALL;
        }
        return jdbc.query("SELECT email_enabled, in_app_enabled FROM notification_preferences WHERE user_id = ? AND type = ?",
                (rs, n) -> new Delivery(rs.getBoolean("email_enabled"), rs.getBoolean("in_app_enabled")),
                userId, category.name()).stream().findFirst().orElse(Delivery.ALL);
    }

    /** Every choosable category, in a fixed order, with the default where nothing is stored. */
    public List<Preference> list(UUID userId) {
        Map<NotificationCategory, Preference> stored = new EnumMap<>(NotificationCategory.class);
        jdbc.query("SELECT type, email_enabled, in_app_enabled FROM notification_preferences WHERE user_id = ?",
                rs -> {
                    boolean email = rs.getBoolean("email_enabled");
                    boolean inApp = rs.getBoolean("in_app_enabled");
                    NotificationCategory.choosable(rs.getString("type")).ifPresent(category ->
                            stored.put(category, new Preference(category.name(), email, inApp)));
                }, userId);
        return NotificationCategory.CHOOSABLE.stream()
                .map(category -> stored.getOrDefault(category, new Preference(category.name(), true, true)))
                .toList();
    }

    /** Applies every change or none; answers the whole list afterwards. */
    @Transactional
    public List<Preference> update(UUID userId, List<Change> changes) {
        validate(changes);
        Timestamp now = Timestamp.from(clock.instant());
        for (Change change : changes) {
            jdbc.update("""
                    INSERT INTO notification_preferences (user_id, type, email_enabled, in_app_enabled, updated_at)
                    VALUES (?, ?, COALESCE(?, TRUE), COALESCE(?, TRUE), ?)
                    ON CONFLICT (user_id, type) DO UPDATE SET
                        email_enabled = COALESCE(?, notification_preferences.email_enabled),
                        in_app_enabled = COALESCE(?, notification_preferences.in_app_enabled),
                        updated_at = EXCLUDED.updated_at""",
                    userId, change.type(), change.emailEnabled(), change.inAppEnabled(), now,
                    change.emailEnabled(), change.inAppEnabled());
        }
        return list(userId);
    }

    private static void validate(List<Change> changes) {
        if (changes == null || changes.isEmpty()) {
            throw invalid(Map.of("preferences", "must name at least one type"));
        }
        Map<String, Object> details = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < changes.size(); i++) {
            Change change = changes.get(i);
            String at = "preferences[" + i + "]";
            if (change == null) {
                details.put(at, "is required");
                continue;
            }
            Optional<NotificationCategory> category = NotificationCategory.choosable(change.type());
            if (category.isEmpty()) {
                details.put(at + ".type", "must be one of " + TYPES);
            } else if (!seen.add(change.type())) {
                details.put(at + ".type", "is named twice");
            }
            if (change.emailEnabled() == null && change.inAppEnabled() == null) {
                details.put(at, "must set emailEnabled or inAppEnabled");
            }
        }
        if (!details.isEmpty()) {
            throw invalid(details);
        }
    }

    private static PlatformException invalid(Map<String, Object> details) {
        return new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid notification preferences", details);
    }
}
