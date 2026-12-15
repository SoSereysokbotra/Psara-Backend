package dev.khmercraft.auth.repo;

import dev.khmercraft.auth.domain.EmailVerificationCode;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface EmailVerificationCodeRepository extends JpaRepository<EmailVerificationCode, UUID> {

    /**
     * Latest issued code for a user, pinned for the verification transaction so concurrent attempts
     * are serialised and the attempt counter cannot be lost (BR-54).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<EmailVerificationCode> findFirstByUserIdOrderByCreatedAtDesc(UUID userId);
}
