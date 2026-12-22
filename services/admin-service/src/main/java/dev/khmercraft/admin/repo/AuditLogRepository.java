package dev.khmercraft.admin.repo;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@code admin_audit_log} (§21.5): insert only; a row's id is its event's id, so a redelivery inserts nothing. */
@Repository
public class AuditLogRepository {

    private final JdbcTemplate jdbc;

    public AuditLogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** One audit row; {@code before}/{@code after} are JSON text or null, {@code ip} an address literal or null. */
    public record AuditRow(UUID id, UUID actorUserId, String actorEmail, String action, String entityType,
            String entityId, String before, String after, String reason, String ip, String userAgent,
            Instant createdAt) {
    }

    /** @return whether a row was inserted ({@code false} for a repeat of the same id) */
    public boolean insert(AuditRow row) {
        return jdbc.update("INSERT INTO admin_audit_log (id, actor_user_id, actor_email, action, entity_type, "
                        + "entity_id, before, after, reason, ip, user_agent, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, CAST(? AS inet), ?, ?) "
                        + "ON CONFLICT (id) DO NOTHING",
                row.id(), row.actorUserId(), row.actorEmail(), row.action(), row.entityType(), row.entityId(),
                row.before(), row.after(), row.reason(), row.ip(), row.userAgent(),
                Timestamp.from(row.createdAt())) == 1;
    }
}
