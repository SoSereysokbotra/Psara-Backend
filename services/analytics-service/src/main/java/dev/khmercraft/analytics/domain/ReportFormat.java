package dev.khmercraft.analytics.domain;

import java.util.Locale;
import java.util.Optional;

/** §20.13 {@code format=json|csv}: JSON is answered at once, CSV is an export job (Q-121). */
public enum ReportFormat {
    JSON, CSV;

    public static Optional<ReportFormat> parse(String value, ReportFormat fallback) {
        if (value == null || value.isBlank()) {
            return Optional.of(fallback);
        }
        try {
            return Optional.of(valueOf(value.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException unknown) {
            return Optional.empty();
        }
    }
}
