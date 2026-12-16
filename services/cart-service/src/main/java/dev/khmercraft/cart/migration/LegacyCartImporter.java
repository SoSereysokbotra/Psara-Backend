package dev.khmercraft.cart.migration;

import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.common.migration.LegacyIds;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bson.Document;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Rehearsal importer for legacy carts; it stores only user, product and quantity references. */
final class LegacyCartImporter {

    private final JdbcTemplate jdbc;
    private final IdGenerator ids;
    private final TransactionTemplate transaction;

    LegacyCartImporter(JdbcTemplate jdbc, IdGenerator ids, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    int importCart(Document source) {
        return transaction.execute(status -> importCartInTransaction(source));
    }

    private int importCartInTransaction(Document source) {
        UUID userId = LegacyIds.toUuid(requiredObjectId(source, "userId"), LegacyIds.USER);
        OffsetDateTime createdAt = requiredTime(source, "createdAt");
        OffsetDateTime updatedAt = source.get("updatedAt") instanceof Date
                ? time(source, "updatedAt")
                : createdAt;
        Map<UUID, Integer> quantities = new LinkedHashMap<>();
        for (Document item : source.getList("items", Document.class, List.of())) {
            UUID productId = LegacyIds.toUuid(requiredObjectId(item, "productId"), LegacyIds.PRODUCT);
            int quantity = requiredQuantity(item);
            try {
                quantities.merge(productId, quantity, Math::addExact);
            } catch (ArithmeticException overflow) {
                throw new IllegalArgumentException("quantity exceeds the supported range", overflow);
            }
        }

        int changed = jdbc.update("""
                INSERT INTO carts AS c (id, user_id, created_at, updated_at)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE SET updated_at = EXCLUDED.updated_at
                WHERE c.updated_at IS DISTINCT FROM EXCLUDED.updated_at
                """, ids.nextId(), userId, createdAt, updatedAt);
        UUID cartId = jdbc.queryForObject("SELECT id FROM carts WHERE user_id = ?", UUID.class, userId);

        List<UUID> existingProducts = jdbc.queryForList(
                "SELECT product_id FROM cart_items WHERE cart_id = ?", UUID.class, cartId);
        for (UUID existing : existingProducts) {
            if (!quantities.containsKey(existing)) {
                changed += jdbc.update("DELETE FROM cart_items WHERE cart_id = ? AND product_id = ?", cartId, existing);
            }
        }
        for (Map.Entry<UUID, Integer> line : quantities.entrySet()) {
            changed += jdbc.update("""
                    INSERT INTO cart_items AS ci (id, cart_id, product_id, quantity)
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT (cart_id, product_id) DO UPDATE SET quantity = EXCLUDED.quantity
                    WHERE ci.quantity IS DISTINCT FROM EXCLUDED.quantity
                    """, ids.nextId(), cartId, line.getKey(), line.getValue());
        }
        return changed;
    }

    private static String requiredObjectId(Document source, String field) {
        Object value = source.get(field);
        if (value == null) {
            throw new IllegalArgumentException(field + " is missing");
        }
        return value.toString();
    }

    private static int requiredQuantity(Document item) {
        Object value = item.get("quantity");
        if (!(value instanceof Number number) || number.intValue() < 1
                || number.doubleValue() != number.intValue()) {
            throw new IllegalArgumentException("quantity must be a positive integer");
        }
        return number.intValue();
    }

    private static OffsetDateTime requiredTime(Document source, String field) {
        if (!(source.get(field) instanceof Date)) {
            throw new IllegalArgumentException(field + " is missing");
        }
        return time(source, field);
    }

    private static OffsetDateTime time(Document source, String field) {
        return ((Date) source.get(field)).toInstant().atOffset(ZoneOffset.UTC);
    }
}
