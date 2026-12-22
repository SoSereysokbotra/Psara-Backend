package dev.khmercraft.share.domain;

/** Small text rules of the legacy share page. */
public final class Texts {

    private Texts() {
    }

    public static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public static String firstPresent(String first, String second) {
        if (!isBlank(first)) {
            return first.trim();
        }
        return isBlank(second) ? null : second.trim();
    }

    /** Whitespace runs become one space; longer text is cut to {@code max} characters ending with an ellipsis. */
    public static String clip(String text, int max) {
        String flat = text.replaceAll("\\s+", " ").trim();
        if (flat.length() <= max) {
            return flat;
        }
        return flat.substring(0, max - 1).stripTrailing() + "…";
    }

    /** A query value: the first {@code max} characters, or null when absent or blank. */
    public static String clipRaw(String value, int max) {
        if (isBlank(value)) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
