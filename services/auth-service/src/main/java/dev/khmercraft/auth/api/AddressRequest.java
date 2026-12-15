package dev.khmercraft.auth.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Address creation body (spec §20.16). Lengths follow the §6.2 columns and the §19.5 delivery-info
 * rules; {@code isDefault} is optional and the first address becomes the default automatically.
 */
public record AddressRequest(
        @NotBlank(message = "Label is required")
        @Size(max = 60, message = "Label must be at most 60 characters")
        String label,
        @NotBlank(message = "Full name is required")
        @Size(min = 2, max = 120, message = "Full name must be between 2 and 120 characters")
        String fullName,
        @NotBlank(message = "Phone is required")
        @Size(min = 6, max = 30, message = "Phone must be between 6 and 30 characters")
        String phone,
        @NotBlank(message = "Province is required")
        @Size(min = 2, max = 80, message = "Province must be between 2 and 80 characters")
        String province,
        @NotBlank(message = "City is required")
        @Size(min = 2, max = 80, message = "City must be between 2 and 80 characters")
        String city,
        @NotBlank(message = "Address is required")
        @Size(min = 4, max = 300, message = "Address must be between 4 and 300 characters")
        String address,
        @Size(max = 300, message = "Note must be at most 300 characters")
        String note,
        Boolean isDefault) {
}
