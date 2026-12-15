package dev.khmercraft.auth.repo;

import dev.khmercraft.auth.domain.PasswordHistoryEntry;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PasswordHistoryRepository extends JpaRepository<PasswordHistoryEntry, UUID> {

    /** The three most recent previous hashes, newest first (UUIDv7 ids break same-instant ties). */
    List<PasswordHistoryEntry> findTop3ByUserIdOrderByCreatedAtDescIdDesc(UUID userId);

    /** Deletes everything but the {@code keep} newest rows of the user. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            DELETE FROM password_history
            WHERE user_id = :userId
              AND id NOT IN (
                  SELECT id FROM password_history WHERE user_id = :userId
                  ORDER BY created_at DESC, id DESC LIMIT :keep)
            """, nativeQuery = true)
    int deleteAllButNewest(@Param("userId") UUID userId, @Param("keep") int keep);
}
