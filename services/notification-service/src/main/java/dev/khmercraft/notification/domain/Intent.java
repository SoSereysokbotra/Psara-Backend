package dev.khmercraft.notification.domain;

import java.util.Map;

/**
 * One notification an event asks for: the in-app row ({@code type} is the event type, §20.16), and the email of
 * §21.7 when {@code emailTemplate} is set. {@code name} is added to the email variables when the address is
 * looked up.
 */
public record Intent(
        String type, Recipient recipient, String title, String body, Map<String, Object> data, String emailTemplate,
        Map<String, Object> emailVariables) {

    public Intent {
        data = data == null ? Map.of() : Map.copyOf(data);
        emailVariables = emailVariables == null ? Map.of() : Map.copyOf(emailVariables);
    }

    public boolean sendsEmail() {
        return emailTemplate != null;
    }
}
