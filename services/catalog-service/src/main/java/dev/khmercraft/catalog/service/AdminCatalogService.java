package dev.khmercraft.catalog.service;

import dev.khmercraft.catalog.domain.Category;
import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.domain.ProductStatus;
import dev.khmercraft.catalog.repo.CategoryRepository;
import dev.khmercraft.catalog.repo.ProductRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.audit.AdminAction;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.security.web.RequestOrigins;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admin product moderation and category management (§20.16). A product status change also appends
 * {@code admin.action.performed.v1} in the same transaction for admin-service's audit log (§21.5, Q-124).
 */
@Service
public class AdminCatalogService {

    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");
    private static final String ADMIN_ACTION_PERFORMED = "admin.action.performed.v1";

    private final ProductRepository products;
    private final CategoryRepository categories;
    private final Outbox outbox;
    private final IdGenerator ids;

    public AdminCatalogService(
            ProductRepository products,
            CategoryRepository categories,
            Outbox outbox,
            IdGenerator ids) {
        this.products = products;
        this.categories = categories;
        this.outbox = outbox;
        this.ids = ids;
    }

    @Transactional(readOnly = true)
    public Page<Product> listProducts(
            CurrentUser user, int page, int limit, String status, String search, String category, UUID storeId) {
        requireAdmin(user);
        if (page < 1 || limit < 1 || limit > 100) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid pagination",
                    Map.of("pagination", "page >= 1 and 1 <= limit <= 100"));
        }
        Specification<Product> filter = Specification.where(null);
        if (status != null && !status.isBlank()) {
            ProductStatus parsed = parseStatus(status);
            filter = filter.and((root, criteria, builder) -> builder.equal(root.get("status"), parsed));
        }
        if (search != null && !search.isBlank()) {
            String pattern = "%" + search.trim().toLowerCase(Locale.ROOT) + "%";
            filter = filter.and((root, criteria, builder) -> builder.like(builder.lower(root.get("name")), pattern));
        }
        if (category != null && !category.isBlank()) {
            String cat = category.trim();
            filter = filter.and((root, criteria, builder) -> builder.equal(root.get("category"), cat));
        }
        if (storeId != null) {
            filter = filter.and((root, criteria, builder) -> builder.equal(root.get("storeId"), storeId));
        }
        return products.findAll(filter, PageRequest.of(page - 1, limit, Sort.by(Sort.Direction.DESC, "createdAt")));
    }

    @Transactional
    public Product updateProductStatus(CurrentUser user, UUID productId, String rawStatus) {
        return changeStatus(user, productId, rawStatus, "PRODUCT_STATUS_SET");
    }

    @Transactional
    public Product unpublishProduct(CurrentUser user, UUID productId) {
        return changeStatus(user, productId, ProductStatus.DRAFT.name(), "PRODUCT_UNPUBLISHED");
    }

    private Product changeStatus(CurrentUser user, UUID productId, String rawStatus, String auditAction) {
        requireAdmin(user);
        ProductStatus status = parseStatus(rawStatus);
        Product product = products.findById(productId)
                .orElseThrow(() -> new PlatformException(ErrorCode.PRODUCT_NOT_FOUND, "Product not found"));
        ProductStatus before = product.getStatus();
        product.setStatus(status);
        Product saved = products.save(product);
        saved.getImages().size();
        saved.getVariants().size();
        String eventType = status == ProductStatus.ARCHIVED ? "product.archived.v1" : "product.updated.v1";
        outbox.append(new OutboxMessage(
                "product", saved.getId(), eventType,
                CatalogEvents.ProductEventData.from(saved),
                "admin-product-status-" + saved.getId() + "-" + ids.nextId()));
        outbox.append(OutboxMessage.of("admin-action", user.id(), ADMIN_ACTION_PERFORMED, AdminAction.of(
                user.id(), auditAction, "product", saved.getId(),
                Map.of("status", before.name()), Map.of("status", status.name()), null, RequestOrigins.current())));
        return saved;
    }

    @Transactional(readOnly = true)
    public List<Category> listCategories(CurrentUser user) {
        requireAdmin(user);
        return categories.findAllByOrderBySortOrderAscNameAsc();
    }

    @Transactional
    public Category createCategory(
            CurrentUser user, String rawName, String rawSlug, UUID parentId, Integer sortOrder, Boolean visible) {
        requireAdmin(user);
        String name = rawName == null ? null : rawName.trim();
        if (name == null || name.length() < 2 || name.length() > 120) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid category name",
                    Map.of("name", "must be 2-120 characters"));
        }
        if (parentId != null && categories.findById(parentId).isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Parent category not found",
                    Map.of("parentId", "does not exist"));
        }
        String slug = (rawSlug != null && !rawSlug.isBlank()) ? slugify(rawSlug) : slugify(name);
        if (categories.existsBySlug(slug)) {
            throw new PlatformException(ErrorCode.SLUG_TAKEN, "Category slug is already taken");
        }
        Category category = new Category(
                ids.nextId(),
                parentId,
                slug,
                name,
                sortOrder == null ? 0 : sortOrder,
                visible == null || visible);
        return categories.save(category);
    }

    @Transactional
    public Category updateCategory(
            CurrentUser user, UUID categoryId, String rawName, String rawSlug, Integer sortOrder, Boolean visible) {
        requireAdmin(user);
        Category category = categories.findById(categoryId)
                .orElseThrow(() -> new PlatformException(ErrorCode.VALIDATION_ERROR, "Category not found",
                        Map.of("id", "does not exist")));
        if (rawSlug != null && !rawSlug.isBlank() && !rawSlug.trim().equals(category.getSlug())) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Category slug is immutable",
                    Map.of("slug", "cannot be changed"));
        }
        String name = rawName == null ? category.getName() : rawName.trim();
        if (name.length() < 2 || name.length() > 120) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid category name",
                    Map.of("name", "must be 2-120 characters"));
        }
        int order = sortOrder == null ? category.getSortOrder() : sortOrder;
        boolean vis = visible == null ? category.isVisible() : visible;
        category.update(name, order, vis);
        return categories.save(category);
    }

    @Transactional
    public void deactivateCategory(CurrentUser user, UUID categoryId) {
        requireAdmin(user);
        Category category = categories.findById(categoryId)
                .orElseThrow(() -> new PlatformException(ErrorCode.VALIDATION_ERROR, "Category not found",
                        Map.of("id", "does not exist")));
        category.deactivate();
        categories.save(category);
        List<Category> children = categories.findByParentId(categoryId);
        for (Category child : children) {
            child.deactivate();
        }
        categories.saveAll(children);
    }

    private static void requireAdmin(CurrentUser user) {
        if (!user.hasRole("ADMIN")) {
            throw new PlatformException(ErrorCode.FORBIDDEN, "Admin role required");
        }
    }

    private static ProductStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Status is required",
                    Map.of("status", "must be ACTIVE, DRAFT or ARCHIVED"));
        }
        try {
            return ProductStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid product status",
                    Map.of("status", "must be ACTIVE, DRAFT or ARCHIVED"));
        }
    }

    private static String slugify(String raw) {
        String ascii = Normalizer.normalize(raw.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        String slug = NON_ALNUM.matcher(ascii).replaceAll("-").replaceAll("^-+|-+$", "");
        return slug.isEmpty() ? "category" : slug;
    }
}
