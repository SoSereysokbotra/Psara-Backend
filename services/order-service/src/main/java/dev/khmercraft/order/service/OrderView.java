package dev.khmercraft.order.service;

import dev.khmercraft.order.domain.DeliveryInfo;
import dev.khmercraft.order.domain.Order;
import dev.khmercraft.order.domain.OrderItem;
import dev.khmercraft.order.domain.OrderStatus;
import dev.khmercraft.order.domain.OrderStatusHistory;
import java.math.BigDecimal;
import java.util.List;

/** Service-layer aggregate view mapped to legacy or v1 API responses by controllers. */
public record OrderView(
        Order order,
        List<OrderItem> items,
        DeliveryInfo deliveryInfo,
        List<OrderStatusHistory> history,
        List<OrderItem> myItems,
        BigDecimal myTotal,
        List<OrderStatus> availableActions) {

    public OrderView {
        items = List.copyOf(items);
        history = List.copyOf(history);
        myItems = myItems == null ? null : List.copyOf(myItems);
        availableActions = availableActions == null ? null : List.copyOf(availableActions);
    }

    public static OrderView of(
            Order order,
            List<OrderItem> items,
            DeliveryInfo deliveryInfo,
            List<OrderStatusHistory> history) {
        return new OrderView(order, items, deliveryInfo, history, null, null, null);
    }
}
