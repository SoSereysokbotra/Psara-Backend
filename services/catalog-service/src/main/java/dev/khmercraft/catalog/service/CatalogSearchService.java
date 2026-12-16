package dev.khmercraft.catalog.service;

import dev.khmercraft.catalog.domain.CatalogNames;
import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.domain.ProductCollection;
import dev.khmercraft.catalog.domain.ProductSort;
import dev.khmercraft.catalog.domain.ProductStatus;
import dev.khmercraft.catalog.repo.ProductRepository;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import jakarta.persistence.criteria.Expression;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Public product reads: list, search, filter, sort and detail (BR-38 to BR-44). */
@Service
public class CatalogSearchService {

    private static final int RELATED_LIMIT = 8;
    private static final List<String> SEARCHED_FIELDS = List.of("name", "description", "category", "sellerName");

    private final ProductRepository products;

    public CatalogSearchService(ProductRepository products) {
        this.products = products;
    }

    @Transactional(readOnly = true)
    public Page<Product> list(ProductQuery query) {
        Specification<Product> filter = hasStatus(query.status());
        if (query.search() != null) {
            filter = filter.and(contains(query.search()));
        }
        // As in the legacy API, a collection made of categories replaces the category filter.
        if (query.collection() != null && !query.collection().categories().isEmpty()) {
            List<String> categories = query.collection().categories();
            filter = filter.and((root, criteria, builder) -> root.get("category").in(categories));
        } else if (query.category() != null) {
            filter = filter.and(nameOrSlug("category", query.category()));
        }
        if (query.subcategory() != null) {
            filter = filter.and(nameOrSlug("subcategory", query.subcategory()));
        }
        if (query.location() != null) {
            filter = filter.and(nameOrSlug("location", query.location()));
        }
        if (query.storeId() != null) {
            filter = filter.and((root, criteria, builder) -> builder.equal(root.get("storeId"), query.storeId()));
        }
        if (query.priceMin() != null) {
            filter = filter.and((root, criteria, builder) ->
                    builder.greaterThanOrEqualTo(root.get("price"), query.priceMin()));
        }
        if (query.priceMax() != null) {
            filter = filter.and((root, criteria, builder) ->
                    builder.lessThanOrEqualTo(root.get("price"), query.priceMax()));
        }
        return products.findAll(filter, PageRequest.of(
                query.page() - 1, query.limit(), orderFor(query.sort(), query.collection())));
    }

    /** A published product by UUID or slug (BR-44). */
    @Transactional(readOnly = true)
    public Product detail(String idOrSlug) {
        return asUuid(idOrSlug)
                .flatMap(id -> products.findByIdAndStatus(id, ProductStatus.ACTIVE))
                .or(() -> products.findBySlugAndStatus(idOrSlug, ProductStatus.ACTIVE))
                .orElseThrow(() -> new PlatformException(ErrorCode.PRODUCT_NOT_FOUND, "Product not found"));
    }

    /** Other published products of the same category, best rated first; same rule as the legacy API. */
    @Transactional(readOnly = true)
    public List<Product> related(Product product) {
        Specification<Product> filter = hasStatus(ProductStatus.ACTIVE)
                .and((root, criteria, builder) -> builder.equal(root.get("category"), product.getCategory()))
                .and((root, criteria, builder) -> builder.notEqual(root.get("id"), product.getId()));
        return products.findAll(filter, PageRequest.of(0, RELATED_LIMIT, descending("rating", "soldCount")))
                .getContent();
    }

    /** Where a product card loads its photo from: the small copy when there is one. */
    @Transactional(readOnly = true)
    public String cardImageUrl(String idOrSlug) {
        return detail(idOrSlug).cardImage()
                .orElseThrow(() -> new PlatformException(ErrorCode.IMAGE_NOT_FOUND, "Product image not found"));
    }

    private static Specification<Product> hasStatus(ProductStatus status) {
        return (root, criteria, builder) -> builder.equal(root.get("status"), status);
    }

    /** Case-insensitive substring over the four fields of BR-40; the input is never a pattern. */
    private static Specification<Product> contains(String search) {
        String pattern = "%" + escapeLike(search.toLowerCase(Locale.ROOT)) + "%";
        return (root, criteria, builder) -> builder.or(SEARCHED_FIELDS.stream()
                .map(field -> builder.like(builder.lower(root.get(field)), pattern, '\\'))
                .toArray(jakarta.persistence.criteria.Predicate[]::new));
    }

    private static Specification<Product> nameOrSlug(String field, String value) {
        String slug = CatalogNames.slugOf(value);
        return (root, criteria, builder) -> {
            Expression<String> stored = builder.lower(root.get(field));
            var byName = builder.equal(stored, value.toLowerCase(Locale.ROOT));
            if (slug.isEmpty()) {
                return byName;
            }
            Expression<String> storedSlug = builder.function("regexp_replace", String.class, stored,
                    builder.literal(CatalogNames.SEPARATOR_PATTERN), builder.literal("-"), builder.literal("g"));
            return builder.or(byName, builder.equal(storedSlug, slug));
        };
    }

    /** BR-39 and BR-42 orders, completed with the id so that equal rows keep one order across pages. */
    private static Sort orderFor(ProductSort sort, ProductCollection collection) {
        if (collection != null) {
            switch (collection) {
                case BEST_SELLERS:
                    return descending("soldCount", "rating");
                case NEW_ARRIVALS:
                    return descending("createdAt");
                case TOP_PICKS:
                    return descending("rating", "soldCount");
                default:
                    break;
            }
        }
        return switch (sort) {
            case NEWEST -> descending("createdAt");
            case PRICE_LOW -> Sort.by("price").and(Sort.by("id"));
            case PRICE_HIGH -> descending("price");
            case RATING -> descending("rating", "reviewCount");
            case POPULAR -> descending("soldCount", "rating");
        };
    }

    private static Sort descending(String... fields) {
        return Sort.by(Sort.Direction.DESC, fields).and(Sort.by("id"));
    }

    private static Optional<UUID> asUuid(String value) {
        try {
            return Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException notAnId) {
            return Optional.empty();
        }
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
