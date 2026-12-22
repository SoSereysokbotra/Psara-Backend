package dev.khmercraft.catalog.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.service.AdminCatalogService;
import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Admin product moderation endpoints (spec §20.16). */
@Tag(name = "Admin Products")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class AdminProductController {

    private final AdminCatalogService admin;

    public AdminProductController(AdminCatalogService admin) {
        this.admin = admin;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StatusRequest(String status) {
    }

    public record AdminProductListResponse(
            List<ProductResponse> products,
            long total,
            int page,
            int limit,
            int totalPages) {

        static AdminProductListResponse from(Page<Product> result, int page, int limit) {
            return new AdminProductListResponse(
                    result.getContent().stream().map(ProductResponse::from).toList(),
                    result.getTotalElements(),
                    page,
                    limit,
                    Math.max(1, result.getTotalPages()));
        }
    }

    @Operation(summary = "List all products for admin moderation", operationId = "listAdminProducts")
    @GetMapping("/api/admin/products")
    public AdminProductListResponse listAdminProducts(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "12") int limit,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) UUID storeId) {
        Page<Product> result = admin.listProducts(
                caller, page, limit, status, search, category, storeId);
        return AdminProductListResponse.from(result, page, limit);
    }

    @Operation(summary = "List all products for admin moderation", operationId = "listAdminProductsV1")
    @GetMapping("/api/v1/admin/products")
    public PageResponse<V1ProductResponse> listAdminProductsV1(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "12") int limit,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) UUID storeId) {
        Page<Product> result = admin.listProducts(
                caller, page, limit, status, search, category, storeId);
        return new PageResponse<>(
                result.getContent().stream().map(V1ProductResponse::from).toList(),
                page,
                limit,
                result.getTotalElements());
    }

    @Operation(summary = "Set product status (admin)")
    @PatchMapping("/api/admin/products/{id}/status")
    public ProductDetailResponse updateStatus(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID id,
            @RequestBody StatusRequest request) {
        Product updated = admin.updateProductStatus(caller, id, request.status());
        return ProductDetailResponse.from(updated, List.of());
    }

    @Operation(summary = "Set product status (admin)")
    @PatchMapping("/api/v1/admin/products/{id}/status")
    public V1ProductDetailResponse updateStatusV1(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID id,
            @RequestBody StatusRequest request) {
        Product updated = admin.updateProductStatus(caller, id, request.status());
        return V1ProductDetailResponse.from(updated, List.of());
    }

    @Operation(summary = "Unpublish a product (admin)")
    @PostMapping("/api/admin/products/{id}/unpublish")
    public ProductDetailResponse unpublish(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID id) {
        Product updated = admin.unpublishProduct(caller, id);
        return ProductDetailResponse.from(updated, List.of());
    }

    @Operation(summary = "Unpublish a product (admin)")
    @PostMapping("/api/v1/admin/products/{id}/unpublish")
    public V1ProductDetailResponse unpublishV1(@Parameter(hidden = true) CurrentUser caller, @PathVariable UUID id) {
        Product updated = admin.unpublishProduct(caller, id);
        return V1ProductDetailResponse.from(updated, List.of());
    }
}
