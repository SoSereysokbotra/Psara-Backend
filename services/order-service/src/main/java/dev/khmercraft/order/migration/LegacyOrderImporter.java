package dev.khmercraft.order.migration;

import dev.khmercraft.common.domain.Money;
import dev.khmercraft.common.migration.LegacyIds;
import dev.khmercraft.order.domain.DeliveryInfo;
import dev.khmercraft.order.domain.Order;
import dev.khmercraft.order.domain.OrderChannel;
import dev.khmercraft.order.domain.OrderItem;
import dev.khmercraft.order.domain.OrderStatus;
import dev.khmercraft.order.domain.OrderStatusHistory;
import dev.khmercraft.order.domain.PaymentMethod;
import dev.khmercraft.order.domain.PaymentStatus;
import dev.khmercraft.order.domain.RefundStatus;
import dev.khmercraft.order.domain.StatusActor;
import dev.khmercraft.order.repo.DeliveryInfoRepository;
import dev.khmercraft.order.repo.OrderItemRepository;
import dev.khmercraft.order.repo.OrderRepository;
import dev.khmercraft.order.repo.OrderStatusHistoryRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Idempotent historical order ETL importer (P5-T16). */
@Service
public class LegacyOrderImporter {

    private static final int ORDER_KIND = 8;

    private final OrderRepository orders;
    private final OrderItemRepository items;
    private final DeliveryInfoRepository deliveryInfos;
    private final OrderStatusHistoryRepository histories;
    private final TransactionTemplate transaction;

    public LegacyOrderImporter(
            OrderRepository orders,
            OrderItemRepository items,
            DeliveryInfoRepository deliveryInfos,
            OrderStatusHistoryRepository histories,
            PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.items = items;
        this.deliveryInfos = deliveryInfos;
        this.histories = histories;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public record LegacyItem(
            String productObjectId,
            String productName,
            String productImage,
            String storeObjectId,
            String sellerUserObjectId,
            String sellerName,
            String storeName,
            BigDecimal unitPrice,
            int quantity) {
    }

    public record LegacyDelivery(
            String fullName,
            String phone,
            String province,
            String city,
            String address,
            String note) {
    }

    public record LegacyOrderRecord(
            String legacyId,
            String orderNumber,
            String buyerObjectId,
            String buyerName,
            String buyerPhone,
            PaymentMethod paymentMethod,
            PaymentStatus paymentStatus,
            OrderStatus orderStatus,
            BigDecimal subtotal,
            BigDecimal deliveryFee,
            BigDecimal totalAmount,
            OrderChannel channel,
            List<LegacyItem> items,
            LegacyDelivery deliveryInfo,
            Instant createdAt,
            Instant updatedAt) {
    }

    public UUID importOrder(LegacyOrderRecord record) {
        Objects.requireNonNull(record, "record must not be null");
        return Objects.requireNonNull(transaction.execute(tx -> importInTransaction(record)));
    }

    private UUID importInTransaction(LegacyOrderRecord record) {
        UUID orderId = LegacyIds.toUuid(record.legacyId(), ORDER_KIND);
        if (orders.existsById(orderId)) {
            return orderId;
        }

        Order order = new Order();
        order.setId(orderId);
        order.setLegacyId(record.legacyId());
        order.setOrderNumber(record.orderNumber());
        order.setBuyerId(LegacyIds.toUuid(record.buyerObjectId(), LegacyIds.USER));
        order.setBuyerName(record.buyerName());
        order.setBuyerPhone(record.buyerPhone());
        order.setPaymentMethod(record.paymentMethod());
        order.setPaymentStatus(record.paymentStatus());
        order.setOrderStatus(record.orderStatus());
        order.setSubtotal(new Money(record.subtotal()).amount());
        order.setDeliveryFee(new Money(record.deliveryFee()).amount());
        order.setDiscountAmount(BigDecimal.ZERO.setScale(2));
        order.setTaxAmount(BigDecimal.ZERO.setScale(2));
        order.setTotalAmount(new Money(record.totalAmount()).amount());
        order.setChannel(record.channel() != null ? record.channel() : OrderChannel.MARKETPLACE);
        order.setVoided(false);
        order.setRefundStatus(RefundStatus.NONE);
        order.setRefundedAmount(BigDecimal.ZERO.setScale(2));
        order.setCreatedAt(record.createdAt());
        order.setUpdatedAt(record.updatedAt() != null ? record.updatedAt() : record.createdAt());
        orders.save(order);

        int idx = 0;
        for (LegacyItem line : record.items()) {
            OrderItem item = new OrderItem();
            item.setId(UUID.nameUUIDFromBytes((record.legacyId() + ":item:" + idx++).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            item.setOrderId(orderId);
            item.setProductId(LegacyIds.toUuid(line.productObjectId(), LegacyIds.PRODUCT));
            item.setProductName(line.productName());
            item.setProductImage(line.productImage());
            item.setStoreId(line.storeObjectId() != null ? LegacyIds.toUuid(line.storeObjectId(), LegacyIds.STORE) : null);
            item.setSellerUserId(line.sellerUserObjectId() != null ? LegacyIds.toUuid(line.sellerUserObjectId(), LegacyIds.USER) : null);
            item.setSellerName(line.sellerName());
            item.setStoreName(line.storeName());
            Money unitPrice = new Money(line.unitPrice());
            item.setUnitPrice(unitPrice.amount());
            item.setQuantity(line.quantity());
            item.setSubtotal(unitPrice.multiply(BigDecimal.valueOf(line.quantity())).amount());
            items.save(item);
        }

        if (record.deliveryInfo() != null) {
            DeliveryInfo delivery = new DeliveryInfo();
            delivery.setOrderId(orderId);
            delivery.setFullName(record.deliveryInfo().fullName());
            delivery.setPhone(record.deliveryInfo().phone());
            delivery.setProvince(record.deliveryInfo().province());
            delivery.setCity(record.deliveryInfo().city());
            delivery.setAddress(record.deliveryInfo().address());
            delivery.setNote(record.deliveryInfo().note());
            deliveryInfos.save(delivery);
        }

        OrderStatusHistory history = new OrderStatusHistory();
        history.setId(UUID.nameUUIDFromBytes((record.legacyId() + ":history:0").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        history.setOrderId(orderId);
        history.setStatus(record.orderStatus());
        history.setAt(record.createdAt());
        history.setByRole(StatusActor.SYSTEM);
        history.setNote("Migrated from legacy");
        histories.save(history);

        return orderId;
    }
}
