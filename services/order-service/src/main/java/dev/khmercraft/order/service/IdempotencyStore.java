package dev.khmercraft.order.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Persists Idempotency-Key responses scoped to the caller (P5-T6). */
@Component
public class IdempotencyStore {

    private static final Duration TTL = Duration.ofHours(24);

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public IdempotencyStore(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    public record StoredResponse(int statusCode, String bodyJson) {
    }

    public Optional<StoredResponse> find(UUID userId, String rawKey, String requestHash) {
        String scopedKey = scopeKey(userId, rawKey);
        Instant now = clock.instant();
        List<IdempotencyRecord> rows = jdbcTemplate.query("""
                SELECT request_hash, response_status, response_body::text
                FROM idempotency_keys
                WHERE key = ? AND expires_at > ?
                """,
                (rs, rowNum) -> mapRow(rs),
                scopedKey,
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        IdempotencyRecord record = rows.getFirst();
        if (!record.requestHash().equals(requestHash)) {
            throw new PlatformException(
                    ErrorCode.ILLEGAL_TRANSITION,
                    "Idempotency-Key cannot be reused with a different request payload");
        }
        return Optional.of(new StoredResponse(record.statusCode(), record.bodyJson()));
    }

    public void save(UUID userId, String rawKey, String endpoint, String requestHash, int statusCode, String bodyJson) {
        String scopedKey = scopeKey(userId, rawKey);
        Instant now = clock.instant();
        Instant expiresAt = now.plus(TTL);
        jdbcTemplate.update("""
                INSERT INTO idempotency_keys (key, endpoint, request_hash, response_status, response_body, created_at, expires_at)
                VALUES (?, ?, ?, ?, CAST(? AS JSONB), ?, ?)
                ON CONFLICT (key) DO NOTHING
                """,
                scopedKey,
                endpoint,
                requestHash,
                statusCode,
                bodyJson,
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC));
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 not available", exception);
        }
    }

    private static String scopeKey(UUID userId, String rawKey) {
        return userId + ":" + sha256Hex(rawKey);
    }

    private static IdempotencyRecord mapRow(ResultSet rs) throws SQLException {
        return new IdempotencyRecord(rs.getString(1), rs.getInt(2), rs.getString(3));
    }

    private record IdempotencyRecord(String requestHash, int statusCode, String bodyJson) {
    }
}
