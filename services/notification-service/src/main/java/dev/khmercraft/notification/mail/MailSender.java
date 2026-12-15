package dev.khmercraft.notification.mail;

import dev.khmercraft.notification.service.RenderedEmail;

/**
 * Sends one rendered email and returns the provider message id (or {@code null}/empty when the
 * provider does not supply one, e.g. raw SMTP). Implementations must not log
 * the recipient or the body (A-16).
 */
public interface MailSender {

    String send(RenderedEmail email);
}
