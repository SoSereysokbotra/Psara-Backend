package dev.khmercraft.notification.service;

/** A fully rendered transactional email, ready for the mail sender. */
public record RenderedEmail(String to, String subject, String html, String text) {
}
