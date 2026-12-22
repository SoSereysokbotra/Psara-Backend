package dev.khmercraft.store.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.store.domain.Store;
import dev.khmercraft.store.domain.Warehouse;
import dev.khmercraft.store.repo.WarehouseRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Store warehouse CRUD with atomic single-default enforcement (§20.8, P7-T13). */
@Service
public class WarehouseService {

    private static final Set<String> TYPES = Set.of("SHOP", "STORAGE", "HOME", "PICKUP_POINT");

    private final StoreLookup lookup;
    private final WarehouseRepository warehouses;
    private final IdGenerator ids;
    private final Clock clock;

    public WarehouseService(
            StoreLookup lookup,
            WarehouseRepository warehouses,
            IdGenerator ids,
            Clock clock) {
        this.lookup = lookup;
        this.warehouses = warehouses;
        this.ids = ids;
        this.clock = clock;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WarehouseCommand(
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
            Boolean isDefault,
            Boolean isActive) {
    }

    @Transactional(readOnly = true)
    public List<Warehouse> list(String storeId, UUID callerId) {
        Store store = lookup.owned(storeId, callerId);
        return warehouses.findByStoreIdOrderByCreatedAtAscIdAsc(store.getId());
    }

    @Transactional
    public Warehouse create(String storeId, UUID callerId, WarehouseCommand cmd) {
        Store store = lookup.owned(storeId, callerId);
        Map<String, String> errors = new LinkedHashMap<>();
        String name = trimToNull(cmd.name());
        if (name == null || name.length() > 80) {
            errors.put("name", "is required and <= 80 characters");
        }
        String province = trimToNull(cmd.province());
        if (province == null || province.length() > 80) {
            errors.put("province", "is required and <= 80 characters");
        }
        String type = cmd.type() == null ? "SHOP" : cmd.type().trim().toUpperCase(Locale.ROOT);
        if (!TYPES.contains(type)) {
            errors.put("type", "must be SHOP, STORAGE, HOME or PICKUP_POINT");
        }
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid warehouse payload", errors);
        }
        if (warehouses.existsByStoreIdAndNameIgnoreCase(store.getId(), name)) {
            throw new PlatformException(ErrorCode.SLUG_TAKEN, "Warehouse name already exists for this store");
        }

        Instant now = clock.instant();
        boolean makeDefault = Boolean.TRUE.equals(cmd.isDefault());
        if (makeDefault) {
            warehouses.clearDefaultForStore(store.getId());
        }
        Warehouse created = new Warehouse(
                ids.nextId(),
                store.getId(),
                name,
                type,
                province,
                trimToNull(cmd.district()),
                trimToNull(cmd.commune()),
                trimToNull(cmd.addressLine()),
                trimToNull(cmd.notes()),
                trimToNull(cmd.contactName()),
                trimToNull(cmd.phoneNumber()),
                trimToNull(cmd.openingHours()),
                makeDefault,
                now);
        return warehouses.save(created);
    }

    @Transactional
    public Warehouse update(String storeId, UUID warehouseId, UUID callerId, WarehouseCommand cmd) {
        Store store = lookup.owned(storeId, callerId);
        Warehouse existing = warehouses.findByIdAndStoreId(warehouseId, store.getId())
                .orElseThrow(() -> new PlatformException(ErrorCode.WAREHOUSE_NOT_FOUND, "Warehouse not found"));

        Map<String, String> errors = new LinkedHashMap<>();
        String name = cmd.name() == null ? existing.getName() : trimToNull(cmd.name());
        if (name == null || name.length() > 80) {
            errors.put("name", "must be 1-80 characters");
        }
        String province = cmd.province() == null ? existing.getProvince() : trimToNull(cmd.province());
        if (province == null || province.length() > 80) {
            errors.put("province", "must be 1-80 characters");
        }
        String type = cmd.type() == null ? existing.getType() : cmd.type().trim().toUpperCase(Locale.ROOT);
        if (!TYPES.contains(type)) {
            errors.put("type", "must be SHOP, STORAGE, HOME or PICKUP_POINT");
        }
        if (!errors.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid warehouse payload", errors);
        }
        if (warehouses.existsByStoreIdAndNameIgnoreCaseAndIdNot(store.getId(), name, warehouseId)) {
            throw new PlatformException(ErrorCode.SLUG_TAKEN, "Warehouse name already exists for this store");
        }

        boolean makeDefault = cmd.isDefault() == null ? existing.isDefault() : cmd.isDefault();
        boolean active = cmd.isActive() == null ? existing.isActive() : cmd.isActive();
        if (makeDefault && active) {
            warehouses.clearDefaultForStore(store.getId());
        }
        existing.update(
                name,
                type,
                province,
                cmd.district() == null ? existing.getDistrict() : trimToNull(cmd.district()),
                cmd.commune() == null ? existing.getCommune() : trimToNull(cmd.commune()),
                cmd.addressLine() == null ? existing.getAddressLine() : trimToNull(cmd.addressLine()),
                cmd.notes() == null ? existing.getNotes() : trimToNull(cmd.notes()),
                cmd.contactName() == null ? existing.getContactName() : trimToNull(cmd.contactName()),
                cmd.phoneNumber() == null ? existing.getPhoneNumber() : trimToNull(cmd.phoneNumber()),
                cmd.openingHours() == null ? existing.getOpeningHours() : trimToNull(cmd.openingHours()),
                makeDefault,
                active,
                clock.instant());
        return warehouses.save(existing);
    }

    @Transactional
    public void delete(String storeId, UUID warehouseId, UUID callerId) {
        Store store = lookup.owned(storeId, callerId);
        Warehouse existing = warehouses.findByIdAndStoreId(warehouseId, store.getId())
                .orElseThrow(() -> new PlatformException(ErrorCode.WAREHOUSE_NOT_FOUND, "Warehouse not found"));
        warehouses.delete(existing);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
