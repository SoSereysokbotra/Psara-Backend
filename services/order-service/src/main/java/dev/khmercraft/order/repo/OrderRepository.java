package dev.khmercraft.order.repo;

import dev.khmercraft.order.domain.Order;
import dev.khmercraft.order.domain.OrderStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    Optional<Order> findByOrderNumber(String orderNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> findByIdForUpdate(UUID id);

    Page<Order> findByBuyerIdOrderByCreatedAtDesc(UUID buyerId, Pageable pageable);

    Page<Order> findByBuyerIdAndOrderStatusOrderByCreatedAtDesc(UUID buyerId, OrderStatus status, Pageable pageable);

    @Query("""
            select o from Order o
            where exists (
                select 1 from OrderItem i
                where i.orderId = o.id and i.sellerUserId = :sellerUserId
            )
            and (:status is null or o.orderStatus = :status)
            order by o.createdAt desc
            """)
    Page<Order> findSellerOrders(UUID sellerUserId, OrderStatus status, Pageable pageable);

    @Query("""
            select o from Order o
            where exists (
                select 1 from OrderItem i
                where i.orderId = o.id and i.storeId = :storeId
            )
            and (:filterStatus = false or o.orderStatus = :status)
            and (:filterFrom = false or o.createdAt >= :fromTime)
            and (:filterSearch = false
                or lower(o.orderNumber) like :searchPattern
                or lower(o.buyerName) like :searchPattern
                or lower(o.buyerPhone) like :searchPattern)
            order by o.createdAt desc
            """)
    Page<Order> findStoreOrders(
            UUID storeId,
            boolean filterStatus,
            OrderStatus status,
            boolean filterFrom,
            Instant fromTime,
            boolean filterSearch,
            String searchPattern,
            Pageable pageable);

    @Query("""
            select o from Order o
            where (:filterStatus = false or o.orderStatus = :status)
            and (:filterStore = false or exists (
                select 1 from OrderItem i
                where i.orderId = o.id and i.storeId = :storeId
            ))
            and (:filterBuyer = false or o.buyerId = :buyerId)
            and (:filterFrom = false or o.createdAt >= :fromTime)
            and (:filterTo = false or o.createdAt < :toTime)
            order by o.createdAt desc
            """)
    Page<Order> findAdminOrders(
            boolean filterStatus,
            OrderStatus status,
            boolean filterStore,
            UUID storeId,
            boolean filterBuyer,
            UUID buyerId,
            boolean filterFrom,
            Instant fromTime,
            boolean filterTo,
            Instant toTime,
            Pageable pageable);

    @Query("""
            select count(distinct o.id)
            from Order o
            join OrderItem i on i.orderId = o.id
            where i.productId = :productId and o.orderStatus in :statuses
            """)
    long countOpenOrdersForProduct(UUID productId, Collection<OrderStatus> statuses);

    @Query("""
            select o from Order o
            where o.buyerId = :buyerId
            and exists (
                select 1 from OrderItem i
                where i.orderId = o.id and i.storeId = :storeId
            )
            order by o.createdAt desc
            """)
    List<Order> findStoreCustomerOrders(UUID storeId, UUID buyerId);

    @Query(
            nativeQuery = true,
            value = """
                    SELECT o.buyer_id AS "buyerId",
                           (array_agg(o.buyer_name ORDER BY o.created_at DESC))[1] AS "buyerName",
                           (array_agg(o.buyer_phone ORDER BY o.created_at DESC))[1] AS "buyerPhone",
                           count(DISTINCT o.id) AS "orderCount",
                           COALESCE(sum(i.subtotal), 0) AS "totalSpent",
                           max(o.created_at) AS "lastOrderAt"
                    FROM orders o
                    JOIN order_items i ON i.order_id = o.id
                    WHERE i.store_id = :storeId
                      AND o.order_status <> 'CANCELLED'
                      AND (CAST(:search AS text) IS NULL
                           OR lower(o.buyer_name) LIKE CAST(:search AS text)
                           OR lower(o.buyer_phone) LIKE CAST(:search AS text))
                    GROUP BY o.buyer_id
                    ORDER BY max(o.created_at) DESC
                    LIMIT :limit OFFSET :offset
                    """)
    List<CustomerAggregate> findStoreCustomers(UUID storeId, String search, int limit, int offset);

    @Query(
            nativeQuery = true,
            value = """
                    SELECT count(DISTINCT o.buyer_id)
                    FROM orders o
                    JOIN order_items i ON i.order_id = o.id
                    WHERE i.store_id = :storeId
                      AND o.order_status <> 'CANCELLED'
                      AND (CAST(:search AS text) IS NULL
                           OR lower(o.buyer_name) LIKE CAST(:search AS text)
                           OR lower(o.buyer_phone) LIKE CAST(:search AS text))
                    """)
    long countStoreCustomers(UUID storeId, String search);

    @Query(
            nativeQuery = true,
            value = """
                    SELECT o.buyer_id AS "buyerId",
                           (array_agg(o.buyer_name ORDER BY o.created_at DESC))[1] AS "buyerName",
                           (array_agg(o.buyer_phone ORDER BY o.created_at DESC))[1] AS "buyerPhone",
                           count(DISTINCT o.id) AS "orderCount",
                           COALESCE(sum(i.subtotal), 0) AS "totalSpent",
                           max(o.created_at) AS "lastOrderAt"
                    FROM orders o
                    JOIN order_items i ON i.order_id = o.id
                    WHERE i.store_id = :storeId
                      AND o.buyer_id = :buyerId
                      AND o.order_status <> 'CANCELLED'
                    GROUP BY o.buyer_id
                    """)
    Optional<CustomerAggregate> findStoreCustomer(UUID storeId, UUID buyerId);
}
