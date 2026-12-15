package dev.khmercraft.auth.api;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Seller registration body (spec §20.1, §19.5): the buyer fields plus the store. The schema is strict
 * like {@link RegisterRequest}; text fields are trimmed while binding, so lengths are checked on the
 * value that is kept.
 */
public record RegisterSellerRequest(
        @NotBlank(message = "Name is required")
        @Size(min = 2, max = 100, message = "Name must be between 2 and 100 characters")
        @JsonDeserialize(using = TrimmedStringDeserializer.class)
        String name,
        @NotBlank(message = "Email is required")
        @Size(max = 254, message = "Email must be at most 254 characters")
        @Email(message = "Email must be a valid address")
        @JsonDeserialize(using = NormalizedEmailDeserializer.class)
        String email,
        @NotBlank(message = "Password is required")
        @Size(min = 8, max = 72, message = "Password must be between 8 and 72 characters")
        @Pattern(
                regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*[0-9]).*$",
                message = "Password must contain a lowercase letter, an uppercase letter and a digit")
        String password,
        @NotBlank(message = "Password confirmation is required")
        String confirmPassword,
        @Size(min = 8, max = 30, message = "Phone must be between 8 and 30 characters")
        @JsonDeserialize(using = TrimmedStringDeserializer.class)
        String phone,
        @NotBlank(message = "Store name is required")
        @Size(min = 2, max = 120, message = "Store name must be between 2 and 120 characters")
        @JsonDeserialize(using = TrimmedStringDeserializer.class)
        String storeName,
        @NotBlank(message = "Category is required")
        @Size(min = 2, max = 80, message = "Category must be between 2 and 80 characters")
        @JsonDeserialize(using = TrimmedStringDeserializer.class)
        String category,
        @Size(max = 2000, message = "Description must be at most 2000 characters")
        @JsonDeserialize(using = TrimmedStringDeserializer.class)
        String description) {
}
