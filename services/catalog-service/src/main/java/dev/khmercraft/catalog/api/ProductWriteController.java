package dev.khmercraft.catalog.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.catalog.domain.Product;
import dev.khmercraft.catalog.service.ProductWriteService;
import dev.khmercraft.common.api.PageResponse;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Seller and admin product write endpoints (spec §20.2). */
@Tag(name = "Products")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class ProductWriteController {

    private final ProductWriteService writer;

    public ProductWriteController(ProductWriteService writer) {
        this.writer = writer;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StockRequest(Integer stock) {
    }

    public record ArchiveResponse(boolean archived) {
    }

    public record MineListResponse(
            List<ProductResponse> products,
            long total,
            int page,
            int limit,
            int totalPages) {

        static MineListResponse from(Page<Product> result, int page, int limit) {
            return new MineListResponse(
                    result.getContent().stream().map(ProductResponse::from).toList(),
                    result.getTotalElements(),
                    page,
                    limit,
                    Math.max(1, result.getTotalPages()));
        }
    }

    @Operation(summary = "List caller's products (seller-scoped)")
    @GetMapping("/api/products/mine")
    public MineListResponse mine(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "12") int limit,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String search) {
        return MineListResponse.from(
                writer.mine(caller, page, limit, status, search), page, limit);
    }

    @Operation(summary = "List caller's products (seller-scoped)")
    @GetMapping("/api/v1/products/mine")
    public PageResponse<V1ProductResponse> mineV1(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "12") int limit,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String search) {
        Page<Product> result = writer.mine(caller, page, limit, status, search);
        return new PageResponse<>(
                result.getContent().stream().map(V1ProductResponse::from).toList(),
                page,
                limit,
                result.getTotalElements());
    }

    @Operation(summary = "Create a product")
    @PostMapping("/api/products")
    @ResponseStatus(HttpStatus.CREATED)
    public ProductDetailResponse create(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestBody ProductWriteService.CreateCommand request) {
        Product created = writer.create(caller, request);
        return ProductDetailResponse.from(created, List.of());
    }

    @Operation(summary = "Create a product")
    @PostMapping("/api/v1/products")
    @ResponseStatus(HttpStatus.CREATED)
    public V1ProductDetailResponse createV1(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestBody ProductWriteService.CreateCommand request) {
        Product created = writer.create(caller, request);
        return V1ProductDetailResponse.from(created, List.of());
    }

    @Operation(summary = "Update a product")
    @PatchMapping("/api/products/{idOrSlug}")
    public ProductDetailResponse update(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable("idOrSlug") UUID id,
            @RequestBody ProductWriteService.UpdateCommand request) {
        Product updated = writer.update(caller, id, request);
        return ProductDetailResponse.from(updated, List.of());
    }

    @Operation(summary = "Update a product")
    @PatchMapping("/api/v1/products/{idOrSlug}")
    public V1ProductDetailResponse updateV1(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable("idOrSlug") UUID id,
            @RequestBody ProductWriteService.UpdateCommand request) {
        Product updated = writer.update(caller, id, request);
        return V1ProductDetailResponse.from(updated, List.of());
    }

    @Operation(summary = "Archive a product (soft delete, BR-57)")
    @DeleteMapping({"/api/products/{idOrSlug}", "/api/v1/products/{idOrSlug}"})
    public ArchiveResponse archive(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable("idOrSlug") UUID id) {
        writer.archive(caller, id);
        return new ArchiveResponse(true);
    }

    @Operation(summary = "Update product stock")
    @PatchMapping("/api/products/{id}/stock")
    public ProductDetailResponse updateStock(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID id,
            @RequestBody StockRequest request) {
        Product updated = writer.updateStock(caller, id, request.stock());
        return ProductDetailResponse.from(updated, List.of());
    }

    @Operation(summary = "Update product stock")
    @PatchMapping("/api/v1/products/{id}/stock")
    public V1ProductDetailResponse updateStockV1(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID id,
            @RequestBody StockRequest request) {
        Product updated = writer.updateStock(caller, id, request.stock());
        return V1ProductDetailResponse.from(updated, List.of());
    }
}
