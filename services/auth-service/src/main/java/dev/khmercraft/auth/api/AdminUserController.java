package dev.khmercraft.auth.api;

import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.domain.UserRole;
import dev.khmercraft.auth.domain.UserStatus;
import dev.khmercraft.auth.service.AdminUserService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin user management (spec §9 row 60, §20.13) on {@code /api/admin} and the {@code /api/v1}
 * alias. `/api/admin/**` requires {@code ADMIN} (T11); an unknown user is {@code 404}.
 */
@RestController
@Tag(name = "Admin users", description = "Admin-only user management (spec §9 row 60, §20.13). "
        + "Requires the ADMIN role on /api/admin and its /api/v1 alias.")
@SecurityRequirement(name = "bearerAuth")
@RequestMapping({"/api/admin", "/api/v1/admin"})
public class AdminUserController {

    private final AdminUserService adminUserService;

    public AdminUserController(AdminUserService adminUserService) {
        this.adminUserService = adminUserService;
    }

    @Operation(
            summary = "List users",
            description = "200 {users,total,page,limit,totalPages}: 1-based page, default limit "
                    + "20 (max 100), newest first, totalPages minimum 1. search is "
                    + "case-insensitive over name and email; role and status are strict §19.2 "
                    + "enums. Errors: 403 FORBIDDEN (not ADMIN), 422 VALIDATION_ERROR.")
    @GetMapping("/users")
    public ResponseEntity<AdminUserListResponse> users(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) UserRole role,
            @RequestParam(required = false) UserStatus status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        Page<User> result = adminUserService.list(search, role, status, page, limit);
        List<UserProfile> users = result.getContent().stream().map(UserProfile::of).toList();
        return ResponseEntity.ok(new AdminUserListResponse(
                users,
                result.getTotalElements(),
                page,
                limit,
                Math.max(1, result.getTotalPages())));
    }

    @Operation(
            summary = "Change a user's status",
            description = "200 {user}. A change bumps the target's token version and revokes every "
                    + "refresh family, so the user's live access token answers 401 TOKEN_STALE "
                    + "(ADMIN-1, BR-53); a suspension appends user.suspended.v1. Repeating the "
                    + "current status is a no-op. Errors: 403 FORBIDDEN, 404 USER_NOT_FOUND, 422 "
                    + "VALIDATION_ERROR.")
    @PatchMapping("/users/{userId}/status")
    public ResponseEntity<UserResponse> changeStatus(
            CurrentUser caller,
            @PathVariable UUID userId,
            @Valid @RequestBody AdminUserStatusRequest request) {
        User updated = adminUserService.changeStatus(
                caller, userId, request.status(), request.reason());
        return ResponseEntity.ok(new UserResponse(UserProfile.of(updated)));
    }
}
