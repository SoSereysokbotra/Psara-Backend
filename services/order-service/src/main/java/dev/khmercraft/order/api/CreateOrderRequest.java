package dev.khmercraft.order.api;

import dev.khmercraft.order.domain.OrderChannel;
import dev.khmercraft.order.domain.PaymentMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record CreateOrderRequest(
        @Size(min = 1, max = 50) List<@Valid OrderItemInput> items,
        @Valid @NotNull DeliveryInfoInput deliveryInfo,
        @NotNull PaymentMethod paymentMethod,
        OrderChannel channel) {

    public CreateOrderRequest {
        items = items == null ? null : List.copyOf(items);
    }

    public record OrderItemInput(
            @NotNull UUID productId,
            @Min(1) @Max(999) int quantity) {
    }

    public record DeliveryInfoInput(
            @NotBlank @Size(min = 2, max = 120) String fullName,
            @NotBlank @Size(min = 6, max = 30) String phone,
            @NotBlank @Size(min = 2, max = 80) String province,
            @NotBlank @Size(min = 2, max = 80) String city,
            @NotBlank @Size(min = 4, max = 300) String address,
            @Size(max = 500) String note) {
    }
}
