package dev.khmercraft.auth.api;

import dev.khmercraft.auth.service.ProfileService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Profile endpoints (spec §20.1 {@code GET /auth/me}, §20.16 {@code PATCH /api/auth/me}) on every
 * documented auth prefix (C-1). Both return {@code {user}} and require an authenticated caller.
 */
@RestController
@Tag(name = "Profile", description = "The caller's own profile (spec §20.1, §20.16).")
@SecurityRequirement(name = "bearerAuth")
@RequestMapping({"/auth", "/api/auth", "/api/v1/auth"})
public class ProfileController {

    private final ProfileService profileService;

    public ProfileController(ProfileService profileService) {
        this.profileService = profileService;
    }

    @Operation(
            summary = "Read the caller's profile",
            description = "Returns 200 {user} with the §19.6 projection plus locale and "
                    + "avatarMediaId; the password hash, token version and counters never appear. "
                    + "Errors: 401 (missing or invalid token), 401 TOKEN_STALE.")
    @GetMapping("/me")
    public ResponseEntity<UserResponse> me(CurrentUser caller) {
        return ResponseEntity.ok(new UserResponse(profileService.me(caller)));
    }

    @Operation(
            summary = "Update the caller's profile",
            description = "Applies only the provided fields (name, phone, locale, avatarMediaId); "
                    + "rejects email and any unknown field, and re-checks the caller's token "
                    + "version. Appends user.profile.updated.v1. Errors: 401 TOKEN_STALE, 422 "
                    + "VALIDATION_ERROR.")
    @PatchMapping("/me")
    public ResponseEntity<UserResponse> update(
            CurrentUser caller, @Valid @RequestBody ProfileUpdateRequest request) {
        return ResponseEntity.ok(new UserResponse(profileService.update(caller, request)));
    }
}
