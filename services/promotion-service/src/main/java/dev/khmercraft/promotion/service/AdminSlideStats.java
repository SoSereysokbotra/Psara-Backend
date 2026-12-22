package dev.khmercraft.promotion.service;

import java.sql.Timestamp;
import java.time.Clock;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Slide counts admin-service composes into the admin overview (P12-T12, legacy {@code getOverview}): slides waiting
 * for review, and approved slides running now.
 */
@Service
public class AdminSlideStats {

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public AdminSlideStats(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public record SlideStats(long pending, long live) {
    }

    @Transactional(readOnly = true)
    public SlideStats stats() {
        return jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE status = 'PENDING_APPROVAL') AS pending,
                       count(*) FILTER (WHERE status = 'APPROVED' AND start_date <= :now AND end_date >= :now) AS live
                  FROM promotion_slides
                """, new MapSqlParameterSource("now", Timestamp.from(clock.instant())),
                (rs, row) -> new SlideStats(rs.getLong("pending"), rs.getLong("live")));
    }
}
