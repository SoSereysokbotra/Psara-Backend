package dev.khmercraft.notification.consumer;

import java.util.Map;

/**
 * Appendix A {@code email.requested.v1} payload: {@code {template, to, locale, variables}}. The
 * platform mapper ignores unknown fields, so additive producer changes are safe.
 */
public record EmailRequested(String template, String to, String locale, Map<String, Object> variables) {

    public String templateCode() {
        return template;
    }

    public Map<String, Object> variablesOrEmpty() {
        return variables == null ? Map.of() : variables;
    }

    public String localeOrDefault() {
        return locale == null || locale.isBlank() ? "en" : locale;
    }
}
