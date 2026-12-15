package dev.khmercraft.notification.mail;

import java.util.Properties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/**
 * Picks the mail transport from configuration (A-17's spirit: no secret defaults; a blank SMTP host
 * is an explicit local/test choice, never a silent production fallback — the inert sender is
 * logged as such). Production sets {@code SMTP_HOST} via {@code spring.mail.host} (Mailpit in dev
 * compose); tests may substitute a fake {@link MailSender} bean.
 */
@Configuration
class MailConfiguration {

    @Bean
    MailSender mailSender(
            @Value("${spring.mail.host:}") String host,
            @Value("${spring.mail.port:1025}") int port,
            @Value("${spring.mail.username:}") String username,
            @Value("${spring.mail.password:}") String password,
            @Value("${khmercraft.notification.mail.from:no-reply@khmercraft.dev}") String from) {
        if (host == null || host.isBlank()) {
            return new InertMailSender();
        }
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        if (username != null && !username.isBlank()) {
            sender.setUsername(username);
        }
        if (password != null && !password.isBlank()) {
            sender.setPassword(password);
        }
        Properties properties = new Properties();
        properties.put("mail.transport.protocol", "smtp");
        sender.setJavaMailProperties(properties);
        return new SmtpMailSender(sender, from);
    }
}
