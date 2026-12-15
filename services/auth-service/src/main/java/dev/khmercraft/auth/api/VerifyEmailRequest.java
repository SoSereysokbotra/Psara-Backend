package dev.khmercraft.auth.api;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Email verification body (spec §20.1, §19.5): the same email normalisation as registration and a
 * six-digit code (BR-54). Unknown fields are rejected by the strict legacy schema configuration.
 */
public record VerifyEmailRequest(
        @NotBlank(message = "Email is required")
        @Size(max = 254, message = "Email must be at most 254 characters")
        @Email(message = "Email must be a valid address")
        @JsonDeserialize(using = NormalizedEmailDeserializer.class)
        String email,
        @NotBlank(message = "Code is required")
        @Pattern(regexp = "\\d{6}", message = "Code must be 6 digits")
        String code) {
}
