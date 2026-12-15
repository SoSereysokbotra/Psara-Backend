package dev.khmercraft.notification.mail;

import dev.khmercraft.notification.service.RenderedEmail;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

/** SMTP sending via {@link JavaMailSender} (dev: Mailpit; production: the configured relay). */
class SmtpMailSender implements MailSender {

    private static final Logger log = LoggerFactory.getLogger(SmtpMailSender.class);

    private static final Pattern EMAIL_ADDRESS = Pattern.compile("[^\\s<>@\"]+@[^\\s<>@\"]+");

    private final JavaMailSender mailSender;
    private final String from;

    SmtpMailSender(JavaMailSender mailSender, String from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    @Override
    public String send(RenderedEmail email) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(from);
            helper.setTo(email.to());
            helper.setSubject(email.subject());
            helper.setText(email.text(), email.html());
            mailSender.send(message);
            String providerId = message.getMessageID();
            // email_logs maps the message id to the recipient; the log names only the id (A-16).
            log.info("email sent messageId={} subject={}", providerId, email.subject());
            return providerId;
        } catch (MailException | MessagingException ex) {
            // Logged by the delivery service. No cause: its text may quote the recipient (A-16).
            throw new MailSendFailedException("SMTP send failed: " + describe(ex));
        }
    }

    /** The failure and its causes, server reply included, with every email address masked. */
    private static String describe(Exception failure) {
        StringBuilder text = new StringBuilder();
        for (Throwable current = failure; current != null; current = current.getCause()) {
            text.append(text.isEmpty() ? "" : " <- ")
                    .append(current.getClass().getSimpleName())
                    .append(": ")
                    .append(current.getMessage());
        }
        return EMAIL_ADDRESS.matcher(text).replaceAll("[address]");
    }
}
