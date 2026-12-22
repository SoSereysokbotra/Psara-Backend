package dev.khmercraft.order.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import dev.khmercraft.order.domain.Order;
import dev.khmercraft.order.domain.OrderChannel;
import dev.khmercraft.order.domain.OrderItem;
import dev.khmercraft.order.domain.RefundStatus;
import dev.khmercraft.order.service.OrderView;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * The order as other services see it over {@code /internal/orders/{id}}: the public order view plus
 * the settlement fields payout-service needs for BR-20 and BR-22 (channel, voided, refund state).
 * Internal only, so the public contract is unchanged.
 */
public record InternalOrderResponse(
        @JsonUnwrapped OrderResponse order,
        OrderChannel channel,
        boolean voided,
        RefundStatus refundStatus,
        BigDecimal refundedAmount,
        List<Line> lines) {

    /** One order line with its stable id, for read models keyed per line (analytics {@code fact_sales}, P12). */
    public record Line(UUID lineId, UUID productId, String productName, UUID storeId, BigDecimal unitPrice, int quantity,
            BigDecimal subtotal) {

        static Line from(OrderItem item) {
            return new Line(item.getId(), item.getProductId(), item.getProductName(), item.getStoreId(),
                    item.getUnitPrice(), item.getQuantity(), item.getSubtotal());
        }
    }

    public InternalOrderResponse {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    public static InternalOrderResponse from(OrderView view) {
        Order order = view.order();
        return new InternalOrderResponse(
                OrderResponse.from(view),
                order.getChannel(),
                order.isVoided(),
                order.getRefundStatus(),
                order.getRefundedAmount(),
                view.items().stream().map(Line::from).toList());
    }
}
