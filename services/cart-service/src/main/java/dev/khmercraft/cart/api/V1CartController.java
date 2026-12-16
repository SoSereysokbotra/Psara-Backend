package dev.khmercraft.cart.api;

import dev.khmercraft.cart.service.CartService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Cart")
@RestController
@SecurityRequirement(name = "bearerAuth")
public class V1CartController {

    private final CartService carts;

    public V1CartController(CartService carts) {
        this.carts = carts;
    }

    @Operation(summary = "Get the caller's current cart", description = CartController.GET_DESCRIPTION)
    @GetMapping("/api/v1/cart")
    public V1CartResponse get(@Parameter(hidden = true) CurrentUser caller) {
        return V1CartResponse.from(carts.get(caller.id()));
    }

    @Operation(summary = "Add or merge a product in the cart", description = CartController.ADD_DESCRIPTION)
    @PostMapping("/api/v1/cart/items")
    public V1CartResponse add(
            @Valid @RequestBody AddCartItemRequest request,
            @Parameter(hidden = true) CurrentUser caller) {
        return V1CartResponse.from(carts.add(caller.id(), request.productId(), request.normalizedQuantity()));
    }

    @Operation(summary = "Set a cart line quantity", description = CartController.UPDATE_DESCRIPTION)
    @PatchMapping("/api/v1/cart/items/{itemId}")
    public V1CartResponse update(
            @PathVariable UUID itemId,
            @Valid @RequestBody UpdateCartItemRequest request,
            @Parameter(hidden = true) CurrentUser caller) {
        return V1CartResponse.from(carts.update(caller.id(), itemId, request.quantity()));
    }

    @Operation(summary = "Remove a cart line", description = CartController.REMOVE_DESCRIPTION)
    @DeleteMapping("/api/v1/cart/items/{itemId}")
    public V1CartResponse remove(@PathVariable UUID itemId, @Parameter(hidden = true) CurrentUser caller) {
        return V1CartResponse.from(carts.remove(caller.id(), itemId));
    }

    @Operation(summary = "Clear the caller's cart", description = CartController.CLEAR_DESCRIPTION)
    @DeleteMapping("/api/v1/cart/clear")
    public V1CartResponse clear(@Parameter(hidden = true) CurrentUser caller) {
        return V1CartResponse.from(carts.clear(caller.id()));
    }
}
