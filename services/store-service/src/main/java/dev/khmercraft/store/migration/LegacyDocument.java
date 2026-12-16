package dev.khmercraft.store.migration;

import dev.khmercraft.common.migration.LegacyIds;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.bson.Document;

/**
 * Typed reads of one Mongo document. A value that cannot be used is an IllegalArgumentException that
 * names the field. The default of a field is the one of its Mongoose schema, which the legacy app
 * applies whenever it reads an older document without the field.
 */
record LegacyDocument(Document source) {

    String legacyId() {
        return String.valueOf(source.get("_id"));
    }

    UUID id(int kind) {
        return field("_id", () -> LegacyIds.toUuid(legacyId(), kind));
    }

    String text(String key) {
        Object value = source.get(key);
        return value == null ? null : value.toString();
    }

    String text(String key, String missing) {
        return source.get(key) == null ? missing : text(key);
    }

    String requiredText(String key) {
        String value = text(key);
        return required(key, value == null || value.isBlank() ? null : value);
    }

    UUID reference(String key, int kind) {
        Object value = source.get(key);
        return value == null ? null : field(key, () -> LegacyIds.toUuid(value.toString(), kind));
    }

    UUID requiredReference(String key, int kind) {
        return required(key, reference(key, kind));
    }

    /** Each id once, at its first position. */
    List<UUID> references(String key, int kind) {
        return field(key, () -> source.getList(key, Object.class, List.of()).stream()
                .map(value -> LegacyIds.toUuid(String.valueOf(value), kind)).distinct().toList());
    }

    List<String> texts(String key) {
        return field(key, () -> source.getList(key, Object.class, List.of()).stream().map(String::valueOf).toList());
    }

    boolean flag(String key, boolean missing) {
        return source.get(key) instanceof Boolean value ? value : missing;
    }

    int number(String key) {
        Object value = source.get(key);
        return value == null ? 0 : field(key, () -> new BigDecimal(value.toString()).intValueExact());
    }

    BigDecimal oneDecimal(String key) {
        Object value = source.get(key);
        return field(key, () -> new BigDecimal(value == null ? "0" : value.toString())
                .setScale(1, RoundingMode.HALF_UP));
    }

    OffsetDateTime time(String key) {
        return source.get(key) instanceof Date date ? date.toInstant().atOffset(ZoneOffset.UTC) : null;
    }

    OffsetDateTime requiredTime(String key) {
        return required(key, time(key));
    }

    List<LegacyDocument> children(String key) {
        return source.getList(key, Document.class, List.of()).stream().map(LegacyDocument::new).toList();
    }

    private static <T> T required(String key, T value) {
        if (value == null) {
            throw new IllegalArgumentException(key + " is missing");
        }
        return value;
    }

    private static <T> T field(String key, Supplier<T> conversion) {
        try {
            return conversion.get();
        } catch (ArithmeticException | IllegalArgumentException | ClassCastException invalid) {
            throw new IllegalArgumentException(key + " " + invalid.getMessage(), invalid);
        }
    }
}
