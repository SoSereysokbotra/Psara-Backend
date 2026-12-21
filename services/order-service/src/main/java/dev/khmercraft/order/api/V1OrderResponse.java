package dev.khmercraft.order.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.khmercraft.common.api.MoneyResponse;
import dev.khmercraft.order.domain.Order;
import dev.khmercraft.order.domain.OrderStatus;
import dev.khmercraft.order.domain.PaymentMethod;
import dev.khmercraft.order.domain.PaymentStatus;
import dev.khmercraft.order.service.OrderView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record V1OrderResponse(
        UUID id,
        String orderNumber,
        UUID buyerId,
        String buyerName,
        String buyerPhone,
        List<V1OrderItemResponse> items,
        OrderResponse.DeliveryInfoResponse deliveryInfo,
        PaymentMethod paymentMethod,
        PaymentStatus paymentStatus,
        OrderStatus orderStatus,
        boolean hasPaymentTranId,
        MoneyResponse subtotal,
        MoneyResponse deliveryFee,
        MoneyResponse totalAmount,
        List<OrderResponse.StatusHistoryResponse> statusHistory,
        Instant createdAt,
        Instant updatedAt,
        List<V1OrderItemResponse> myItems,
        MoneyResponse myTotal,
        List<OrderStatus> availableActions) {

    public V1OrderResponse {
        items = List.copyOf(items);
        statusHistory = List.copyOf(statusHistory);
        myItems = myItems == null ? null : List.copyOf(myItems);
        availableActions = availableActions == null ? null : List.copyOf(availableActions);
    }

    public record V1OrderItemResponse(
            UUID productId,
            String productName,
            String productImage,
            UUID sellerId,
            UUID sellerUserId,
            String sellerName,
            String storeName,
            MoneyResponse price,
            int quantity,
            MoneyResponse subtotal) {

        static V1OrderItemResponse from(dev.khmercraft.order.domain.OrderItem item) {
            return new V1OrderItemResponse(
                    item.getProductId(),
                    item.getProductName(),
                    item.getProductImage(),
                    item.getStoreId(),
                    item.getSellerUserId(),
                    item.getSellerName(),
                    item.getStoreName(),
                    MoneyResponse.usd(item.getUnitPrice()),
                    item.getQuantity(),
                    MoneyResponse.usd(item.getSubtotal()));
        }
    }

    public static V1OrderResponse from(OrderView view) {
        Order order = view.order();
        return new V1OrderResponse(
                order.getId(),
                order.getOrderNumber(),
                order.getBuyerId(),
                order.getBuyerName(),
                order.getBuyerPhone(),
                view.items().stream().map(V1OrderItemResponse::from).toList(),
                OrderResponse.DeliveryInfoResponse.from(view.deliveryInfo()),
                order.getPaymentMethod(),
                order.getPaymentStatus(),
                order.getOrderStatus(),
                order.getPaymentTranId() != null && !order.getPaymentTranId().isBlank(),
                MoneyResponse.usd(order.getSubtotal()),
                MoneyResponse.usd(order.getDeliveryFee()),
                MoneyResponse.usd(order.getTotalAmount()),
                view.history().stream().map(OrderResponse.StatusHistoryResponse::from).toList(),
                order.getCreatedAt(),
                order.getUpdatedAt(),
                view.myItems() == null ? null : view.myItems().stream().map(V1OrderItemResponse::from).toList(),
                view.myTotal() == null ? null : MoneyResponse.usd(view.myTotal()),
                view.availableActions());
    }
}
