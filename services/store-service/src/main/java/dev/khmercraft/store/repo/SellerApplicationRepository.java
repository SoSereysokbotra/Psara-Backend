package dev.khmercraft.store.repo;

import dev.khmercraft.store.domain.SellerApplication;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SellerApplicationRepository extends JpaRepository<SellerApplication, UUID> {

    boolean existsByUserIdAndStatusIn(UUID userId, List<String> statuses);

    Page<SellerApplication> findByStatus(String status, Pageable pageable);
}
