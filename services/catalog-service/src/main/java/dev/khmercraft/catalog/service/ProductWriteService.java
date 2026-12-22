package dev.khmercraft.catalog.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.catalog.client.MediaClient;
import dev.khmercraft.catalog.client.OrderClient;
import dev.khmercraft.catalog.client.StoreClient;
import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.domain.ProductImage;
import dev.khmercraft.catalog.domain.ProductStatus;
import dev.khmercraft.catalog.domain.ProductVariant;
import dev.khmercraft.catalog.repo.ProductRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.security.CurrentUser;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Seller and admin product mutations (§20.2): server-derived seller fields (BR-43),
 * slug uniqueness with auto-suffixing (BR-45), fail-closed archive check (BR-57),
 * optimistic stock locking, and transactional outbox events.
 */
@Service
public class ProductWriteService {

    private static final BigDecimal MAX_PRICE = new BigDecimal("1000000");
    private static final int MAX_STOCK = 1_000_000;
    private static final int MAX_IMAGES = 10;
    private static final int MAX_VARIANTS = 12;
    private static final int MAX_DESCRIPTION = 4000;
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");

    private final ProductRepository products;
    private final StoreClient stores;
    private final MediaClient media;
    private final OrderClient orders;
    private final Outbox outbox;
    private final IdGenerator ids;

    public ProductWriteService(
            ProductRepository products,
            StoreClient stores,
            MediaClient media,
            OrderClient orders,
            Outbox outbox,
            IdGenerator ids) {
        this.products = products;
        this.stores = stores;
        this.media = media;
        this.orders = orders;
        this.outbox = outbox;
        this.ids = ids;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record VariantInput(String label, String image) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreateCommand(
            String name,
            String slug,
            String description,
            BigDecimal price,
            BigDecimal compareAtPrice,
            String category,
            String subcategory,
            UUID storeCategoryId,
            UUID storeSubcategoryId,
            String location,
            String image,
            List<String> images,
            List<VariantInput> variants,
            Integer stock,
            UUID warehouseId,
            UUID storeId,
            String status) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UpdateCommand(
            String name,
            String slug,
            String description,
            BigDecimal price,
            BigDecimal compareAtPrice,
            String category,
            String subcategory,
            UUID storeCategoryId,
            UUID storeSubcategoryId,
            String location,
            String image,
            List<String> images,
            List<VariantInput> variants,
            Integer stock,
            UUID warehouseId,
            String status) {
    }

    @Transactional(readOnly = true)
    public Page<Product> mine(CurrentUser user, int page, int limit, String status, String search) {
        requireSellerOrAdmin(user);
        if (page < 1 || limit < 1 || limit > 100) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid pagination",
                    Map.of("pagination", "page >= 1 and 1 <= limit <= 100"));
        }
        Specification<Product> filter = Specification.where(null);
        if (!user.hasRole("ADMIN")) {
            filter = filter.and((root, criteria, builder) -> builder.equal(root.get("sellerUserId"), user.id()));
        }
        if (status != null && !status.isBlank()) {
            ProductStatus parsed = parseStatus(status, "status");
            filter = filter.and((root, criteria, builder) -> builder.equal(root.get("status"), parsed));
        }
        if (search != null && !search.isBlank()) {
            String pattern = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
            filter = filter.and((root, criteria, builder) -> builder.like(builder.lower(root.get("name")), pattern));
        }
        return products.findAll(filter, PageRequest.of(page - 1, limit, Sort.by(Sort.Direction.DESC, "createdAt")));
    }

    @Transactional
    public Product create(CurrentUser user, CreateCommand cmd) {
        requireSellerOrAdmin(user);
        Map<String, String> errors = new LinkedHashMap<>();
        String name = trimToNull(cmd.name());
        if (name == null || name.length() < 2 || name.length() > 200) {
            errors.put("name", "must be 2-200 characters");
        }
        if (cmd.price() == null || cmd.price().compareTo(BigDecimal.ZERO) <= 0 || cmd.price().compareTo(MAX_PRICE) > 0) {
            errors.put("price", "must be > 0 and <= 1000000");
        }
        if (cmd.compareAtPrice() != null
                && (cmd.compareAtPrice().compareTo(BigDecimal.ZERO) <= 0 || cmd.compareAtPrice().compareTo(MAX_PRICE) > 0)) {
            errors.put("compareAtPrice", "must be > 0 and <= 1000000");
        }
        String category = trimToNull(cmd.category());
        if (category == null || category.length() > 120) {
            errors.put("category", "is required and <= 120 characters");
        }
        String description = cmd.description() == null ? "" : cmd.description().trim();
        if (description.length() > MAX_DESCRIPTION) {
            errors.put("description", "must be <= 4000 characters");
        }
        int stock = cmd.stock() == null ? 0 : cmd.stock();
        if (stock < 0 || stock > MAX_STOCK) {
            errors.put("stock", "must be between 0 and 1000000");
        }
        if (cmd.images() != null && cmd.images().size() > MAX_IMAGES) {
            errors.put("images", "must have at most 10 items");
        }
        if (cmd.variants() != null && cmd.variants().size() > MAX_VARIANTS) {
            errors.put("variants", "must have at most 12 items");
        }
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid product payload", errors);
        }

        ProductStatus status = cmd.status() == null ? ProductStatus.ACTIVE : parseStatus(cmd.status(), "status");
        StoreClient.StoreSummary store = resolveStore(user, cmd.storeId());
        String slug = resolveCreateSlug(cmd.slug(), name);

        List<MediaClient.ResolvedMedia> resolvedGallery = resolveGallery(cmd.image(), cmd.images());
        String primaryUrl = resolvedGallery.isEmpty() ? null : resolvedGallery.getFirst().url();
        String primaryThumb = resolvedGallery.isEmpty() ? null : resolvedGallery.getFirst().thumbnailUrl();

        UUID productId = ids.nextId();
        Product product = new Product(
                productId,
                store.id(),
                store.ownerId(),
                store.name(),
                store.name(),
                name,
                slug,
                description,
                cmd.price(),
                cmd.compareAtPrice(),
                category,
                trimToNull(cmd.subcategory()),
                trimToNull(cmd.location()),
                primaryUrl,
                primaryThumb,
                status,
                stock,
                0);
        product.updateDetails(
                name,
                slug,
                description,
                cmd.price(),
                cmd.compareAtPrice(),
                category,
                trimToNull(cmd.subcategory()),
                cmd.storeCategoryId(),
                cmd.storeSubcategoryId(),
                trimToNull(cmd.location()),
                cmd.warehouseId(),
                status);
        product.replaceImages(buildImages(product, resolvedGallery), primaryUrl, primaryThumb);
        product.replaceVariants(buildVariants(product, cmd.variants()));

        Product saved = products.save(product);
        outbox.append(new OutboxMessage(
                "product", saved.getId(), "product.created.v1",
                CatalogEvents.ProductEventData.from(saved),
                "product-create-" + saved.getId()));
        return saved;
    }

    @Transactional
    public Product update(CurrentUser user, UUID productId, UpdateCommand cmd) {
        requireSellerOrAdmin(user);
        Product product = loadOwned(user, productId);

        Map<String, String> errors = new LinkedHashMap<>();
        String name = cmd.name() == null ? product.getName() : trimToNull(cmd.name());
        if (name == null || name.length() < 2 || name.length() > 200) {
            errors.put("name", "must be 2-200 characters");
        }
        BigDecimal price = cmd.price() == null ? product.getPrice() : cmd.price();
        if (price.compareTo(BigDecimal.ZERO) <= 0 || price.compareTo(MAX_PRICE) > 0) {
            errors.put("price", "must be > 0 and <= 1000000");
        }
        BigDecimal compareAt = cmd.compareAtPrice() == null ? product.getCompareAtPrice() : cmd.compareAtPrice();
        if (compareAt != null && (compareAt.compareTo(BigDecimal.ZERO) <= 0 || compareAt.compareTo(MAX_PRICE) > 0)) {
            errors.put("compareAtPrice", "must be > 0 and <= 1000000");
        }
        String category = cmd.category() == null ? product.getCategory() : trimToNull(cmd.category());
        if (category == null || category.length() > 120) {
            errors.put("category", "is required and <= 120 characters");
        }
        String description = cmd.description() == null ? product.getDescription() : cmd.description().trim();
        if (description.length() > MAX_DESCRIPTION) {
            errors.put("description", "must be <= 4000 characters");
        }
        if (cmd.stock() != null && (cmd.stock() < 0 || cmd.stock() > MAX_STOCK)) {
            errors.put("stock", "must be between 0 and 1000000");
        }
        if (cmd.images() != null && cmd.images().size() > MAX_IMAGES) {
            errors.put("images", "must have at most 10 items");
        }
        if (cmd.variants() != null && cmd.variants().size() > MAX_VARIANTS) {
            errors.put("variants", "must have at most 12 items");
        }
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid product payload", errors);
        }

        String slug = resolveUpdateSlug(product, cmd.slug(), cmd.name());
        ProductStatus status = cmd.status() == null ? product.getStatus() : parseStatus(cmd.status(), "status");
        String subcategory = cmd.subcategory() == null ? product.getSubcategory() : trimToNull(cmd.subcategory());
        String location = cmd.location() == null ? product.getLocation() : trimToNull(cmd.location());
        UUID storeCat = cmd.storeCategoryId() == null ? product.getStoreCategoryId() : cmd.storeCategoryId();
        UUID storeSubcat = cmd.storeSubcategoryId() == null ? product.getStoreSubcategoryId() : cmd.storeSubcategoryId();
        UUID warehouse = cmd.warehouseId() == null ? product.getWarehouseId() : cmd.warehouseId();

        product.updateDetails(name, slug, description, price, compareAt, category, subcategory,
                storeCat, storeSubcat, location, warehouse, status);

        if (cmd.image() != null || cmd.images() != null) {
            List<MediaClient.ResolvedMedia> gallery = resolveGallery(cmd.image(), cmd.images());
            String primaryUrl = gallery.isEmpty() ? null : gallery.getFirst().url();
            String primaryThumb = gallery.isEmpty() ? null : gallery.getFirst().thumbnailUrl();
            product.replaceImages(buildImages(product, gallery), primaryUrl, primaryThumb);
        }
        if (cmd.variants() != null) {
            product.replaceVariants(buildVariants(product, cmd.variants()));
        }
        int previousStock = product.getStock();
        if (cmd.stock() != null) {
            product.setStock(cmd.stock());
        }

        Product saved = saveHandlingConflict(product);
        saved.getImages().size();
        saved.getVariants().size();
        String eventType = status == ProductStatus.ARCHIVED ? "product.archived.v1" : "product.updated.v1";
        outbox.append(new OutboxMessage(
                "product", saved.getId(), eventType,
                CatalogEvents.ProductEventData.from(saved),
                "product-update-" + saved.getId() + "-" + ids.nextId()));
        if (cmd.stock() != null && cmd.stock() != previousStock) {
            emitStockEvent(saved, previousStock, cmd.stock());
        }
        return saved;
    }

    @Transactional
    public void archive(CurrentUser user, UUID productId) {
        requireSellerOrAdmin(user);
        Product product = loadOwned(user, productId);
        if (orders.hasOpenOrders(product.getId())) {
            throw new PlatformException(ErrorCode.PRODUCT_IN_OPEN_ORDERS,
                    "Product cannot be archived while it appears in open orders");
        }
        product.setStatus(ProductStatus.ARCHIVED);
        Product saved = saveHandlingConflict(product);
        outbox.append(new OutboxMessage(
                "product", saved.getId(), "product.archived.v1",
                CatalogEvents.ProductEventData.from(saved),
                "product-archive-" + saved.getId() + "-" + ids.nextId()));
    }

    @Transactional
    public Product updateStock(CurrentUser user, UUID productId, Integer stock) {
        requireSellerOrAdmin(user);
        if (stock == null || stock < 0 || stock > MAX_STOCK) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid stock",
                    Map.of("stock", "must be between 0 and 1000000"));
        }
        Product product = loadOwned(user, productId);
        int previous = product.getStock();
        product.setStock(stock);
        Product saved = saveHandlingConflict(product);
        saved.getImages().size();
        saved.getVariants().size();
        if (stock != previous) {
            emitStockEvent(saved, previous, stock);
        }
        return saved;
    }

    private void emitStockEvent(Product product, int previousStock, int newStock) {
        int delta = Math.abs(newStock - previousStock);
        String type = newStock < previousStock ? "stock.decremented.v1" : "stock.restored.v1";
        outbox.append(new OutboxMessage(
                "product",
                product.getId(),
                type,
                new CatalogEvents.StockChangedEventData(product.getId(), product.getStoreId(), previousStock, newStock, delta),
                "stock-change-" + product.getId() + "-" + ids.nextId()));
    }

    private Product saveHandlingConflict(Product product) {
        try {
            return products.saveAndFlush(product);
        } catch (OptimisticLockingFailureException conflict) {
            throw new PlatformException(ErrorCode.INSUFFICIENT_STOCK,
                    "Product was modified concurrently; please retry");
        }
    }

    private Product loadOwned(CurrentUser user, UUID productId) {
        Product product = products.findById(productId)
                .orElseThrow(() -> new PlatformException(ErrorCode.PRODUCT_NOT_FOUND, "Product not found"));
        if (!user.hasRole("ADMIN") && !product.getSellerUserId().equals(user.id())) {
            throw new PlatformException(ErrorCode.PRODUCT_NOT_FOUND, "Product not found");
        }
        return product;
    }

    private StoreClient.StoreSummary resolveStore(CurrentUser user, UUID requestedStoreId) {
        if (requestedStoreId != null) {
            StoreClient.StoreSummary store = stores.getStore(requestedStoreId);
            if (!user.hasRole("ADMIN") && !store.ownerId().equals(user.id())) {
                throw new PlatformException(ErrorCode.STORE_NOT_FOUND, "Store not found");
            }
            return store;
        }
        List<StoreClient.StoreSummary> owned = stores.getStoresByOwner(user.id());
        if (owned.isEmpty()) {
            throw new PlatformException(ErrorCode.STORE_NOT_FOUND, "Seller does not have a store");
        }
        return owned.getFirst();
    }

    private String resolveCreateSlug(String explicitSlug, String name) {
        if (explicitSlug != null && !explicitSlug.isBlank()) {
            String normalized = slugify(explicitSlug);
            if (products.existsBySlug(normalized)) {
                throw new PlatformException(ErrorCode.SLUG_TAKEN, "Product slug is already taken");
            }
            return normalized;
        }
        return uniqueSlug(slugify(name), null);
    }

    private String resolveUpdateSlug(Product existing, String explicitSlug, String newName) {
        if (explicitSlug != null && !explicitSlug.isBlank()) {
            String normalized = slugify(explicitSlug);
            if (products.existsBySlugAndIdNot(normalized, existing.getId())) {
                throw new PlatformException(ErrorCode.SLUG_TAKEN, "Product slug is already taken");
            }
            return normalized;
        }
        if (newName != null && !newName.trim().equals(existing.getName())) {
            return uniqueSlug(slugify(newName), existing.getId());
        }
        return existing.getSlug();
    }

    private String uniqueSlug(String base, UUID excludeId) {
        String candidate = base;
        int suffix = 2;
        while (excludeId == null ? products.existsBySlug(candidate) : products.existsBySlugAndIdNot(candidate, excludeId)) {
            candidate = base + "-" + suffix;
            suffix++;
        }
        return candidate;
    }

    private List<MediaClient.ResolvedMedia> resolveGallery(String image, List<String> images) {
        List<String> raw = new ArrayList<>();
        if (image != null && !image.isBlank()) {
            raw.add(image);
        }
        if (images != null) {
            for (String entry : images) {
                if (entry != null && !entry.isBlank() && !raw.contains(entry)) {
                    raw.add(entry);
                }
            }
        }
        if (raw.size() > MAX_IMAGES) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Too many images",
                    Map.of("images", "must have at most 10 items"));
        }
        List<MediaClient.ResolvedMedia> resolved = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            resolved.add(media.resolve(raw.get(i), "images[" + i + "]"));
        }
        return resolved;
    }

    private List<ProductImage> buildImages(Product product, List<MediaClient.ResolvedMedia> gallery) {
        List<ProductImage> list = new ArrayList<>(gallery.size());
        for (int i = 0; i < gallery.size(); i++) {
            MediaClient.ResolvedMedia item = gallery.get(i);
            list.add(new ProductImage(ids.nextId(), product, item.url(), item.thumbnailUrl(), i));
        }
        return list;
    }

    private List<ProductVariant> buildVariants(Product product, List<VariantInput> inputs) {
        if (inputs == null || inputs.isEmpty()) {
            return List.of();
        }
        List<ProductVariant> list = new ArrayList<>(inputs.size());
        for (int i = 0; i < inputs.size(); i++) {
            VariantInput input = inputs.get(i);
            String label = input.label() == null ? null : input.label().trim();
            if (label == null || label.isEmpty() || label.length() > 60) {
                throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid variant label",
                        Map.of("variants[" + i + "].label", "must be 1-60 characters"));
            }
            MediaClient.ResolvedMedia resolved = media.resolve(input.image(), "variants[" + i + "].image");
            list.add(new ProductVariant(ids.nextId(), product, label, resolved.url(), i));
        }
        return list;
    }

    private static void requireSellerOrAdmin(CurrentUser user) {
        if (!user.hasRole("SELLER") && !user.hasRole("ADMIN")) {
            throw new PlatformException(ErrorCode.FORBIDDEN, "Seller or admin role required");
        }
    }

    private static ProductStatus parseStatus(String raw, String field) {
        try {
            return ProductStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid product status",
                    Map.of(field, "must be ACTIVE, DRAFT or ARCHIVED"));
        }
    }

    private static String slugify(String raw) {
        String ascii = Normalizer.normalize(raw.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        String slug = NON_ALNUM.matcher(ascii).replaceAll("-").replaceAll("^-+|-+$", "");
        return slug.isEmpty() ? "product" : slug;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
