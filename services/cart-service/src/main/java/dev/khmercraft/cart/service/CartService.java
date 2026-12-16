package dev.khmercraft.cart.service;

import dev.khmercraft.cart.api.CartItemResponse;
import dev.khmercraft.cart.api.CartResponse;
import dev.khmercraft.cart.domain.Cart;
import dev.khmercraft.cart.domain.CartItem;
import dev.khmercraft.cart.domain.CartTotals;
import dev.khmercraft.cart.repo.CartCommands;
import dev.khmercraft.cart.repo.CartItemRepository;
import dev.khmercraft.cart.repo.CartRepository;
import dev.khmercraft.cart.service.CatalogClient.CatalogProduct;
import dev.khmercraft.cart.service.CatalogClient.Enrichment;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class CartService {

    private final CartRepository carts;
    private final CartItemRepository items;
    private final CartCommands commands;
    private final CatalogClient catalog;
    private final CartCache cache;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readTransaction;

    public CartService(
            CartRepository carts,
            CartItemRepository items,
            CartCommands commands,
            CatalogClient catalog,
            CartCache cache,
            IdGenerator ids,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.carts = carts;
        this.items = items;
        this.commands = commands;
        this.catalog = catalog;
        this.cache = cache;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
    }

    public CartResponse get(UUID userId) {
        Cart cart = getOrCreateCart(userId);
        List<CartReference> references = references(userId, cart.getId());
        return render(cart, references, catalog.enrich(references.stream().map(CartReference::productId).toList()));
    }

    public CartResponse add(UUID userId, UUID productId, int quantity) {
        CatalogProduct product = catalog.product(productId)
                .filter(CatalogProduct::isActive)
                .orElseThrow(() -> new PlatformException(ErrorCode.PRODUCT_NOT_FOUND, "Product not found"));
        if (product.stock() <= 0) {
            throw new PlatformException(ErrorCode.OUT_OF_STOCK, "Product is out of stock");
        }
        if (quantity > product.stock()) {
            throw insufficientStock(product.stock(), quantity);
        }

        Objects.requireNonNull(transaction.execute(status -> {
            Cart cart = getOrCreateCartInTransaction(userId);
            if (!commands.addOrMerge(ids.nextId(), cart.getId(), productId, quantity, product.stock())) {
                int requested = commands.quantity(cart.getId(), productId) + quantity;
                throw insufficientStock(product.stock(), requested);
            }
            commands.touchCart(cart.getId(), clock.instant());
            return cart.getId();
        }));
        cache.invalidate(userId);
        return get(userId);
    }

    public CartResponse update(UUID userId, UUID itemId, int quantity) {
        Cart cart = findCart(userId).orElseThrow(() -> itemNotFound());
        CartItem item = items.findByCartIdAndId(cart.getId(), itemId).orElseThrow(CartService::itemNotFound);
        CatalogProduct product = catalog.product(item.getProductId())
                .orElseThrow(() -> new PlatformException(ErrorCode.PRODUCT_NOT_FOUND, "Product not found"));
        int available = product.stock();
        if (quantity > available) {
            throw insufficientStock(available, quantity);
        }

        Objects.requireNonNull(transaction.execute(status -> {
            if (!commands.updateQuantity(cart.getId(), itemId, quantity)) {
                throw itemNotFound();
            }
            commands.touchCart(cart.getId(), clock.instant());
            return cart.getId();
        }));
        cache.invalidate(userId);
        return get(userId);
    }

    public CartResponse remove(UUID userId, UUID itemId) {
        Cart cart = findCart(userId).orElseThrow(CartService::itemNotFound);
        Objects.requireNonNull(transaction.execute(status -> {
            if (!commands.deleteItem(cart.getId(), itemId)) {
                throw itemNotFound();
            }
            commands.touchCart(cart.getId(), clock.instant());
            return cart.getId();
        }));
        cache.invalidate(userId);
        return get(userId);
    }

    public CartResponse clear(UUID userId) {
        Objects.requireNonNull(transaction.execute(status -> {
            Cart cart = getOrCreateCartInTransaction(userId);
            commands.clear(cart.getId());
            commands.touchCart(cart.getId(), clock.instant());
            return cart.getId();
        }));
        cache.invalidate(userId);
        return get(userId);
    }

    public void invalidateForProduct(UUID productId) {
        commands.usersWithProduct(productId).forEach(cache::invalidate);
    }

    private Cart getOrCreateCart(UUID userId) {
        return Objects.requireNonNull(transaction.execute(status -> getOrCreateCartInTransaction(userId)));
    }

    private Cart getOrCreateCartInTransaction(UUID userId) {
        commands.createCartIfMissing(ids.nextId(), userId, clock.instant());
        return findCart(userId).orElseThrow(() -> new IllegalStateException("Cart insert did not create a cart"));
    }

    private Optional<Cart> findCart(UUID userId) {
        return carts.findByUserId(userId);
    }

    private List<CartReference> references(UUID userId, UUID cartId) {
        Optional<List<CartReference>> cached = cache.get(userId);
        if (cached.isPresent()) {
            return cached.get();
        }
        List<CartReference> loaded = Objects.requireNonNull(readTransaction.execute(status -> items
                .findAllByCartIdOrderById(cartId)
                .stream()
                .map(item -> new CartReference(item.getId(), item.getProductId(), item.getQuantity()))
                .toList()));
        cache.put(userId, loaded);
        return loaded;
    }

    private CartResponse render(Cart cart, List<CartReference> references, Enrichment enrichment) {
        Map<UUID, CatalogProduct> products = new HashMap<>();
        enrichment.products().forEach(product -> products.put(product.id(), product));
        List<CartItemResponse> rendered = new ArrayList<>();
        boolean hasUnknownLine = !enrichment.available() && !references.isEmpty();
        for (CartReference reference : references) {
            if (!enrichment.available()) {
                rendered.add(CartItemResponse.unknown(reference.id(), reference.productId(), reference.quantity()));
                continue;
            }
            CatalogProduct product = products.get(reference.productId());
            if (product == null || !product.isActive()) {
                continue;
            }
            rendered.add(CartItemResponse.active(reference.id(), reference.quantity(), product));
        }
        int itemCount = rendered.stream().mapToInt(CartItemResponse::quantity).sum();
        CartTotals totals = CartTotals.calculate(
                rendered.stream().map(CartItemResponse::subtotal).filter(Objects::nonNull).toList(),
                hasUnknownLine);
        return CartResponse.of(cart, rendered, totals, itemCount);
    }

    private static PlatformException insufficientStock(int available, int requested) {
        return new PlatformException(ErrorCode.INSUFFICIENT_STOCK, "Requested quantity exceeds available stock",
                Map.of("available", available, "requested", requested));
    }

    private static PlatformException itemNotFound() {
        return new PlatformException(ErrorCode.CART_ITEM_NOT_FOUND, "Cart item not found");
    }
}
