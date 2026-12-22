package dev.khmercraft.promotion.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.util.LinkedHashMap;
import java.util.Map;

/** Collects field errors of one request and answers them together as {@code 422 VALIDATION_ERROR}. */
final class Problems {

    private final Map<String, String> details = new LinkedHashMap<>();

    void add(String field, String message) {
        details.putIfAbsent(field, message);
    }

    /** The trimmed text, null when blank; a value longer than {@code max} is a problem. */
    String text(String field, String value, int max) {
        String trimmed = trimToNull(value);
        if (trimmed != null && trimmed.length() > max) {
            add(field, "must be at most " + max + " characters");
        }
        return trimmed;
    }

    String required(String field, String value, int min, int max) {
        String trimmed = text(field, value, max);
        if (trimmed == null) {
            add(field, "is required");
        } else if (trimmed.length() < min) {
            add(field, "must be at least " + min + " characters");
        }
        return trimmed;
    }

    boolean isEmpty() {
        return details.isEmpty();
    }

    void throwIfAny() {
        if (!details.isEmpty()) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid request", Map.copyOf(details));
        }
    }

    static PlatformException single(String field, String message) {
        return new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid request", Map.of(field, message));
    }

    static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static <E extends Enum<E>> E parseEnum(Class<E> type, String value) {
        if (value == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim());
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }
}
