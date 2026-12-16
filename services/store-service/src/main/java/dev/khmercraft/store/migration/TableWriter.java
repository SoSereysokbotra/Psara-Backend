package dev.khmercraft.store.migration;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Types;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;

/**
 * Upserts migrated rows. A row that is already as it should be is not touched, so a second run changes
 * nothing. Every method returns the number of rows it changed. Table and column names come from the
 * mapping code, never from the data.
 */
final class TableWriter {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    TableWriter(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** @param key the columns of the unique key; {@code row} holds them too */
    int upsert(String table, List<String> key, Map<String, Object> row) {
        Collection<String> columns = row.keySet();
        Collection<String> values = columns.stream().filter(column -> !key.contains(column)).toList();
        String sql = """
                INSERT INTO %s AS t (%s) VALUES (%s)
                ON CONFLICT (%s) DO UPDATE SET %s
                WHERE (%s) IS DISTINCT FROM (%s)
                """.formatted(
                table, String.join(", ", columns), String.join(", ", Collections.nCopies(columns.size(), "?")),
                String.join(", ", key),
                values.stream().map(column -> column + " = EXCLUDED." + column).collect(Collectors.joining(", ")),
                prefixed("t.", values), prefixed("EXCLUDED.", values));
        return jdbc.update(sql, row.values().toArray());
    }

    /** Removes the children of a parent that the source no longer has. */
    int deleteOthers(String table, String parentColumn, UUID parent, String column, Collection<UUID> kept) {
        return jdbc.update("DELETE FROM " + table + " WHERE " + parentColumn + " = ? AND NOT (" + column
                + " = ANY (?))", parent, kept.toArray(UUID[]::new));
    }

    /** A value for a JSONB column; null stays null. */
    Object json(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return new SqlParameterValue(Types.OTHER, json.writeValueAsString(value));
        } catch (JsonProcessingException unwritable) {
            throw new IllegalArgumentException("cannot be written as JSON", unwritable);
        }
    }

    private static String prefixed(String prefix, Collection<String> columns) {
        return columns.stream().map(column -> prefix + column).collect(Collectors.joining(", "));
    }
}
