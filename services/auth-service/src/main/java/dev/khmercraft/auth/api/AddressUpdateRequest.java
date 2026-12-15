package dev.khmercraft.auth.api;

import jakarta.validation.constraints.Size;

/**
 * Address update body (spec §20.16: "any create field"). Every field is optional; an omitted field
 * keeps its stored value.
 */
public record AddressUpdateRequest(
        @Size(min = 1, max = 60, message = "Label must be between 1 and 60 characters")
        String label,
        @Size(min = 2, max = 120, message = "Full name must be between 2 and 120 characters")
        String fullName,
        @Size(min = 6, max = 30, message = "Phone must be between 6 and 30 characters")
        String phone,
        @Size(min = 2, max = 80, message = "Province must be between 2 and 80 characters")
        String province,
        @Size(min = 2, max = 80, message = "City must be between 2 and 80 characters")
        String city,
        @Size(min = 4, max = 300, message = "Address must be between 4 and 300 characters")
        String address,
        @Size(max = 300, message = "Note must be at most 300 characters")
        String note,
        Boolean isDefault) {
}
