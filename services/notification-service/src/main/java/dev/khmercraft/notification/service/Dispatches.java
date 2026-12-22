package dev.khmercraft.notification.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.notification.domain.Intent;
import dev.khmercraft.notification.domain.Recipient;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The {@code notification_dispatches} queue: work that needs another service (a store owner to look up, an
 * address to mail), done by {@link NotificationDispatcher} outside any transaction (A-6). One row per event and
 * recipient, so a redelivered event never mails twice (the {@code (eventId, templateCode)} key of §3.14).
 */
@Component
public class Dispatches {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    /** One claimed row. {@code userId} is null until the store owner is known. */
    public record Dispatch(
            UUID id, UUID sourceEventId, String eventType, Recipient recipient, UUID userId, boolean inAppPending,
            String title, String body, Map<String, Object> data, String emailTemplate, Map<String, Object> emailVariables,
            String locale, int attempts) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final IdGenerator ids;
    private final Clock clock;

    public Dispatches(JdbcTemplate jdbc, ObjectMapper json, IdGenerator ids, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.ids = ids;
        this.clock = clock;
    }

    /** Queues an intent; {@code userId} is null when the recipient still has to be looked up. */
    public void enqueue(UUID sourceEventId, Intent intent, UUID userId, boolean inAppPending) {
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("""
                INSERT INTO notification_dispatches (id, source_event_id, event_type, recipient_kind, recipient_ref, user_id,
                    in_app_pending, title, body, data, email_template, email_variables, locale, status, attempts,
                    next_attempt_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?::jsonb, 'en', 'PENDING', 0, ?, ?, ?)
                ON CONFLICT (source_event_id, recipient_kind, recipient_ref) DO NOTHING""",
                ids.nextId(), sourceEventId, intent.type(), intent.recipient().kind().name(), intent.recipient().ref(), userId,
                inAppPending, intent.title(), intent.body(), write(intent.data()), intent.emailTemplate(),
                write(intent.emailVariables()), now, now, now);
    }

    /**
     * Claims due rows for {@code lease} (a crashed worker's rows come back after it) and counts the attempt.
     * {@code SKIP LOCKED} lets several instances work the queue side by side.
     */
    public List<Dispatch> claim(int batchSize, Duration lease) {
        Instant now = clock.instant();
        return jdbc.query("""
                UPDATE notification_dispatches SET claimed_until = ?, attempts = attempts + 1, updated_at = ?
                WHERE id IN (SELECT id FROM notification_dispatches
                             WHERE status = 'PENDING' AND next_attempt_at <= ? AND (claimed_until IS NULL OR claimed_until < ?)
                             ORDER BY next_attempt_at, id LIMIT ? FOR UPDATE SKIP LOCKED)
                RETURNING id, source_event_id, event_type, recipient_kind, recipient_ref, user_id, in_app_pending, title, body,
                    data::text AS data, email_template, email_variables::text AS email_variables, locale, attempts""",
                this::row, Timestamp.from(now.plus(lease)), Timestamp.from(now), Timestamp.from(now), Timestamp.from(now),
                batchSize);
    }

    /** The in-app half is done (in the caller's transaction). */
    public void inAppDone(UUID id, UUID userId) {
        jdbc.update("UPDATE notification_dispatches SET in_app_pending = FALSE, user_id = ?, updated_at = ? WHERE id = ?",
                userId, Timestamp.from(clock.instant()), id);
    }

    public void done(UUID id) {
        jdbc.update("UPDATE notification_dispatches SET status = 'DONE', claimed_until = NULL, last_error = NULL, updated_at = ? "
                + "WHERE id = ?", Timestamp.from(clock.instant()), id);
    }

    /** Tries again after {@code delay}. */
    public void retry(UUID id, Duration delay, String error) {
        Instant now = clock.instant();
        jdbc.update("""
                UPDATE notification_dispatches SET next_attempt_at = ?, claimed_until = NULL, last_error = ?, updated_at = ?
                WHERE id = ?""", Timestamp.from(now.plus(delay)), truncate(error), Timestamp.from(now), id);
    }

    /** Gives up; the row stays as the record of why. */
    public void fail(UUID id, String error) {
        jdbc.update("UPDATE notification_dispatches SET status = 'FAILED', claimed_until = NULL, last_error = ?, updated_at = ? "
                + "WHERE id = ?", truncate(error), Timestamp.from(clock.instant()), id);
    }

    private Dispatch row(ResultSet rs, int rowNum) throws SQLException {
        return new Dispatch(rs.getObject("id", UUID.class), rs.getObject("source_event_id", UUID.class),
                rs.getString("event_type"),
                new Recipient(Recipient.Kind.valueOf(rs.getString("recipient_kind")), rs.getObject("recipient_ref", UUID.class)),
                rs.getObject("user_id", UUID.class), rs.getBoolean("in_app_pending"), rs.getString("title"),
                rs.getString("body"), read(rs.getString("data")), rs.getString("email_template"),
                read(rs.getString("email_variables")), rs.getString("locale"), rs.getInt("attempts"));
    }

    private String write(Map<String, Object> value) {
        try {
            return json.writeValueAsString(value == null ? Map.of() : value);
        } catch (JsonProcessingException broken) {
            throw new IllegalArgumentException("dispatch data is not JSON", broken);
        }
    }

    private Map<String, Object> read(String value) {
        if (value == null) {
            return Map.of();
        }
        try {
            return json.readValue(value, MAP);
        } catch (JsonProcessingException broken) {
            throw new IllegalStateException("stored dispatch data is not JSON", broken);
        }
    }

    private static String truncate(String error) {
        if (error == null) {
            return null;
        }
        return error.length() <= 1024 ? error : error.substring(0, 1024);
    }
}
