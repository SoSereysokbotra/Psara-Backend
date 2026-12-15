package dev.khmercraft.auth.api;

import dev.khmercraft.auth.domain.UserStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Admin status change body (spec §20.13): {@code {status, reason?}}. */
public record AdminUserStatusRequest(
        @NotNull(message = "Status is required") UserStatus status,
        @Size(max = 300, message = "Reason must be at most 300 characters") String reason) {
}
