package dev.khmercraft.order.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.domain.Money;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.order.domain.DeliveryFee;
import dev.khmercraft.order.domain.DeliveryInfo;
import dev.khmercraft.order.domain.Order;
import dev.khmercraft.order.domain.OrderChannel;
import dev.khmercraft.order.domain.OrderItem;
import dev.khmercraft.order.domain.OrderNumberGenerator;
import dev.khmercraft.order.domain.OrderSaga;
import dev.khmercraft.order.domain.OrderStatus;
import dev.khmercraft.order.domain.OrderStatusHistory;
import dev.khmercraft.order.domain.PaymentMethod;
import dev.khmercraft.order.domain.RefundStatus;
import dev.khmercraft.order.domain.StatusActor;
import dev.khmercraft.order.repo.DeliveryInfoRepository;
import dev.khmercraft.order.repo.OrderItemRepository;
import dev.khmercraft.order.repo.OrderRepository;
import dev.khmercraft.order.repo.OrderSagaRepository;
import dev.khmercraft.order.repo.OrderStatusHistoryRepository;
import dev.khmercraft.order.service.CatalogOrderClient.ReserveLineRequest;
import dev.khmercraft.order.service.CatalogOrderClient.ReservedLine;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Checkout saga (P5-T5, P5-T7, P5-T8):
 * resolve lines -> reserve stock -> persist order + outbox -> clear cart -> payment intent.
 */
@Service
public class OrderCheckoutService {

    private static final int MAX_LINES = 50;
    private static final int MAX_QUANTITY = 999;

    private final OrderRepository orders;
    private final OrderItemRepository items;
    private final DeliveryInfoRepository deliveryInfos;
    private final OrderStatusHistoryRepository histories;
    private final OrderSagaRepository sagas;
    private final CatalogOrderClient catalogClient;
    private final CartOrderClient cartClient;
    private final PaymentOrderClient paymentClient;
    private final OrderNumberGenerator orderNumbers;
    private final IdGenerator ids;
    private final Clock clock;
    private final Outbox outbox;
    private final TransactionTemplate transaction;

    public OrderCheckoutService(
            OrderRepository orders,
            OrderItemRepository items,
            DeliveryInfoRepository deliveryInfos,
            OrderStatusHistoryRepository histories,
            OrderSagaRepository sagas,
            CatalogOrderClient catalogClient,
            CartOrderClient cartClient,
            PaymentOrderClient paymentClient,
            OrderNumberGenerator orderNumbers,
            IdGenerator ids,
            Clock clock,
            Outbox outbox,
            PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.items = items;
        this.deliveryInfos = deliveryInfos;
        this.histories = histories;
        this.sagas = sagas;
        this.catalogClient = catalogClient;
        this.cartClient = cartClient;
        this.paymentClient = paymentClient;
        this.orderNumbers = orderNumbers;
        this.ids = ids;
        this.clock = clock;
        this.outbox = outbox;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record CheckoutItem(UUID productId, int quantity) {
    }

    public record DeliveryInput(
            String fullName,
            String phone,
            String province,
            String city,
            String address,
            String note) {
    }

    public record CheckoutCommand(
            UUID buyerId,
            List<CheckoutItem> items,
            DeliveryInput deliveryInfo,
            PaymentMethod paymentMethod,
            OrderChannel channel) {
    }

    public OrderView checkout(CheckoutCommand command) {
        List<ReserveLineRequest> reserveLines = resolveAndMergeLines(command.buyerId(), command.items());
        UUID orderId = ids.nextId();
        String orderNumber = orderNumbers.nextMarketplaceNumber();

        recordSagaStart(orderId);
        List<ReservedLine> reserved;
        try {
            reserved = catalogClient.reserveStock(orderId, reserveLines);
        } catch (RuntimeException reserveFailure) {
            markSagaState(orderId, "FAILED", reserveFailure.getMessage());
            throw reserveFailure;
        }

        OrderView persisted;
        try {
            persisted = Objects.requireNonNull(transaction.execute(
                    status -> persistOrder(orderId, orderNumber, command, reserved)));
        } catch (RuntimeException persistenceFailure) {
            boolean released = catalogClient.releaseStockBestEffort(orderId);
            markSagaState(orderId, released ? "COMPENSATED" : "RESERVING", persistenceFailure.getMessage());
            throw persistenceFailure;
        }

        if (command.items() == null || command.items().isEmpty()) {
            cartClient.clearCartBestEffort(command.buyerId());
        }

        if (command.paymentMethod() == PaymentMethod.ABA_PAYWAY) {
            try {
                PaymentOrderClient.PaymentIntent intent = paymentClient.createPaymentIntent(
                        orderId,
                        orderNumber,
                        command.buyerId(),
                        persisted.order().getTotalAmount());
                markPaymentTranId(orderId, intent.tranId());
                persisted.order().setPaymentTranId(intent.tranId());
            } catch (RuntimeException paymentFailure) {
                cancelOnPaymentInitFailure(orderId);
                catalogClient.releaseStockBestEffort(orderId);
                throw paymentFailure;
            }
        }

        return persisted;
    }

    private List<ReserveLineRequest> resolveAndMergeLines(UUID buyerId, List<CheckoutItem> requested) {
        Map<UUID, Integer> merged = new TreeMap<>();
        if (requested != null && !requested.isEmpty()) {
            for (CheckoutItem item : requested) {
                merged.merge(item.productId(), item.quantity(), Integer::sum);
            }
        } else {
            List<CartOrderClient.CartLine> cartLines = cartClient.getCartItems(buyerId);
            if (cartLines.isEmpty()) {
                throw new PlatformException(ErrorCode.CART_EMPTY, "Cart is empty");
            }
            for (CartOrderClient.CartLine line : cartLines) {
                merged.merge(line.productId(), line.quantity(), Integer::sum);
            }
        }
        if (merged.size() > MAX_LINES) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Too many distinct items in order");
        }
        List<ReserveLineRequest> lines = new ArrayList<>(merged.size());
        for (Map.Entry<UUID, Integer> entry : merged.entrySet()) {
            int qty = entry.getValue();
            if (qty < 1 || qty > MAX_QUANTITY) {
                throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Item quantity must be between 1 and 999");
            }
            lines.add(new ReserveLineRequest(entry.getKey(), qty));
        }
        return lines;
    }

    private OrderView persistOrder(
            UUID orderId,
            String orderNumber,
            CheckoutCommand command,
            List<ReservedLine> reserved) {
        Instant now = clock.instant();
        Money subtotalMoney = new Money(BigDecimal.ZERO);
        for (ReservedLine line : reserved) {
            subtotalMoney = subtotalMoney.add(new Money(line.subtotal()));
        }
        BigDecimal subtotal = subtotalMoney.amount();
        BigDecimal deliveryFee = DeliveryFee.forSubtotal(subtotal);
        BigDecimal totalAmount = subtotalMoney.add(new Money(deliveryFee)).amount();

        Order order = new Order();
        order.setId(orderId);
        order.setOrderNumber(orderNumber);
        order.setBuyerId(command.buyerId());
        order.setBuyerName(command.deliveryInfo().fullName().trim());
        order.setBuyerPhone(command.deliveryInfo().phone().trim());
        order.setPaymentMethod(command.paymentMethod());
        order.setPaymentStatus(command.paymentMethod().initialPaymentStatus());
        order.setOrderStatus(OrderStatus.PENDING);
        order.setSubtotal(subtotal);
        order.setDeliveryFee(deliveryFee);
        order.setDiscountAmount(BigDecimal.ZERO.setScale(2));
        order.setTaxAmount(BigDecimal.ZERO.setScale(2));
        order.setTotalAmount(totalAmount);
        order.setChannel(command.channel() != null ? command.channel() : OrderChannel.MARKETPLACE);
        order.setVoided(false);
        order.setRefundStatus(RefundStatus.NONE);
        order.setRefundedAmount(BigDecimal.ZERO.setScale(2));
        order.setCreatedAt(now);
        order.setUpdatedAt(now);
        orders.save(order);

        List<OrderItem> savedItems = new ArrayList<>(reserved.size());
        for (ReservedLine line : reserved) {
            OrderItem item = new OrderItem();
            item.setId(ids.nextId());
            item.setOrderId(orderId);
            item.setProductId(line.productId());
            item.setProductName(line.name());
            item.setProductImage(line.image());
            item.setStoreId(line.sellerId());
            item.setSellerUserId(line.sellerUserId());
            item.setSellerName(line.sellerName());
            item.setStoreName(line.storeName());
            item.setUnitPrice(line.price());
            item.setQuantity(line.quantity());
            item.setSubtotal(line.subtotal());
            savedItems.add(items.save(item));
        }

        DeliveryInfo delivery = new DeliveryInfo();
        delivery.setOrderId(orderId);
        delivery.setFullName(command.deliveryInfo().fullName().trim());
        delivery.setPhone(command.deliveryInfo().phone().trim());
        delivery.setProvince(command.deliveryInfo().province().trim());
        delivery.setCity(command.deliveryInfo().city().trim());
        delivery.setAddress(command.deliveryInfo().address().trim());
        delivery.setNote(command.deliveryInfo().note());
        deliveryInfos.save(delivery);

        OrderStatusHistory history = new OrderStatusHistory();
        history.setId(ids.nextId());
        history.setOrderId(orderId);
        history.setStatus(OrderStatus.PENDING);
        history.setAt(now);
        history.setByRole(StatusActor.BUYER);
        history.setByUserId(command.buyerId());
        history.setNote(null);
        histories.save(history);

        outbox.append(new OutboxMessage(
                "order",
                orderId,
                "order.placed.v1",
                Map.of(
                        "orderId", orderId,
                        "orderNumber", orderNumber,
                        "buyerId", command.buyerId(),
                        "paymentMethod", command.paymentMethod().name(),
                        "totalAmount", totalAmount,
                        "occurredAt", now),
                "order:" + orderId + ":placed"));

        sagas.findByOrderId(orderId).ifPresent(saga -> {
            saga.setState("COMPLETED");
            saga.setUpdatedAt(now);
        });

        return OrderView.of(order, savedItems, delivery, List.of(history));
    }

    private void recordSagaStart(UUID orderId) {
        transaction.executeWithoutResult(status -> {
            Instant now = clock.instant();
            OrderSaga saga = new OrderSaga();
            saga.setId(ids.nextId());
            saga.setOrderId(orderId);
            saga.setState("RESERVING");
            saga.setIdempotencyKey("order:" + orderId);
            saga.setAttempts(1);
            saga.setCreatedAt(now);
            saga.setUpdatedAt(now);
            sagas.save(saga);
        });
    }

    private void markSagaState(UUID orderId, String state, String error) {
        transaction.executeWithoutResult(status -> sagas.findByOrderId(orderId).ifPresent(saga -> {
            saga.setState(state);
            saga.setLastError(error);
            saga.setUpdatedAt(clock.instant());
        }));
    }

    private void markPaymentTranId(UUID orderId, String tranId) {
        transaction.executeWithoutResult(status -> orders.findById(orderId).ifPresent(order -> {
            order.setPaymentTranId(tranId);
            order.setUpdatedAt(clock.instant());
        }));
    }

    private void cancelOnPaymentInitFailure(UUID orderId) {
        transaction.executeWithoutResult(status -> orders.findById(orderId).ifPresent(order -> {
            if (order.getOrderStatus() == OrderStatus.PENDING) {
                Instant now = clock.instant();
                order.setOrderStatus(OrderStatus.CANCELLED);
                order.setUpdatedAt(now);

                OrderStatusHistory history = new OrderStatusHistory();
                history.setId(ids.nextId());
                history.setOrderId(orderId);
                history.setStatus(OrderStatus.CANCELLED);
                history.setAt(now);
                history.setByRole(StatusActor.SYSTEM);
                history.setNote("Payment initialization failed");
                histories.save(history);

                outbox.append(new OutboxMessage(
                        "order",
                        orderId,
                        "order.cancelled.v1",
                        Map.of(
                                "orderId", orderId,
                                "orderNumber", order.getOrderNumber(),
                                "reason", "PAYMENT_INIT_FAILED",
                                "occurredAt", now),
                        "order:" + orderId + ":cancelled"));
            }
        }));
    }
}
