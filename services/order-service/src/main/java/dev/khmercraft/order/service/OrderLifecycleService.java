package dev.khmercraft.order.service;

import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.domain.Money;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.order.domain.AlreadyInStatusException;
import dev.khmercraft.order.domain.DeliveryInfo;
import dev.khmercraft.order.domain.IllegalTransitionException;
import dev.khmercraft.order.domain.Order;
import dev.khmercraft.order.domain.OrderItem;
import dev.khmercraft.order.domain.OrderStateMachine;
import dev.khmercraft.order.domain.OrderStatus;
import dev.khmercraft.order.domain.OrderStatusHistory;
import dev.khmercraft.order.domain.PaymentMethod;
import dev.khmercraft.order.domain.PaymentStatus;
import dev.khmercraft.order.domain.RefundStatus;
import dev.khmercraft.order.domain.StatusActor;
import dev.khmercraft.order.repo.CustomerAggregate;
import dev.khmercraft.order.repo.DeliveryInfoRepository;
import dev.khmercraft.order.repo.OrderItemRepository;
import dev.khmercraft.order.repo.OrderRepository;
import dev.khmercraft.order.repo.OrderStatusHistoryRepository;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Order lifecycle transitions, role-scoped queries, customer aggregations, and internal hooks (P5-T9..T14). */
@Service
public class OrderLifecycleService {

    private static final Set<OrderStatus> OPEN_STATUSES = Set.of(
            OrderStatus.PENDING, OrderStatus.CONFIRMED, OrderStatus.SHIPPED);

    private final OrderRepository orders;
    private final OrderItemRepository items;
    private final DeliveryInfoRepository deliveryInfos;
    private final OrderStatusHistoryRepository histories;
    private final CatalogOrderClient catalogClient;
    private final StoreOrderClient storeClient;
    private final IdGenerator ids;
    private final Clock clock;
    private final Outbox outbox;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readTransaction;

    public OrderLifecycleService(
            OrderRepository orders,
            OrderItemRepository items,
            DeliveryInfoRepository deliveryInfos,
            OrderStatusHistoryRepository histories,
            CatalogOrderClient catalogClient,
            StoreOrderClient storeClient,
            IdGenerator ids,
            Clock clock,
            Outbox outbox,
            PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.items = items;
        this.deliveryInfos = deliveryInfos;
        this.histories = histories;
        this.catalogClient = catalogClient;
        this.storeClient = storeClient;
        this.ids = ids;
        this.clock = clock;
        this.outbox = outbox;
        this.transaction = new TransactionTemplate(transactionManager);
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
    }

    public record OpenOrdersResult(boolean open, long count) {
    }

    public record CustomerSummary(
            UUID buyerId,
            String buyerName,
            String buyerPhone,
            long orderCount,
            BigDecimal totalSpent,
            Instant lastOrderAt) {

        static CustomerSummary from(CustomerAggregate aggregate) {
            return new CustomerSummary(
                    aggregate.getBuyerId(),
                    aggregate.getBuyerName(),
                    aggregate.getBuyerPhone(),
                    aggregate.getOrderCount(),
                    aggregate.getTotalSpent(),
                    aggregate.getLastOrderAt());
        }
    }

    public record CustomerDetail(CustomerSummary summary, List<OrderView> orders) {
    }

    public OrderView transitionStatus(CurrentUser caller, String idOrNumber, OrderStatus targetStatus, String note) {
        StatusActor actor = actorOf(caller);
        OrderView updated = Objects.requireNonNull(transaction.execute(txStatus -> {
            Order order = findByReferenceForUpdate(idOrNumber);
            UUID orderId = order.getId();
            List<OrderItem> orderItems = items.findByOrderId(orderId);
            assertVisible(caller, actor, order, orderItems);

            OrderStatus previous = order.getOrderStatus();
            try {
                OrderStateMachine.validateTransition(previous, targetStatus, actor);
            } catch (AlreadyInStatusException already) {
                throw new PlatformException(ErrorCode.ALREADY_IN_STATUS, already.getMessage());
            } catch (IllegalTransitionException illegal) {
                throw new PlatformException(ErrorCode.ILLEGAL_TRANSITION, illegal.getMessage());
            }

            Instant now = clock.instant();
            order.setOrderStatus(targetStatus);
            order.setUpdatedAt(now);
            // Spec §5.5 and §19 order rules: COD is collected at the door, so delivery makes it PAID (BUG-040).
            if (targetStatus == OrderStatus.DELIVERED
                    && order.getPaymentMethod() == PaymentMethod.COD
                    && order.getPaymentStatus() != PaymentStatus.PAID) {
                order.setPaymentStatus(PaymentStatus.PAID);
            }
            boolean refundRequested = targetStatus == OrderStatus.CANCELLED
                    && order.getPaymentStatus() == PaymentStatus.PAID;

            OrderStatusHistory entry = new OrderStatusHistory();
            entry.setId(ids.nextId());
            entry.setOrderId(orderId);
            entry.setStatus(targetStatus);
            entry.setAt(now);
            entry.setByRole(actor);
            entry.setByUserId(caller.id());
            entry.setNote(note);
            histories.save(entry);

            outbox.append(new OutboxMessage(
                    "order",
                    orderId,
                    "order.status.changed.v1",
                    Map.of(
                            "orderId", orderId,
                            "orderNumber", order.getOrderNumber(),
                            "fromStatus", previous.name(),
                            "toStatus", targetStatus.name(),
                            "actor", actor.name(),
                            "occurredAt", now),
                    "order:" + orderId + ":status:" + targetStatus.name()));

            if (targetStatus == OrderStatus.CANCELLED) {
                outbox.append(new OutboxMessage(
                        "order",
                        orderId,
                        "order.cancelled.v1",
                        Map.of(
                                "orderId", orderId,
                                "orderNumber", order.getOrderNumber(),
                                "actor", actor.name(),
                                "refundRequested", refundRequested,
                                "occurredAt", now),
                        "order:" + orderId + ":cancelled"));
            } else if (targetStatus == OrderStatus.DELIVERED) {
                outbox.append(new OutboxMessage(
                        "order",
                        orderId,
                        "order.delivered.v1",
                        Map.of(
                                "orderId", orderId,
                                "orderNumber", order.getOrderNumber(),
                                "buyerId", order.getBuyerId(),
                                "occurredAt", now),
                        "order:" + orderId + ":delivered"));
            }

            DeliveryInfo delivery = deliveryInfos.findById(orderId).orElseGet(DeliveryInfo::new);
            List<OrderStatusHistory> historyList = histories.findByOrderIdOrderByAtAsc(orderId);
            return buildView(caller, actor, order, orderItems, delivery, historyList);
        }));

        if (targetStatus == OrderStatus.CANCELLED) {
            catalogClient.releaseStockBestEffort(updated.order().getId());
        }
        return updated;
    }

    public OrderView getOrder(CurrentUser caller, String idOrNumber) {
        return Objects.requireNonNull(readTransaction.execute(status -> {
            StatusActor actor = actorOf(caller);
            Order order = findByReference(idOrNumber);
            UUID orderId = order.getId();
            List<OrderItem> orderItems = items.findByOrderId(orderId);
            assertVisible(caller, actor, order, orderItems);
            DeliveryInfo delivery = deliveryInfos.findById(orderId).orElseGet(DeliveryInfo::new);
            List<OrderStatusHistory> historyList = histories.findByOrderIdOrderByAtAsc(orderId);
            return buildView(caller, actor, order, orderItems, delivery, historyList);
        }));
    }

    public PageResponse<OrderView> listBuyerOrders(UUID buyerId, OrderStatus status, int page, int limit) {
        return Objects.requireNonNull(readTransaction.execute(tx -> {
            PageRequest pageable = PageRequest.of(page - 1, limit);
            Page<Order> result = status == null
                    ? orders.findByBuyerIdOrderByCreatedAtDesc(buyerId, pageable)
                    : orders.findByBuyerIdAndOrderStatusOrderByCreatedAtDesc(buyerId, status, pageable);
            return hydratePage(result, null, StatusActor.BUYER);
        }));
    }

    public PageResponse<OrderView> listSellerOrders(CurrentUser caller, OrderStatus status, int page, int limit) {
        requireSellerOrAdmin(caller);
        StatusActor actor = actorOf(caller);
        UUID sellerScope = actor == StatusActor.SELLER ? caller.id() : null;
        return Objects.requireNonNull(readTransaction.execute(tx -> {
            PageRequest pageable = PageRequest.of(page - 1, limit);
            Page<Order> result = orders.findSellerOrders(caller.id(), status, pageable);
            return hydratePage(result, sellerScope, actor);
        }));
    }

    public PageResponse<OrderView> listStoreOrders(
            CurrentUser caller,
            UUID storeId,
            OrderStatus status,
            String search,
            String dateRange,
            int page,
            int limit) {
        requireSeller(caller);
        storeClient.assertStoreOwner(storeId, caller.id());
        Instant fromTime = dateRangeStart(dateRange);
        String searchPattern = searchPattern(search);
        return Objects.requireNonNull(readTransaction.execute(tx -> {
            PageRequest pageable = PageRequest.of(page - 1, limit);
            Page<Order> result = orders.findStoreOrders(
                    storeId,
                    status != null,
                    status != null ? status : OrderStatus.PENDING,
                    fromTime != null,
                    fromTime != null ? fromTime : Instant.EPOCH,
                    searchPattern != null,
                    searchPattern != null ? searchPattern : "%",
                    pageable);
            return hydratePage(result, caller.id(), StatusActor.SELLER);
        }));
    }

    public PageResponse<OrderView> listAdminOrders(
            CurrentUser caller,
            OrderStatus status,
            UUID storeId,
            UUID buyerId,
            LocalDate from,
            LocalDate to,
            int page,
            int limit) {
        requireAdmin(caller);
        if (from != null && to != null && from.isAfter(to)) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "from must not be after to");
        }
        Instant fromTime = from == null ? null : from.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant toTime = to == null ? null : to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        UUID zeroId = new UUID(0L, 0L);
        return Objects.requireNonNull(readTransaction.execute(tx -> {
            PageRequest pageable = PageRequest.of(page - 1, limit);
            Page<Order> result = orders.findAdminOrders(
                    status != null,
                    status != null ? status : OrderStatus.PENDING,
                    storeId != null,
                    storeId != null ? storeId : zeroId,
                    buyerId != null,
                    buyerId != null ? buyerId : zeroId,
                    fromTime != null,
                    fromTime != null ? fromTime : Instant.EPOCH,
                    toTime != null,
                    toTime != null ? toTime : Instant.EPOCH,
                    pageable);
            return hydratePage(result, null, StatusActor.ADMIN);
        }));
    }

    public PageResponse<CustomerSummary> listStoreCustomers(
            CurrentUser caller, UUID storeId, String search, int page, int limit) {
        requireSeller(caller);
        storeClient.assertStoreOwner(storeId, caller.id());
        String searchPattern = searchPattern(search);
        return Objects.requireNonNull(readTransaction.execute(tx -> {
            int offset = (page - 1) * limit;
            List<CustomerSummary> rows = orders.findStoreCustomers(storeId, searchPattern, limit, offset)
                    .stream()
                    .map(CustomerSummary::from)
                    .toList();
            long total = orders.countStoreCustomers(storeId, searchPattern);
            return new PageResponse<>(rows, page, limit, total);
        }));
    }

    public CustomerDetail getStoreCustomerDetail(CurrentUser caller, UUID storeId, UUID buyerId) {
        requireSeller(caller);
        storeClient.assertStoreOwner(storeId, caller.id());
        return Objects.requireNonNull(readTransaction.execute(tx -> {
            CustomerSummary summary = orders.findStoreCustomer(storeId, buyerId)
                    .map(CustomerSummary::from)
                    .orElseThrow(() -> new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Customer not found"));
            List<Order> customerOrders = orders.findStoreCustomerOrders(storeId, buyerId);
            List<OrderView> views = hydrateList(customerOrders, caller.id(), StatusActor.SELLER);
            return new CustomerDetail(summary, views);
        }));
    }

    public OrderView getInternalOrder(UUID orderId) {
        return Objects.requireNonNull(readTransaction.execute(tx -> {
            Order order = orders.findById(orderId)
                    .orElseThrow(() -> new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found"));
            List<OrderItem> orderItems = items.findByOrderId(orderId);
            DeliveryInfo delivery = deliveryInfos.findById(orderId).orElseGet(DeliveryInfo::new);
            List<OrderStatusHistory> historyList = histories.findByOrderIdOrderByAtAsc(orderId);
            return OrderView.of(order, orderItems, delivery, historyList);
        }));
    }

    public OrderView markPaid(UUID orderId, String paymentTranId) {
        return Objects.requireNonNull(transaction.execute(tx -> {
            Order order = orders.findByIdForUpdate(orderId)
                    .orElseThrow(() -> new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found"));
            if (order.getOrderStatus() == OrderStatus.CANCELLED) {
                throw new PlatformException(ErrorCode.ORDER_NOT_PAYABLE, "Cancelled order cannot be marked paid");
            }
            if (order.getPaymentStatus() != PaymentStatus.PAID) {
                order.setPaymentStatus(PaymentStatus.PAID);
                if (paymentTranId != null && !paymentTranId.isBlank()) {
                    order.setPaymentTranId(paymentTranId.trim());
                }
                order.setUpdatedAt(clock.instant());
            }
            List<OrderItem> orderItems = items.findByOrderId(orderId);
            DeliveryInfo delivery = deliveryInfos.findById(orderId).orElseGet(DeliveryInfo::new);
            List<OrderStatusHistory> historyList = histories.findByOrderIdOrderByAtAsc(orderId);
            return OrderView.of(order, orderItems, delivery, historyList);
        }));
    }

    /**
     * Records one refund. {@code amount} is that refund's own amount, as {@code payment.refunded.v1} carries it, and is
     * added to what was refunded before (BUG-041); no amount means the rest of the order. The total never passes the
     * order total. The event consumer claims each event id in the same transaction, so a redelivery adds nothing.
     */
    public OrderView markRefunded(UUID orderId, BigDecimal amount) {
        return Objects.requireNonNull(transaction.execute(tx -> {
            Order order = orders.findByIdForUpdate(orderId)
                    .orElseThrow(() -> new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found"));
            BigDecimal before = order.getRefundedAmount() == null ? BigDecimal.ZERO : order.getRefundedAmount();
            BigDecimal refunded = amount != null
                    ? before.add(new Money(amount).amount()).min(order.getTotalAmount())
                    : order.getTotalAmount();
            order.setRefundedAmount(refunded);
            if (refunded.compareTo(order.getTotalAmount()) >= 0) {
                order.setRefundStatus(RefundStatus.FULL);
                order.setPaymentStatus(PaymentStatus.REFUNDED);
            } else {
                order.setRefundStatus(RefundStatus.PARTIAL);
            }
            order.setUpdatedAt(clock.instant());
            List<OrderItem> orderItems = items.findByOrderId(orderId);
            DeliveryInfo delivery = deliveryInfos.findById(orderId).orElseGet(DeliveryInfo::new);
            List<OrderStatusHistory> historyList = histories.findByOrderIdOrderByAtAsc(orderId);
            return OrderView.of(order, orderItems, delivery, historyList);
        }));
    }

    public void onPaymentFailed(UUID orderId, String reason) {
        boolean shouldRelease = Boolean.TRUE.equals(transaction.execute(tx -> {
            Order order = orders.findByIdForUpdate(orderId).orElse(null);
            if (order == null || order.getOrderStatus() == OrderStatus.CANCELLED) {
                return false;
            }
            Instant now = clock.instant();
            order.setPaymentStatus(PaymentStatus.FAILED);
            if (order.getOrderStatus() == OrderStatus.PENDING) {
                order.setOrderStatus(OrderStatus.CANCELLED);
                OrderStatusHistory entry = new OrderStatusHistory();
                entry.setId(ids.nextId());
                entry.setOrderId(orderId);
                entry.setStatus(OrderStatus.CANCELLED);
                entry.setAt(now);
                entry.setByRole(StatusActor.SYSTEM);
                entry.setNote(reason != null ? reason : "Payment failed");
                histories.save(entry);

                outbox.append(new OutboxMessage(
                        "order",
                        orderId,
                        "order.cancelled.v1",
                        Map.of(
                                "orderId", orderId,
                                "orderNumber", order.getOrderNumber(),
                                "reason", "PAYMENT_FAILED",
                                "occurredAt", now),
                        "order:" + orderId + ":cancelled"));
                order.setUpdatedAt(now);
                return true;
            }
            order.setUpdatedAt(now);
            return false;
        }));
        if (shouldRelease) {
            catalogClient.releaseStockBestEffort(orderId);
        }
    }

    public OpenOrdersResult openForProduct(UUID productId) {
        long count = orders.countOpenOrdersForProduct(productId, OPEN_STATUSES);
        return new OpenOrdersResult(count > 0, count);
    }

    private Order findByReference(String idOrNumber) {
        UUID id = parseUuid(idOrNumber);
        if (id != null) {
            return orders.findById(id)
                    .orElseThrow(() -> new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found"));
        }
        return findByOrderNumber(idOrNumber);
    }

    private Order findByReferenceForUpdate(String idOrNumber) {
        UUID id = parseUuid(idOrNumber);
        if (id != null) {
            return orders.findByIdForUpdate(id)
                    .orElseThrow(() -> new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found"));
        }
        Order found = findByOrderNumber(idOrNumber);
        return orders.findByIdForUpdate(found.getId())
                .orElseThrow(() -> new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found"));
    }

    private Order findByOrderNumber(String orderNumber) {
        if (orderNumber == null || orderNumber.isBlank()) {
            throw new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found");
        }
        return orders.findByOrderNumber(orderNumber.trim())
                .orElseThrow(() -> new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found"));
    }

    private static UUID parseUuid(String value) {
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException notUuid) {
            return null;
        }
    }

    private Instant dateRangeStart(String dateRange) {
        if (dateRange == null || dateRange.isBlank()) {
            return null;
        }
        return switch (dateRange.trim()) {
            case "7d" -> clock.instant().minus(Duration.ofDays(7));
            case "30d" -> clock.instant().minus(Duration.ofDays(30));
            case "month" -> LocalDate.now(clock).withDayOfMonth(1).atStartOfDay(ZoneOffset.UTC).toInstant();
            default -> throw new PlatformException(
                    ErrorCode.VALIDATION_ERROR, "dateRange must be one of 7d, 30d, month");
        };
    }

    private static String searchPattern(String search) {
        if (search == null || search.isBlank()) {
            return null;
        }
        return "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
    }

    private PageResponse<OrderView> hydratePage(Page<Order> page, UUID sellerUserId, StatusActor actor) {
        List<OrderView> views = hydrateList(page.getContent(), sellerUserId, actor);
        return new PageResponse<>(views, page.getNumber() + 1, page.getSize(), page.getTotalElements());
    }

    private List<OrderView> hydrateList(List<Order> orderList, UUID sellerUserId, StatusActor actor) {
        if (orderList.isEmpty()) {
            return List.of();
        }
        List<UUID> orderIds = orderList.stream().map(Order::getId).toList();
        Map<UUID, List<OrderItem>> itemsByOrder = items.findByOrderIdIn(orderIds)
                .stream()
                .collect(Collectors.groupingBy(OrderItem::getOrderId));
        Map<UUID, DeliveryInfo> deliveryByOrder = deliveryInfos.findByOrderIdIn(orderIds)
                .stream()
                .collect(Collectors.toMap(DeliveryInfo::getOrderId, Function.identity()));
        Map<UUID, List<OrderStatusHistory>> historyByOrder = histories.findByOrderIdInOrderByAtAsc(orderIds)
                .stream()
                .collect(Collectors.groupingBy(OrderStatusHistory::getOrderId));

        return orderList.stream()
                .map(order -> buildViewForActor(
                        sellerUserId,
                        actor,
                        order,
                        itemsByOrder.getOrDefault(order.getId(), List.of()),
                        deliveryByOrder.getOrDefault(order.getId(), new DeliveryInfo()),
                        historyByOrder.getOrDefault(order.getId(), List.of())))
                .toList();
    }

    private static OrderView buildView(
            CurrentUser caller,
            StatusActor actor,
            Order order,
            List<OrderItem> orderItems,
            DeliveryInfo delivery,
            List<OrderStatusHistory> historyList) {
        UUID sellerId = actor == StatusActor.SELLER ? caller.id() : null;
        return buildViewForActor(sellerId, actor, order, orderItems, delivery, historyList);
    }

    private static OrderView buildViewForActor(
            UUID sellerUserId,
            StatusActor actor,
            Order order,
            List<OrderItem> orderItems,
            DeliveryInfo delivery,
            List<OrderStatusHistory> historyList) {
        List<OrderItem> myItems = null;
        BigDecimal myTotal = null;
        if (sellerUserId != null) {
            myItems = orderItems.stream()
                    .filter(item -> sellerUserId.equals(item.getSellerUserId()))
                    .toList();
            Money total = new Money(BigDecimal.ZERO);
            for (OrderItem item : myItems) {
                total = total.add(new Money(item.getSubtotal()));
            }
            myTotal = total.amount();
        }
        List<OrderStatus> actions = OrderStateMachine.availableActions(order.getOrderStatus(), actor);
        return new OrderView(order, orderItems, delivery, historyList, myItems, myTotal, actions);
    }

    private static void assertVisible(
            CurrentUser caller, StatusActor actor, Order order, List<OrderItem> orderItems) {
        if (actor == StatusActor.ADMIN) {
            return;
        }
        if (actor == StatusActor.SELLER) {
            boolean ownsLine = orderItems.stream().anyMatch(item -> caller.id().equals(item.getSellerUserId()));
            if (!ownsLine) {
                throw new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found");
            }
            return;
        }
        if (!caller.id().equals(order.getBuyerId())) {
            throw new PlatformException(ErrorCode.ORDER_NOT_FOUND, "Order not found");
        }
    }

    private static StatusActor actorOf(CurrentUser caller) {
        if (caller.hasRole("ADMIN")) {
            return StatusActor.ADMIN;
        }
        if (caller.hasRole("SELLER")) {
            return StatusActor.SELLER;
        }
        return StatusActor.BUYER;
    }

    private static void requireSeller(CurrentUser caller) {
        if (!caller.hasRole("SELLER")) {
            throw new PlatformException(ErrorCode.FORBIDDEN, "Seller role required");
        }
    }

    private static void requireSellerOrAdmin(CurrentUser caller) {
        if (!caller.hasRole("SELLER") && !caller.hasRole("ADMIN")) {
            throw new PlatformException(ErrorCode.FORBIDDEN, "Seller or admin role required");
        }
    }

    private static void requireAdmin(CurrentUser caller) {
        if (!caller.hasRole("ADMIN")) {
            throw new PlatformException(ErrorCode.FORBIDDEN, "Admin role required");
        }
    }
}
