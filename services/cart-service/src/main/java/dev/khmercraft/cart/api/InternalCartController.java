package dev.khmercraft.cart.api;

import dev.khmercraft.cart.service.CartService;
import io.swagger.v3.oas.annotations.Hidden;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@Hidden
@RestController
public class InternalCartController {

    private final CartService carts;

    public InternalCartController(CartService carts) {
        this.carts = carts;
    }

    @GetMapping("/internal/carts/{userId}")
    public CartResponse get(@PathVariable UUID userId) {
        return carts.get(userId);
    }

    @DeleteMapping("/internal/carts/{userId}")
    public ResponseEntity<Void> clear(@PathVariable UUID userId) {
        carts.clear(userId);
        return ResponseEntity.noContent().build();
    }
}
