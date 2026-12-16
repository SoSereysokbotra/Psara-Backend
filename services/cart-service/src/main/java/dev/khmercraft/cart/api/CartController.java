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
public class CartController {

    static final String GET_DESCRIPTION =
            "The caller's current cart, priced from catalog on every read. Errors: 401 INVALID_CREDENTIALS.";
    static final String ADD_DESCRIPTION = "Adds or merges a product. Errors: 401 INVALID_CREDENTIALS, "
            + "404 PRODUCT_NOT_FOUND, 409 OUT_OF_STOCK, 409 INSUFFICIENT_STOCK, "
            + "422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.";
    static final String UPDATE_DESCRIPTION = "Sets a cart line quantity. Errors: 401 INVALID_CREDENTIALS, "
            + "404 CART_ITEM_NOT_FOUND, 404 PRODUCT_NOT_FOUND, 409 INSUFFICIENT_STOCK, "
            + "422 VALIDATION_ERROR, 503 UPSTREAM_UNAVAILABLE.";
    static final String REMOVE_DESCRIPTION =
            "Removes a cart line. Errors: 401 INVALID_CREDENTIALS, 404 CART_ITEM_NOT_FOUND.";
    static final String CLEAR_DESCRIPTION = "Clears the caller's cart. Errors: 401 INVALID_CREDENTIALS.";

    private final CartService carts;

    public CartController(CartService carts) {
        this.carts = carts;
    }

    @Operation(summary = "Get the caller's current cart", description = GET_DESCRIPTION)
    @GetMapping("/api/cart")
    public CartResponse get(@Parameter(hidden = true) CurrentUser caller) {
        return carts.get(caller.id());
    }

    @Operation(summary = "Add or merge a product in the cart", description = ADD_DESCRIPTION)
    @PostMapping("/api/cart/items")
    public CartResponse add(
            @Valid @RequestBody AddCartItemRequest request,
            @Parameter(hidden = true) CurrentUser caller) {
        return carts.add(caller.id(), request.productId(), request.normalizedQuantity());
    }

    @Operation(summary = "Set a cart line quantity", description = UPDATE_DESCRIPTION)
    @PatchMapping("/api/cart/items/{itemId}")
    public CartResponse update(
            @PathVariable UUID itemId,
            @Valid @RequestBody UpdateCartItemRequest request,
            @Parameter(hidden = true) CurrentUser caller) {
        return carts.update(caller.id(), itemId, request.quantity());
    }

    @Operation(summary = "Remove a cart line", description = REMOVE_DESCRIPTION)
    @DeleteMapping("/api/cart/items/{itemId}")
    public CartResponse remove(@PathVariable UUID itemId, @Parameter(hidden = true) CurrentUser caller) {
        return carts.remove(caller.id(), itemId);
    }

    @Operation(summary = "Clear the caller's cart", description = CLEAR_DESCRIPTION)
    @DeleteMapping("/api/cart/clear")
    public CartResponse clear(@Parameter(hidden = true) CurrentUser caller) {
        return carts.clear(caller.id());
    }
}
