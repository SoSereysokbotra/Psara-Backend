package dev.khmercraft.catalog.repo;

import dev.khmercraft.catalog.domain.Category;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CategoryRepository extends JpaRepository<Category, UUID> {

    List<Category> findByVisibleTrueOrderBySortOrderAscNameAsc();

    List<Category> findAllByOrderBySortOrderAscNameAsc();

    List<Category> findByParentId(UUID parentId);

    Optional<Category> findBySlug(String slug);

    boolean existsBySlug(String slug);
}
