package dev.khmercraft.media.repo;

import dev.khmercraft.media.domain.UploadSession;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UploadSessionRepository extends JpaRepository<UploadSession, UUID> {

    Optional<UploadSession> findByMediaId(UUID mediaId);
}
