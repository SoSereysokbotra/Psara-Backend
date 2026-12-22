package dev.khmercraft.notification.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The {@code notifications} table. A notification is written once per event and recipient (NOTIF-2, the
 * {@code (source_event_id, user_id)} index), announced with {@code notification.created.v1} in the same
 * transaction (A-14), and pushed to the recipient's open streams after the commit.
 */
@Component
public class Inbox {

    public static final String NOTIFICATION_CREATED = "notification.created.v1";
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };
    private static final String COLUMNS = "id, user_id, type, title, body, data::text AS data, read_at, created_at";

    public record CreatedData(UUID notificationId, UUID userId, String type, String title) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final IdGenerator ids;
    private final Clock clock;
    private final Outbox outbox;
    private final NotificationStream stream;
    private final RowMapper<NotificationRow> rows = this::row;

    public Inbox(JdbcTemplate jdbc, ObjectMapper json, IdGenerator ids, Clock clock, Outbox outbox, NotificationStream stream) {
        this.jdbc = jdbc;
        this.json = json;
        this.ids = ids;
        this.clock = clock;
        this.outbox = outbox;
        this.stream = stream;
    }

    /** Must run in a transaction. Empty when this event already notified this user. */
    public Optional<NotificationRow> add(
            UUID sourceEventId, UUID userId, String type, String title, String body, Map<String, Object> data) {
        UUID id = ids.nextId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        int inserted = jdbc.update("""
                INSERT INTO notifications (id, user_id, type, title, body, data, read_at, created_at, source_event_id)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, NULL, ?, ?)
                ON CONFLICT (source_event_id, user_id) DO NOTHING""",
                id, userId, type, title, body, write(data), Timestamp.from(now), sourceEventId);
        if (inserted == 0) {
            return Optional.empty();
        }
        NotificationRow row = new NotificationRow(id, userId, type, title, body, data, null, now);
        outbox.append(new OutboxMessage("notification", id, NOTIFICATION_CREATED,
                new CreatedData(id, userId, type, title), "notification:" + id + ":created"));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    stream.deliver(row);
                }
            });
        } else {
            stream.deliver(row);
        }
        return Optional.of(row);
    }

    public List<NotificationRow> page(UUID userId, boolean unreadOnly, int limit, int offset) {
        return jdbc.query("SELECT " + COLUMNS + " FROM notifications WHERE user_id = ?"
                + (unreadOnly ? " AND read_at IS NULL" : "") + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                rows, userId, limit, offset);
    }

    public long count(UUID userId, boolean unreadOnly) {
        Long total = jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id = ?"
                + (unreadOnly ? " AND read_at IS NULL" : ""), Long.class, userId);
        return total == null ? 0 : total;
    }

    /** The user's notifications about one store, newest first (the legacy seller feed). */
    public List<NotificationRow> aboutStore(UUID userId, UUID storeId, int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM notifications WHERE user_id = ? AND data ->> 'storeId' = ?"
                + " ORDER BY created_at DESC, id DESC LIMIT ?", rows, userId, storeId.toString(), limit);
    }

    /** NOTIF-3: sets {@code read_at} once; false when the notification is not this user's. */
    public boolean markRead(UUID userId, UUID id) {
        jdbc.update("UPDATE notifications SET read_at = ? WHERE id = ? AND user_id = ? AND read_at IS NULL",
                Timestamp.from(clock.instant()), id, userId);
        Long mine = jdbc.queryForObject("SELECT count(*) FROM notifications WHERE id = ? AND user_id = ?", Long.class, id, userId);
        return mine != null && mine > 0;
    }

    public int markAllRead(UUID userId) {
        return jdbc.update("UPDATE notifications SET read_at = ? WHERE user_id = ? AND read_at IS NULL",
                Timestamp.from(clock.instant()), userId);
    }

    /** What the user received after the given notification (a stream's catch-up), oldest first. */
    public List<NotificationRow> after(UUID userId, Instant createdAt, UUID id, int limit) {
        return jdbc.query("SELECT " + COLUMNS + " FROM notifications WHERE user_id = ? AND (created_at, id) > (?, ?)"
                + " ORDER BY created_at, id LIMIT ?", rows, userId, Timestamp.from(createdAt), id, limit);
    }

    public Optional<NotificationRow> find(UUID userId, UUID id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM notifications WHERE id = ? AND user_id = ?", rows, id, userId)
                .stream().findFirst();
    }

    public Optional<NotificationRow> latest(UUID userId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM notifications WHERE user_id = ? ORDER BY created_at DESC, id DESC LIMIT 1",
                rows, userId).stream().findFirst();
    }

    private NotificationRow row(ResultSet rs, int rowNum) throws SQLException {
        Timestamp readAt = rs.getTimestamp("read_at");
        return new NotificationRow(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("type"),
                rs.getString("title"), rs.getString("body"), read(rs.getString("data")),
                readAt == null ? null : readAt.toInstant(), rs.getTimestamp("created_at").toInstant());
    }

    private String write(Map<String, Object> data) {
        try {
            return json.writeValueAsString(data == null ? Map.of() : data);
        } catch (JsonProcessingException broken) {
            throw new IllegalArgumentException("notification data is not JSON", broken);
        }
    }

    private Map<String, Object> read(String data) {
        if (data == null) {
            return Map.of();
        }
        try {
            return json.readValue(data, MAP);
        } catch (JsonProcessingException broken) {
            throw new IllegalStateException("stored notification data is not JSON", broken);
        }
    }
}
