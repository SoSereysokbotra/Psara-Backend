package dev.khmercraft.notification.mail;

/** The SMTP send failed. Retryable by the platform consumer (backoff, then DLQ after 5 attempts). */
public class MailSendFailedException extends RuntimeException {

    public MailSendFailedException(String message) {
        super(message);
    }
}
