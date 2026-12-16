package dev.khmercraft.catalog.api;

import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.service.CatalogSearchService;
import dev.khmercraft.catalog.service.ProductQuery;
import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.security.CurrentUsers;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public catalog reads of spec §20.2. */
@Tag(name = "Products")
@SecurityRequirements
@RestController
public class ProductController {

    private static final CacheControl IMAGE_CACHE = CacheControl.maxAge(Duration.ofDays(1)).cachePublic();

    private final CatalogSearchService catalog;

    public ProductController(CatalogSearchService catalog) {
        this.catalog = catalog;
    }

    @Operation(
            summary = "List, search and filter products",
            description = "A page of product summaries. Errors: 400 INVALID_SORT_FIELD (sort outside newest, "
                    + "price-low, price-high, rating, popular), 422 VALIDATION_ERROR.")
    @GetMapping("/api/products")
    public ProductListResponse list(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String subcategory,
            @RequestParam(required = false) UUID storeId,
            @RequestParam(required = false) String location,
            @RequestParam(required = false) String collection,
            @RequestParam(required = false) BigDecimal priceMin,
            @RequestParam(required = false) BigDecimal priceMax,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "12") int limit,
            @RequestParam(required = false) String status) {
        ProductQuery query = query(new ProductQuery.Input(search, category, subcategory, storeId, location,
                collection, priceMin, priceMax, sort, page, limit, status));
        return ProductListResponse.from(catalog.list(query), query);
    }

    @Operation(
            summary = "List, search and filter products",
            description = "A page of product summaries. Errors: 400 INVALID_SORT_FIELD (sort outside newest, "
                    + "price-low, price-high, rating, popular), 422 VALIDATION_ERROR.")
    @GetMapping("/api/v1/products")
    public PageResponse<V1ProductResponse> listV1(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String subcategory,
            @RequestParam(required = false) UUID storeId,
            @RequestParam(required = false) String location,
            @RequestParam(required = false) String collection,
            @RequestParam(required = false) BigDecimal priceMin,
            @RequestParam(required = false) BigDecimal priceMax,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "12") int limit,
            @RequestParam(required = false) String status) {
        ProductQuery query = query(new ProductQuery.Input(search, category, subcategory, storeId, location,
                collection, priceMin, priceMax, sort, page, limit, status));
        Page<Product> result = catalog.list(query);
        return new PageResponse<>(result.getContent().stream().map(V1ProductResponse::from).toList(),
                page, limit, result.getTotalElements());
    }

    @Operation(
            summary = "Get a product by id or slug",
            description = "The product with its photos, variants and related products. "
                    + "Errors: 404 PRODUCT_NOT_FOUND (unknown or not published).")
    @GetMapping("/api/products/{idOrSlug}")
    public ProductDetailResponse detail(@PathVariable String idOrSlug) {
        Product product = catalog.detail(idOrSlug);
        return ProductDetailResponse.from(product, catalog.related(product));
    }

    @Operation(
            summary = "Get a product by id or slug",
            description = "The product with its photos, variants and related products. "
                    + "Errors: 404 PRODUCT_NOT_FOUND (unknown or not published).")
    @GetMapping("/api/v1/products/{idOrSlug}")
    public V1ProductDetailResponse detailV1(@PathVariable String idOrSlug) {
        Product product = catalog.detail(idOrSlug);
        return V1ProductDetailResponse.from(product, catalog.related(product));
    }

    /** Sends the client to the card photo; the path accepts an id or a slug, like the detail path. */
    @GetMapping({"/api/products/{idOrSlug}/image", "/api/v1/products/{idOrSlug}/image"})
    @Operation(
            summary = "Redirect to the card photo of a product",
            description = "Errors: 404 PRODUCT_NOT_FOUND, 404 IMAGE_NOT_FOUND (the product has no photo).")
    @ApiResponse(responseCode = "302", description = "Redirect to the image on the CDN")
    public ResponseEntity<Void> image(@PathVariable String idOrSlug) {
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(catalog.cardImageUrl(idOrSlug)))
                .cacheControl(IMAGE_CACHE)
                .build();
    }

    private static ProductQuery query(ProductQuery.Input input) {
        boolean admin = CurrentUsers.current().filter(user -> user.hasRole("ADMIN")).isPresent();
        return ProductQuery.from(input, admin);
    }
}
