package dev.khmercraft.payout.repo;

import dev.khmercraft.payout.domain.PlatformSettings;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface PlatformSettingsRepository extends JpaRepository<PlatformSettings, UUID> {

    @Query("SELECT s FROM PlatformSettings s WHERE s.key = :key")
    Optional<PlatformSettings> findByKey(String key);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM PlatformSettings s WHERE s.key = :key")
    Optional<PlatformSettings> findByKeyForUpdate(String key);
}
