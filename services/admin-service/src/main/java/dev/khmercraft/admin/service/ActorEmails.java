package dev.khmercraft.admin.service;

import dev.khmercraft.admin.client.Upstreams;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * The actor email of an audit row (§21.5), which the access token does not carry: read from auth-service before the
 * consumer's transaction (A-6) and kept 10 minutes, so the insert itself makes no remote call (Q-124). An account
 * auth-service does not know is {@value #UNKNOWN}; auth-service down is an
 * {@link dev.khmercraft.admin.client.UpstreamUnavailableException}, so the message is retried.
 */
@Component
public class ActorEmails {

    static final String UNKNOWN = "(unknown)";
    static final Duration TTL = Duration.ofMinutes(10);
    /** Admin accounts are few; past this the cache simply starts again. */
    static final int MAX_ENTRIES = 1_000;

    private final Upstreams upstreams;
    private final Clock clock;
    private final Map<UUID, Entry> entries = new ConcurrentHashMap<>();

    public ActorEmails(Upstreams upstreams, Clock clock) {
        this.upstreams = upstreams;
        this.clock = clock;
    }

    private record Entry(String email, Instant readAt) {
    }

    /** Remote on a miss or a stale entry: call it outside any transaction. */
    public String resolve(UUID actorUserId) {
        Instant now = clock.instant();
        Entry entry = entries.get(actorUserId);
        if (entry != null && entry.readAt().plus(TTL).isAfter(now)) {
            return entry.email();
        }
        String email = upstreams.userEmail(actorUserId).filter(text -> !text.isBlank()).orElse(UNKNOWN);
        if (entries.size() >= MAX_ENTRIES) {
            entries.clear();
        }
        entries.put(actorUserId, new Entry(email, now));
        return email;
    }

    /** Local only: the email {@link #resolve} last read, however old. */
    public Optional<String> known(UUID actorUserId) {
        return Optional.ofNullable(entries.get(actorUserId)).map(Entry::email);
    }
}
