package dev.khmercraft.order.api;

import dev.khmercraft.order.domain.OrderStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record TransitionOrderRequest(
        @NotNull OrderStatus status,
        @Size(max = 500) String note) {
}
