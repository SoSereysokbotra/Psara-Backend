package dev.khmercraft.pos.repo;

import dev.khmercraft.pos.domain.PosShift;
import dev.khmercraft.pos.domain.PosShiftStatus;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface PosShiftRepository extends JpaRepository<PosShift, UUID> {

    /** The store's open shifts, latest opened first; the legacy POS acts on the first. */
    List<PosShift> findByStoreIdAndStatusOrderByOpenedAtDesc(UUID storeId, PosShiftStatus status);

    Optional<PosShift> findFirstByStoreIdAndRegisterIdAndStatusOrderByOpenedAtDesc(
            UUID storeId, UUID registerId, PosShiftStatus status);

    Page<PosShift> findByStoreIdOrderByOpenedAtDesc(UUID storeId, Pageable pageable);

    List<PosShift> findTop10ByStoreIdOrderByOpenedAtDesc(UUID storeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from PosShift s where s.id = :id")
    Optional<PosShift> lockById(UUID id);
}
