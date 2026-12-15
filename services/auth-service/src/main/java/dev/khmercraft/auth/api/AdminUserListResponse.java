package dev.khmercraft.auth.api;

import java.util.List;

/**
 * Admin user list (spec §20.13 {@code 200 users}). Uses the §19.6 pagination keys: 1-based
 * {@code page}, {@code limit}, {@code total}, {@code totalPages} (minimum 1).
 */
public record AdminUserListResponse(
        List<UserProfile> users, long total, int page, int limit, int totalPages) {
}
