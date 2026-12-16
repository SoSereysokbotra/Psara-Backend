package dev.khmercraft.store.repo;

import dev.khmercraft.store.domain.OnboardingStatus;
import dev.khmercraft.store.domain.Store;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface StoreRepository extends JpaRepository<Store, UUID> {

    Page<Store> findByOnboardingStatus(OnboardingStatus status, Pageable page);

    Optional<Store> findBySlug(String slug);

    List<Store> findByUserId(UUID userId);

    boolean existsBySlug(String slug);

    @Query(nativeQuery = true, value = """
            SELECT EXISTS (SELECT 1 FROM seller_applications WHERE user_id = :userId AND status = 'APPROVED')
            """)
    boolean hasApprovedApplication(UUID userId);
}
