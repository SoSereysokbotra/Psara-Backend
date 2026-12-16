package dev.khmercraft.cart.repo;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CartCommands {

    private static final String ADD_OR_MERGE = """
            INSERT INTO cart_items (id, cart_id, product_id, quantity)
            VALUES (?, ?, ?, ?)
            ON CONFLICT (cart_id, product_id) DO UPDATE
            SET quantity = cart_items.quantity + EXCLUDED.quantity
            WHERE cart_items.quantity + EXCLUDED.quantity <= ?
            RETURNING id
            """;

    private final JdbcTemplate jdbc;

    public CartCommands(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void createCartIfMissing(UUID id, UUID userId, Instant now) {
        jdbc.update("""
                INSERT INTO carts (id, user_id, created_at, updated_at)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (user_id) DO NOTHING
                """, id, userId, Timestamp.from(now), Timestamp.from(now));
    }

    public void touchCart(UUID cartId, Instant now) {
        jdbc.update("UPDATE carts SET updated_at = ? WHERE id = ?", Timestamp.from(now), cartId);
    }

    public boolean addOrMerge(UUID id, UUID cartId, UUID productId, int quantity, int stock) {
        List<UUID> changed = jdbc.queryForList(ADD_OR_MERGE, UUID.class, id, cartId, productId, quantity, stock);
        return !changed.isEmpty();
    }

    public int quantity(UUID cartId, UUID productId) {
        Integer quantity = jdbc.queryForObject(
                "SELECT quantity FROM cart_items WHERE cart_id = ? AND product_id = ?", Integer.class, cartId, productId);
        return quantity == null ? 0 : quantity;
    }

    public boolean updateQuantity(UUID cartId, UUID itemId, int quantity) {
        return jdbc.update("UPDATE cart_items SET quantity = ? WHERE cart_id = ? AND id = ?",
                quantity, cartId, itemId) == 1;
    }

    public boolean deleteItem(UUID cartId, UUID itemId) {
        return jdbc.update("DELETE FROM cart_items WHERE cart_id = ? AND id = ?", cartId, itemId) == 1;
    }

    public void clear(UUID cartId) {
        jdbc.update("DELETE FROM cart_items WHERE cart_id = ?", cartId);
    }

    public List<UUID> usersWithProduct(UUID productId) {
        return jdbc.queryForList("""
                SELECT c.user_id
                FROM carts c JOIN cart_items i ON i.cart_id = c.id
                WHERE i.product_id = ?
                """, UUID.class, productId);
    }
}
