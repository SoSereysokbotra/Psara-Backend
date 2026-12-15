package dev.khmercraft.auth.api;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** {@code POST /auth/forgot-password} body {@code {email}} (spec §20.1); extra fields are rejected. */
public record ForgotPasswordRequest(
        @NotBlank(message = "Email is required")
        @Size(max = 254, message = "Email must be at most 254 characters")
        @Email(message = "Email must be a valid address")
        @JsonDeserialize(using = NormalizedEmailDeserializer.class)
        String email) {
}
