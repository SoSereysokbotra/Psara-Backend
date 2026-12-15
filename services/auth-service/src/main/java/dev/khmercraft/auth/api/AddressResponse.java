package dev.khmercraft.auth.api;

import dev.khmercraft.auth.domain.UserAddress;
import java.util.UUID;

/** Address JSON returned by every address endpoint (spec §20.16). */
public record AddressResponse(
        UUID id,
        String label,
        String fullName,
        String phone,
        String province,
        String city,
        String address,
        String note,
        boolean isDefault) {

    public static AddressResponse of(UserAddress address) {
        return new AddressResponse(
                address.getId(),
                address.getLabel(),
                address.getFullName(),
                address.getPhone(),
                address.getProvince(),
                address.getCity(),
                address.getAddress(),
                address.getNote(),
                address.isDefaultAddress());
    }
}
