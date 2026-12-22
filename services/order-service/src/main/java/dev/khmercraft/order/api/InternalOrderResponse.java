package dev.khmercraft.order.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import dev.khmercraft.order.domain.Order;
import dev.khmercraft.order.domain.OrderChannel;
import dev.khmercraft.order.domain.RefundStatus;
import dev.khmercraft.order.service.OrderView;
import java.math.BigDecimal;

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
        BigDecimal refundedAmount) {

    public static InternalOrderResponse from(OrderView view) {
        Order order = view.order();
        return new InternalOrderResponse(
                OrderResponse.from(view),
                order.getChannel(),
                order.isVoided(),
                order.getRefundStatus(),
                order.getRefundedAmount());
    }
}
