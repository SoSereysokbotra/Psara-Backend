package dev.khmercraft.notification.service;

import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.notification.mail.MailSender;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.StringTemplateResolver;

/**
 * Renders and sends one requested email, then records the outcome in {@code email_logs} (spec §5.10,
 * §6.2). Templates are DB rows (spec §21.7) rendered with Thymeleaf ({@code [[${name}]]} in HTML,
 * {@code |${name}|} literal substitution in plain text — rendered through the HTML engine, since
 * Thymeleaf's TEXT mode ignores literal substitutions), so copy changes are data edits, not
 * deployments. Required variables are validated before rendering because Thymeleaf silently renders
 * a missing variable as empty; a payload missing one is a poison message, not a broken email. The lookup is exact-locale then {@code en}; a missing or inactive template is a
 * poison payload (an {@link UnknownTemplateException}) that retries and dead-letters rather than
 * being silently dropped.
 *
 * <p>Must run inside the consumer transaction: on success the {@code processed_events} claim, the
 * send and the log row commit together; on failure everything rolls back, so the broker retry
 * ({@code ConsumerRetry}, 5 attempts) re-processes and the claim is re-taken — a redelivery after a
 * send that actually reached the SMTP server is the known at-least-once window (A-8), bounded by the
 * {@code (eventId, templateCode)} idempotency key in SERVICE_CATALOG §3.14. Variables are never
 * logged (A-16): they carry the verification code and the reset token.
 */
@Service
public class EmailDeliveryService {

    private static final Logger log = LoggerFactory.getLogger(EmailDeliveryService.class);

    static final String STATUS_SENT = "sent";
    static final String STATUS_FAILED = "failed";
    private static final String FALLBACK_LOCALE = "en";
    private static final String DEFAULT_NAME = "there";

    /** Variables each seeded template needs beyond the defaulted greeting name. */
    private static final Map<String, Set<String>> REQUIRED_VARIABLES = Map.of(
            "verify-email", Set.of("code", "expiresInMinutes"),
            "password-reset", Set.of("resetUrl", "expiresInMinutes"));

    private static final String SELECT_TEMPLATE = """
            SELECT subject, body_html, body_text FROM email_templates
            WHERE code = ? AND locale = ? AND active = TRUE
            """;

    private static final String INSERT_LOG = """
            INSERT INTO email_logs (id, to_email, template_code, status, provider_message_id, error, sent_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbcTemplate;
    private final MailSender mailSender;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public EmailDeliveryService(
            JdbcTemplate jdbcTemplate,
            MailSender mailSender,
            IdGenerator idGenerator,
            Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.mailSender = mailSender;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    /**
     * Sends the email and logs it. Returns normally only when the mail was accepted by the sender;
     * throws {@link UnknownTemplateException} for an unseeded/inactive template and rethrows any
     * sender failure after logging nothing (the transaction rollback discards the FAILED row too —
     * the DLQ entry is the failure record then, per EVENT_AND_SAGA_DESIGN §4).
     */
    public void deliver(String templateCode, String to, String locale, Map<String, Object> variables) {
        EmailTemplate template = loadTemplate(templateCode, locale);
        RenderedEmail email = render(template, to, normalisedVariables(variables));
        try {
            String providerId = mailSender.send(email);
            writeLog(to, templateCode, STATUS_SENT, providerId, null);
        } catch (RuntimeException ex) {
            // Recorded before rethrow only if the caller catches; in the consumer flow the rollback
            // discards it. The FAILED status exists for the sync/API paths of later phases.
            log.warn("email send failed template={} error={}", templateCode, ex.toString());
            throw ex;
        }
    }

    /**
     * The dispatcher's send (P12, NOTIF-4): like {@link #deliver}, but outside any transaction, so the
     * {@code email_logs} row is written for a failure too before the failure is rethrown for a retry.
     */
    public void deliverAndLog(String templateCode, String to, String locale, Map<String, Object> variables) {
        EmailTemplate template = loadTemplate(templateCode, locale);
        RenderedEmail email = render(template, to, normalisedVariables(variables));
        String providerId;
        try {
            providerId = mailSender.send(email);
        } catch (RuntimeException ex) {
            log.warn("email send failed template={} error={}", templateCode, ex.toString());
            String error = ex.toString();
            writeLog(to, templateCode, STATUS_FAILED, null, error.length() <= 1024 ? error : error.substring(0, 1024));
            throw ex;
        }
        writeLog(to, templateCode, STATUS_SENT, providerId, null);
    }

    private EmailTemplate loadTemplate(String code, String locale) {
        Optional<EmailTemplate> found = find(code, locale);
        if (found.isEmpty() && !FALLBACK_LOCALE.equals(locale)) {
            found = find(code, FALLBACK_LOCALE);
        }
        return found.orElseThrow(() -> new UnknownTemplateException(
                "No active email template for code=" + code + " locale=" + locale));
    }

    private Optional<EmailTemplate> find(String code, String locale) {
        try {
            return Optional.ofNullable(jdbcTemplate.queryForObject(
                    SELECT_TEMPLATE,
                    (rs, rowNum) -> new EmailTemplate(
                            code, locale, rs.getString("subject"), rs.getString("body_html"), rs.getString("body_text")),
                    code,
                    locale));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    static RenderedEmail render(EmailTemplate template, String to, Map<String, Object> variables) {
        requireVariables(template.code(), variables);
        String subject = process(template.subject(), variables, TemplateMode.HTML);
        String html = process(template.bodyHtml(), variables, TemplateMode.HTML);
        String text = process(asInlineExpressions(template.bodyText(), variables), variables, TemplateMode.HTML);
        return new RenderedEmail(to, subject, html, text);
    }

    /**
     * Plain-text bodies use Thymeleaf literal substitution ({@code |${name}|}). Outside an HTML tag
     * attribute an HTML-mode engine leaves those untouched, so they are rewritten to inline
     * expressions ({@code [[${name}]]}), which the HTML engine does evaluate in body text.
     */
    private static String asInlineExpressions(String textBody, Map<String, Object> variables) {
        String converted = textBody;
        for (String name : variables.keySet()) {
            converted = converted.replace("|${" + name + "}|", "[[${" + name + "}]]");
        }
        return converted;
    }

    private static void requireVariables(String code, Map<String, Object> variables) {
        for (String required : REQUIRED_VARIABLES.getOrDefault(code, Set.of())) {
            Object value = variables == null ? null : variables.get(required);
            if (value == null || value.toString().isBlank()) {
                throw new IllegalArgumentException(
                        "email template " + code + " requires variable " + required);
            }
        }
    }

    private static String process(String source, Map<String, Object> variables, TemplateMode mode) {
        SpringTemplateEngine engine = newTemplateEngine(mode);
        Context context = new Context();
        variables.forEach(context::setVariable);
        return engine.process(source, context);
    }

    private static SpringTemplateEngine newTemplateEngine() {
        return newTemplateEngine(TemplateMode.HTML);
    }

    private static SpringTemplateEngine newTemplateEngine(TemplateMode mode) {
        StringTemplateResolver resolver = new StringTemplateResolver();
        resolver.setTemplateMode(mode);
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        return engine;
    }

    /**
     * Copies the payload variables and supplies a greeting name when the producer sent none or a
     * blank one (password-reset producers send only what they have; see Q-46). No other defaulting:
     * a genuinely missing required variable fails rendering loudly and dead-letters.
     */
    static Map<String, Object> normalisedVariables(Map<String, Object> variables) {
        Map<String, Object> normalised = new LinkedHashMap<>();
        if (variables != null) {
            normalised.putAll(variables);
        }
        Object name = normalised.get("name");
        if (name == null || name.toString().isBlank()) {
            normalised.put("name", DEFAULT_NAME);
        }
        return normalised;
    }

    private void writeLog(String to, String templateCode, String status, String providerMessageId, String error) {
        UUID id = idGenerator.nextId();
        jdbcTemplate.update(
                INSERT_LOG, id, to, templateCode, status, providerMessageId, error,
                java.sql.Timestamp.from(clock.instant()));
    }
}
