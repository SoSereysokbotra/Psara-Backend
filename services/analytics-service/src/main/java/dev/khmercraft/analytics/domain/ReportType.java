package dev.khmercraft.analytics.domain;

import java.util.Locale;
import java.util.Optional;

/** §20.13 {@code type=sales|sellers|products|growth}; stored upper case as in the {@code report_jobs} check. */
public enum ReportType {
    SALES, SELLERS, PRODUCTS, GROWTH;

    public static Optional<ReportType> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(value.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException unknown) {
            return Optional.empty();
        }
    }

    public String fileStem() {
        return name().toLowerCase(Locale.ROOT);
    }
}
