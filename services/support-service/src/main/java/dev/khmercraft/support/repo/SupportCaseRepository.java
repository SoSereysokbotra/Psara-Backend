package dev.khmercraft.support.repo;

import dev.khmercraft.support.domain.SupportCase;
import dev.khmercraft.support.domain.SupportStatus;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SupportCaseRepository extends JpaRepository<SupportCase, UUID> {

    /** Newest activity first, as the legacy list (updatedAt descending). */
    Sort NEWEST_ACTIVITY = Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.desc("id"));

    List<SupportCase> findByStoreId(UUID storeId, Sort sort);

    List<SupportCase> findByStoreIdAndStatus(UUID storeId, SupportStatus status, Sort sort);

    Page<SupportCase> findByStoreId(UUID storeId, Pageable page);

    Page<SupportCase> findByStoreIdAndStatus(UUID storeId, SupportStatus status, Pageable page);

    Page<SupportCase> findByStatus(SupportStatus status, Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from SupportCase c where c.id = :id")
    Optional<SupportCase> findByIdForUpdate(@Param("id") UUID id);

    @Query(value = "SELECT nextval('support_case_number_seq')", nativeQuery = true)
    long nextCaseNumber();
}
