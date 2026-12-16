package dev.khmercraft.catalog.repo;

import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.domain.ProductStatus;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ProductRepository
        extends JpaRepository<Product, UUID>, JpaSpecificationExecutor<Product> {

    @EntityGraph(attributePaths = {"images", "variants"})
    Optional<Product> findBySlugAndStatus(String slug, ProductStatus status);

    @EntityGraph(attributePaths = {"images", "variants"})
    Optional<Product> findByIdAndStatus(UUID id, ProductStatus status);

    boolean existsBySlug(String slug);

    @Query("""
            select p.category as category, p.subcategory as subcategory, count(p) as total
            from Product p
            where p.status = :status
            group by p.category, p.subcategory
            """)
    List<CategoryProductCount> countByCategory(ProductStatus status);

    @Modifying
    @Query("""
            update Product p
            set p.rating = :rating, p.reviewCount = :reviewCount, p.version = p.version + 1
            where p.id = :id
            """)
    int updateRating(UUID id, BigDecimal rating, int reviewCount);
}
