package dev.khmercraft.notification.service;

/** One {@code email_templates} row (spec §21.7). Templates are data, rendered with Thymeleaf. */
public record EmailTemplate(String code, String locale, String subject, String bodyHtml, String bodyText) {
}
