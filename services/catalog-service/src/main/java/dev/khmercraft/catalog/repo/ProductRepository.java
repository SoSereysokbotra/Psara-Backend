package dev.khmercraft.catalog.repo;

import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.domain.ProductStatus;
import dev.khmercraft.catalog.domain.SellerTotals;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ProductRepository
        extends JpaRepository<Product, UUID>, JpaSpecificationExecutor<Product> {

    @EntityGraph(attributePaths = {"images", "variants"})
    Optional<Product> findBySlugAndStatus(String slug, ProductStatus status);

    @EntityGraph(attributePaths = {"images", "variants"})
    Optional<Product> findByIdAndStatus(UUID id, ProductStatus status);

    boolean existsBySlug(String slug);

    boolean existsBySlugAndIdNot(String slug, UUID id);

    List<Product> findByStoreId(UUID storeId);

    @EntityGraph(attributePaths = "images")
    @Query("select p from Product p where p.id in :ids order by p.id")
    List<Product> findByIdIn(Collection<UUID> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Product p where p.id in :ids order by p.id")
    List<Product> findByIdInForUpdate(Collection<UUID> ids);

    /** The oldest product supplies the names of its seller, as in the legacy aggregation. */
    @Query(nativeQuery = true, value = """
            SELECT seller_user_id AS "sellerUserId",
                   (array_agg(seller_name ORDER BY created_at, id))[1] AS "sellerName",
                   (array_agg(store_name ORDER BY created_at, id))[1] AS "storeName",
                   (array_agg(location ORDER BY created_at, id))[1] AS "location",
                   count(*) AS "productCount",
                   round(avg(rating), 1) AS "rating",
                   sum(review_count) AS "reviewCount",
                   sum(sold_count) AS "soldCount"
            FROM products
            WHERE status = 'ACTIVE'
            GROUP BY seller_user_id
            ORDER BY sum(sold_count) DESC, seller_user_id
            """)
    List<SellerTotals> sellerTotals();

    /** Products that are not archived, per store (admin sellers list, P12-T12). */
    interface StoreProductCount {
        UUID getStoreId();

        long getCount();
    }

    @Query("select p.storeId as storeId, count(p) as count from Product p"
            + " where p.storeId in :storeIds and p.status <> dev.khmercraft.catalog.domain.ProductStatus.ARCHIVED"
            + " group by p.storeId")
    List<StoreProductCount> countPerStore(List<UUID> storeIds);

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
