package dev.khmercraft.analytics.domain;

import java.util.List;

/**
 * RFC 4180 CSV: a value with a comma, quote or line break is quoted and its quotes doubled. A value starting with
 * {@code = + - @} is prefixed with a quote so a spreadsheet does not run it as a formula (store and product names
 * are seller input).
 */
public final class Csv {

    private Csv() {
    }

    public static String render(List<String> header, List<List<Object>> rows) {
        StringBuilder out = new StringBuilder();
        line(out, header.stream().map(Object.class::cast).toList());
        rows.forEach(row -> line(out, row));
        return out.toString();
    }

    private static void line(StringBuilder out, List<Object> values) {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(cell(values.get(i)));
        }
        out.append("\r\n");
    }

    static String cell(Object value) {
        if (value == null) {
            return "";
        }
        String text = value.toString();
        if (!text.isEmpty() && "=+-@".indexOf(text.charAt(0)) >= 0 && !(value instanceof Number)) {
            text = "'" + text;
        }
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }
}
