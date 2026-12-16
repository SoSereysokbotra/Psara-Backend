package dev.khmercraft.cart.repo;

import dev.khmercraft.cart.domain.CartItem;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CartItemRepository extends JpaRepository<CartItem, UUID> {

    List<CartItem> findAllByCartIdOrderById(UUID cartId);

    Optional<CartItem> findByCartIdAndId(UUID cartId, UUID id);
}
