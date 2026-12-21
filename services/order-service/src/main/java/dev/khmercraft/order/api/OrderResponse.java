package dev.khmercraft.order.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.khmercraft.order.domain.DeliveryInfo;
import dev.khmercraft.order.domain.Order;
import dev.khmercraft.order.domain.OrderItem;
import dev.khmercraft.order.domain.OrderStatus;
import dev.khmercraft.order.domain.OrderStatusHistory;
import dev.khmercraft.order.domain.PaymentMethod;
import dev.khmercraft.order.domain.PaymentStatus;
import dev.khmercraft.order.domain.StatusActor;
import dev.khmercraft.order.service.OrderView;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrderResponse(
        UUID id,
        String orderNumber,
        UUID buyerId,
        String buyerName,
        String buyerPhone,
        List<OrderItemResponse> items,
        DeliveryInfoResponse deliveryInfo,
        PaymentMethod paymentMethod,
        PaymentStatus paymentStatus,
        OrderStatus orderStatus,
        boolean hasPaymentTranId,
        BigDecimal subtotal,
        BigDecimal deliveryFee,
        BigDecimal totalAmount,
        List<StatusHistoryResponse> statusHistory,
        Instant createdAt,
        Instant updatedAt,
        List<OrderItemResponse> myItems,
        BigDecimal myTotal,
        List<OrderStatus> availableActions) {

    public OrderResponse {
        items = List.copyOf(items);
        statusHistory = List.copyOf(statusHistory);
        myItems = myItems == null ? null : List.copyOf(myItems);
        availableActions = availableActions == null ? null : List.copyOf(availableActions);
    }

    public record OrderItemResponse(
            UUID productId,
            String productName,
            String productImage,
            UUID sellerId,
            UUID sellerUserId,
            String sellerName,
            String storeName,
            BigDecimal price,
            int quantity,
            BigDecimal subtotal) {

        static OrderItemResponse from(OrderItem item) {
            return new OrderItemResponse(
                    item.getProductId(),
                    item.getProductName(),
                    item.getProductImage(),
                    item.getStoreId(),
                    item.getSellerUserId(),
                    item.getSellerName(),
                    item.getStoreName(),
                    item.getUnitPrice(),
                    item.getQuantity(),
                    item.getSubtotal());
        }
    }

    public record DeliveryInfoResponse(
            String fullName,
            String phone,
            String province,
            String city,
            String address,
            String note) {

        static DeliveryInfoResponse from(DeliveryInfo info) {
            return new DeliveryInfoResponse(
                    info.getFullName(),
                    info.getPhone(),
                    info.getProvince(),
                    info.getCity(),
                    info.getAddress(),
                    info.getNote());
        }
    }

    public record StatusHistoryResponse(
            OrderStatus status,
            Instant at,
            StatusActor by,
            String note) {

        static StatusHistoryResponse from(OrderStatusHistory entry) {
            return new StatusHistoryResponse(entry.getStatus(), entry.getAt(), entry.getByRole(), entry.getNote());
        }
    }

    public static OrderResponse from(OrderView view) {
        Order order = view.order();
        return new OrderResponse(
                order.getId(),
                order.getOrderNumber(),
                order.getBuyerId(),
                order.getBuyerName(),
                order.getBuyerPhone(),
                view.items().stream().map(OrderItemResponse::from).toList(),
                DeliveryInfoResponse.from(view.deliveryInfo()),
                order.getPaymentMethod(),
                order.getPaymentStatus(),
                order.getOrderStatus(),
                order.getPaymentTranId() != null && !order.getPaymentTranId().isBlank(),
                order.getSubtotal(),
                order.getDeliveryFee(),
                order.getTotalAmount(),
                view.history().stream().map(StatusHistoryResponse::from).toList(),
                order.getCreatedAt(),
                order.getUpdatedAt(),
                view.myItems() == null ? null : view.myItems().stream().map(OrderItemResponse::from).toList(),
                view.myTotal(),
                view.availableActions());
    }
}
