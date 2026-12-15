package dev.khmercraft.auth.api;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Profile update body (spec §20.16): every field is optional and an omitted field means "leave it".
 * Email is deliberately absent — changing it needs re-verification and is out of v1 scope. Extra
 * fields are rejected by the strict ObjectMapper (§19.5).
 */
public record ProfileUpdateRequest(
        @Size(min = 2, max = 100, message = "Name must be between 2 and 100 characters")
        String name,
        @Size(min = 8, max = 30, message = "Phone must be between 8 and 30 characters")
        String phone,
        @Pattern(regexp = "en|km", message = "Locale must be en or km")
        String locale,
        UUID avatarMediaId) {
}
