package dev.khmercraft.notification.mail;

import dev.khmercraft.notification.service.RenderedEmail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Used when no SMTP host is configured (local runs without Mailpit, tests): the email is not sent
 * but the {@code email_logs} row is still written by the delivery service, so the flow stays
 * observable end-to-end. Recipient, body and variables are never logged (A-16) — neither the address
 * nor the rendered code/token may reach the logs.
 */
class InertMailSender implements MailSender {

    private static final Logger log = LoggerFactory.getLogger(InertMailSender.class);

    @Override
    public String send(RenderedEmail email) {
        log.info("mail not configured; email dropped subject={}", email.subject());
        return null;
    }
}
