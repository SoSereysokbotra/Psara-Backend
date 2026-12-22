package dev.khmercraft.pos.repo;

import dev.khmercraft.pos.domain.PosKhqrSettings;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PosKhqrSettingsRepository extends JpaRepository<PosKhqrSettings, UUID> {
}
