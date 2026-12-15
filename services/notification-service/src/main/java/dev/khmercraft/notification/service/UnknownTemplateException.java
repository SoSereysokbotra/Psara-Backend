package dev.khmercraft.notification.service;

/**
 * The requested template code/locale has no active {@code email_templates} row. Thrown so the
 * platform consumer retries (5 attempts) and then dead-letters: an unknown code is a producer bug
 * or a missing seed, never a silently dropped customer email.
 */
public class UnknownTemplateException extends RuntimeException {

    public UnknownTemplateException(String message) {
        super(message);
    }
}
