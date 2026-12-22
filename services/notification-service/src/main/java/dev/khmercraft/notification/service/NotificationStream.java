package dev.khmercraft.notification.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The SSE stream of §20.16 ({@code GET /api/notifications/stream}). Each open stream remembers the last
 * notification it sent; a new notification is pushed right after its commit on this instance, and every heartbeat
 * (25 s) first sends what the stream has not seen yet, so a notification written on another instance arrives within
 * one heartbeat. A reconnect with {@code Last-Event-ID} resumes after that notification, without repeating it
 * (Q-114). A client that loses the stream falls back to polling the list every 60 s.
 */
@Component
public class NotificationStream {

    static final int REPLAY_LIMIT = 100;
    private static final Logger log = LoggerFactory.getLogger(NotificationStream.class);
    private static final Comparator<NotificationRow> ORDER =
            Comparator.comparing(NotificationRow::createdAt).thenComparing(NotificationRow::id);

    private final ObjectProvider<Inbox> inbox;
    private final Duration timeout;
    private final int maxPerUser;
    private final int maxConnections;
    private final Map<UUID, Set<Connection>> byUser = new ConcurrentHashMap<>();
    private final AtomicInteger open = new AtomicInteger();

    public NotificationStream(
            ObjectProvider<Inbox> inbox,
            @Value("${khmercraft.notification.stream.timeout:30m}") Duration timeout,
            @Value("${khmercraft.notification.stream.max-per-user:5}") int maxPerUser,
            @Value("${khmercraft.notification.stream.max-connections:2000}") int maxConnections) {
        this.inbox = inbox;
        this.timeout = timeout;
        this.maxPerUser = maxPerUser;
        this.maxConnections = maxConnections;
    }

    // TODO(decision): Q-114 — replay limit, per-user and per-instance caps, cross-instance catch-up on heartbeat.
    /** Opens a stream; {@code 429 RATE_LIMITED} when this instance holds its maximum of streams. */
    public SseEmitter open(UUID userId, String lastEventId) {
        if (open.get() >= maxConnections) {
            throw new PlatformException(ErrorCode.RATE_LIMITED, "Too many open notification streams; poll instead");
        }
        SseEmitter emitter = new SseEmitter(timeout.toMillis());
        Connection connection = new Connection(userId, emitter);
        Optional<NotificationRow> anchor = parse(lastEventId).flatMap(id -> inbox.getObject().find(userId, id));
        List<NotificationRow> missed = List.of();
        if (anchor.isPresent()) {
            connection.last = anchor.get();
            missed = inbox.getObject().after(userId, anchor.get().createdAt(), anchor.get().id(), REPLAY_LIMIT);
        } else {
            connection.last = inbox.getObject().latest(userId).orElse(null);
        }
        emitter.onCompletion(() -> remove(connection));
        emitter.onTimeout(() -> {
            remove(connection);
            emitter.complete();
        });
        emitter.onError(failure -> remove(connection));
        register(connection);
        connection.comment("connected");
        missed.forEach(connection::send);
        return emitter;
    }

    /** Pushes a committed notification to its recipient's streams on this instance. */
    public void deliver(NotificationRow row) {
        for (Connection connection : byUser.getOrDefault(row.userId(), Set.of())) {
            connection.send(row);
        }
    }

    /** Heartbeat: catch up what another instance wrote, then a comment line so proxies keep the stream open. */
    @Scheduled(fixedDelayString = "${khmercraft.notification.stream.heartbeat:25s}",
            initialDelayString = "${khmercraft.notification.stream.heartbeat:25s}")
    public void heartbeat() {
        for (Set<Connection> connections : byUser.values()) {
            for (Connection connection : connections) {
                NotificationRow last = connection.last;
                Instant since = last == null ? Instant.EPOCH : last.createdAt();
                UUID after = last == null ? new UUID(0, 0) : last.id();
                inbox.getObject().after(connection.userId, since, after, REPLAY_LIMIT).forEach(connection::send);
                connection.comment("heartbeat");
            }
        }
    }

    public int openStreams() {
        return open.get();
    }

    private void register(Connection connection) {
        Set<Connection> mine = byUser.computeIfAbsent(connection.userId, key -> ConcurrentHashMap.newKeySet());
        mine.add(connection);
        open.incrementAndGet();
        while (mine.size() > maxPerUser) {
            mine.stream().min(Comparator.comparing(c -> c.openedAt)).ifPresent(oldest -> {
                remove(oldest);
                oldest.emitter.complete();
            });
        }
    }

    private void remove(Connection connection) {
        Set<Connection> mine = byUser.get(connection.userId);
        if (mine != null && mine.remove(connection)) {
            open.decrementAndGet();
            if (mine.isEmpty()) {
                byUser.remove(connection.userId, mine);
            }
        }
    }

    private static Optional<UUID> parse(String lastEventId) {
        if (lastEventId == null || lastEventId.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(lastEventId.trim()));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private final class Connection {

        private final UUID userId;
        private final SseEmitter emitter;
        private final Instant openedAt = Instant.now();
        private NotificationRow last;

        Connection(UUID userId, SseEmitter emitter) {
            this.userId = userId;
            this.emitter = emitter;
        }

        /** Sends a notification once, and only one newer than the last sent, so a stream never repeats one. */
        synchronized void send(NotificationRow row) {
            if (last != null && ORDER.compare(row, last) <= 0) {
                return;
            }
            try {
                emitter.send(SseEmitter.event()
                        .id(row.id().toString())
                        .name("notification")
                        .data(NotificationView.of(row), MediaType.APPLICATION_JSON));
                last = row;
            } catch (IOException | IllegalStateException gone) {
                drop(gone);
            }
        }

        synchronized void comment(String text) {
            try {
                emitter.send(SseEmitter.event().comment(text));
            } catch (IOException | IllegalStateException gone) {
                drop(gone);
            }
        }

        private void drop(Exception gone) {
            log.debug("notification stream of {} closed: {}", userId, gone.toString());
            remove(this);
            try {
                emitter.completeWithError(gone);
            } catch (IllegalStateException alreadyClosed) {
                log.trace("stream already closed", alreadyClosed);
            }
        }
    }
}
