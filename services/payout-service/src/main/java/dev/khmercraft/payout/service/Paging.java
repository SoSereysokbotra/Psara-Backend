package dev.khmercraft.payout.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.util.List;
import java.util.Map;

/**
 * Optional page/limit for the admin lists that legacy returned whole: without {@code limit} the
 * whole list comes back on page 1, so existing clients see no change (A-3).
 */
record Paging(int page, int limit, boolean all) {

    static final int MAX_LIMIT = 100;

    static Paging optional(Integer page, Integer limit) {
        int resolvedPage = page == null ? 1 : page;
        if (resolvedPage < 1 || (limit != null && (limit < 1 || limit > MAX_LIMIT))) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid pagination",
                    Map.of("pagination", "page >= 1 and 1 <= limit <= 100"));
        }
        return new Paging(resolvedPage, limit == null ? 0 : limit, limit == null);
    }

    <T> List<T> slice(List<T> rows) {
        if (all) {
            return rows;
        }
        int from = Math.min(rows.size(), (page - 1) * limit);
        return rows.subList(from, Math.min(rows.size(), from + limit));
    }

    int effectiveLimit(int total) {
        return all ? Math.max(total, 1) : limit;
    }

    int totalPages(int total) {
        return all ? 1 : Math.max(1, (total + limit - 1) / limit);
    }
}
