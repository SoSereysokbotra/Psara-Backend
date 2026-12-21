package dev.khmercraft.catalog.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.domain.ProductStatus;
import dev.khmercraft.catalog.domain.StockReservation;
import dev.khmercraft.catalog.domain.StockReservationStatus;
import dev.khmercraft.catalog.repo.ProductRepository;
import dev.khmercraft.catalog.repo.StockReservationRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Atomic, orderId-idempotent stock reservation and release (§20.17, BR-08, BR-11). */
@Service
public class StockReservationService {

    private static final int MAX_LINES = 100;
    private static final TypeReference<List<ReservedLine>> RESERVED_LINES_TYPE = new TypeReference<>() {
    };

    private final ProductRepository products;
    private final StockReservationRepository reservations;
    private final ObjectMapper objectMapper;

    public StockReservationService(
            ProductRepository products,
            StockReservationRepository reservations,
            ObjectMapper objectMapper) {
        this.products = products;
        this.reservations = reservations;
        this.objectMapper = objectMapper;
    }

    public record ReserveLineInput(UUID productId, int quantity) {
    }

    public record ReservedLine(
            UUID productId,
            String name,
            BigDecimal price,
            int quantity,
            BigDecimal subtotal,
            UUID sellerId,
            UUID sellerUserId,
            String sellerName,
            String storeName,
            String image) {
    }

    @Transactional
    public List<ReservedLine> reserve(UUID orderId, List<ReserveLineInput> lines) {
        if (orderId == null || lines == null || lines.isEmpty() || lines.size() > MAX_LINES) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid stock reservation request");
        }
        Map<UUID, Integer> quantitiesByProduct = new TreeMap<>();
        for (ReserveLineInput line : lines) {
            if (line == null || line.productId() == null || line.quantity() <= 0) {
                throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Each line requires productId and positive quantity");
            }
            quantitiesByProduct.merge(line.productId(), line.quantity(), Integer::sum);
        }

        Optional<StockReservation> existing = reservations.findByOrderIdForUpdate(orderId);
        if (existing.isPresent()) {
            StockReservation reservation = existing.get();
            if (reservation.getStatus() == StockReservationStatus.RELEASED) {
                throw new PlatformException(ErrorCode.ILLEGAL_TRANSITION,
                        "Stock reservation for order was already released");
            }
            return deserialize(reservation.getLinesJson());
        }

        Map<UUID, Product> lockedProducts = products.findByIdInForUpdate(quantitiesByProduct.keySet())
                .stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));

        List<ReservedLine> reserved = new ArrayList<>(quantitiesByProduct.size());
        for (Map.Entry<UUID, Integer> entry : quantitiesByProduct.entrySet()) {
            UUID productId = entry.getKey();
            int quantity = entry.getValue();
            Product product = lockedProducts.get(productId);
            if (product == null || product.getStatus() != ProductStatus.ACTIVE) {
                throw new PlatformException(ErrorCode.PRODUCT_NOT_FOUND, "Product not found: " + productId);
            }
            if (product.getStock() < quantity) {
                throw new PlatformException(
                        ErrorCode.INSUFFICIENT_STOCK,
                        "Insufficient stock for product " + product.getName(),
                        Map.of("available", product.getStock(), "requested", quantity, "productId", productId.toString()));
            }
            product.reserveStock(quantity);
            BigDecimal subtotal = new Money(product.getPrice()).multiply(BigDecimal.valueOf(quantity)).amount();
            reserved.add(new ReservedLine(
                    product.getId(),
                    product.getName(),
                    product.getPrice(),
                    quantity,
                    subtotal,
                    product.getStoreId(),
                    product.getSellerUserId(),
                    product.getSellerName(),
                    product.getStoreName(),
                    product.mainImage().orElse(null)));
        }

        reservations.save(new StockReservation(
                orderId, StockReservationStatus.RESERVED, serialize(reserved), Instant.now()));
        return reserved;
    }

    @Transactional
    public boolean release(UUID orderId) {
        if (orderId == null) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "orderId is required");
        }
        Optional<StockReservation> existing = reservations.findByOrderIdForUpdate(orderId);
        if (existing.isEmpty()) {
            return false;
        }
        StockReservation reservation = existing.get();
        if (reservation.getStatus() == StockReservationStatus.RELEASED) {
            return true;
        }

        List<ReservedLine> reserved = deserialize(reservation.getLinesJson());
        Map<UUID, Integer> quantitiesByProduct = new TreeMap<>();
        for (ReservedLine line : reserved) {
            quantitiesByProduct.merge(line.productId(), line.quantity(), Integer::sum);
        }
        Map<UUID, Product> lockedProducts = products.findByIdInForUpdate(quantitiesByProduct.keySet())
                .stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        for (Map.Entry<UUID, Integer> entry : quantitiesByProduct.entrySet()) {
            Product product = lockedProducts.get(entry.getKey());
            if (product != null) {
                product.releaseStock(entry.getValue());
            }
        }

        reservation.markReleased(Instant.now());
        return true;
    }

    private String serialize(List<ReservedLine> lines) {
        try {
            return objectMapper.writeValueAsString(lines);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to serialize stock reservation", exception);
        }
    }

    private List<ReservedLine> deserialize(String json) {
        try {
            return objectMapper.readValue(json, RESERVED_LINES_TYPE);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to deserialize stock reservation", exception);
        }
    }
}
