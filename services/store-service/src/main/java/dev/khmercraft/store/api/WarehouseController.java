package dev.khmercraft.store.api;

import dev.khmercraft.common.api.LegacyTimestamp;
import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.store.domain.Warehouse;
import dev.khmercraft.store.service.WarehouseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Store warehouse endpoints (spec §20.8, P7-T13). */
@Tag(name = "Warehouses")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class WarehouseController {

    private final WarehouseService warehouses;

    public WarehouseController(WarehouseService warehouses) {
        this.warehouses = warehouses;
    }

    public record WarehouseResponse(
            UUID id,
            UUID storeId,
            String name,
            String type,
            String province,
            String district,
            String commune,
            String addressLine,
            String notes,
            String contactName,
            String phoneNumber,
            String openingHours,
            boolean isDefault,
            boolean isActive,
            @LegacyTimestamp Instant createdAt,
            @LegacyTimestamp Instant updatedAt) {

        static WarehouseResponse from(Warehouse warehouse) {
            return new WarehouseResponse(
                    warehouse.getId(),
                    warehouse.getStoreId(),
                    warehouse.getName(),
                    warehouse.getType(),
                    warehouse.getProvince(),
                    warehouse.getDistrict(),
                    warehouse.getCommune(),
                    warehouse.getAddressLine(),
                    warehouse.getNotes(),
                    warehouse.getContactName(),
                    warehouse.getPhoneNumber(),
                    warehouse.getOpeningHours(),
                    warehouse.isDefault(),
                    warehouse.isActive(),
                    warehouse.getCreatedAt(),
                    warehouse.getUpdatedAt());
        }
    }

    public record WarehouseListResponse(List<WarehouseResponse> warehouses) {
    }

    public record DeleteResponse(boolean deleted) {
    }

    @Operation(summary = "List warehouses of the caller's store")
    @GetMapping({"/api/warehouses/my-stores/{storeId}", "/api/v1/warehouses/my-stores/{storeId}"})
    public WarehouseListResponse list(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId) {
        return new WarehouseListResponse(
                warehouses.list(storeId, caller.id()).stream().map(WarehouseResponse::from).toList());
    }

    @Operation(summary = "Create a warehouse")
    @PostMapping({"/api/warehouses/my-stores/{storeId}", "/api/v1/warehouses/my-stores/{storeId}"})
    @ResponseStatus(HttpStatus.CREATED)
    public WarehouseResponse create(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @RequestBody WarehouseService.WarehouseCommand request) {
        return WarehouseResponse.from(warehouses.create(storeId, caller.id(), request));
    }

    @Operation(summary = "Update a warehouse")
    @PatchMapping({
        "/api/warehouses/my-stores/{storeId}/{warehouseId}",
        "/api/v1/warehouses/my-stores/{storeId}/{warehouseId}"
    })
    public WarehouseResponse update(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @PathVariable UUID warehouseId,
            @RequestBody WarehouseService.WarehouseCommand request) {
        return WarehouseResponse.from(warehouses.update(storeId, warehouseId, caller.id(), request));
    }

    @Operation(summary = "Delete a warehouse")
    @DeleteMapping({
        "/api/warehouses/my-stores/{storeId}/{warehouseId}",
        "/api/v1/warehouses/my-stores/{storeId}/{warehouseId}"
    })
    public DeleteResponse delete(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @PathVariable UUID warehouseId) {
        warehouses.delete(storeId, warehouseId, caller.id());
        return new DeleteResponse(true);
    }
}
