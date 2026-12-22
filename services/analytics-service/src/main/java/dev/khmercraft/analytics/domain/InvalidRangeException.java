package dev.khmercraft.analytics.domain;

/** A date range the caller gave that cannot be served; {@code field} names the parameter at fault. */
public class InvalidRangeException extends RuntimeException {

    private final String field;

    public InvalidRangeException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String field() {
        return field;
    }
}
