package dev.khmercraft.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class EmailDeliveryServiceTest {

    private static final EmailTemplate VERIFY = new EmailTemplate(
            "verify-email",
            "en",
            "Verify your email",
            "<p>Hi [[${name}]], code <strong>[[${code}]]</strong> expires in [[${expiresInMinutes}]] minutes.</p>",
            "Hi |${name}|,\n\ncode: |${code}|\n\nexpires in |${expiresInMinutes}| minutes.");

    @Test
    void rendersSubjectHtmlAndTextWithVariables() {
        RenderedEmail rendered = EmailDeliveryService.render(VERIFY, "buyer@example.com", Map.of(
                "name", "Sophea",
                "code", "123456",
                "expiresInMinutes", 10L));

        assertThat(rendered.to()).isEqualTo("buyer@example.com");
        assertThat(rendered.subject()).isEqualTo("Verify your email");
        assertThat(rendered.html()).contains("Sophea").contains("123456").contains("10 minutes");
        assertThat(rendered.text()).contains("Hi Sophea,").contains("code: 123456").contains("10 minutes");
        assertThat(rendered.html()).doesNotContain("${");
        assertThat(rendered.text()).doesNotContain("${");
    }

    private static final EmailTemplate RESET = new EmailTemplate(
            "password-reset",
            "en",
            "Reset your password",
                        "<p>Hi [[${name}]], reset here: <a th:href=\"${resetUrl}\">Reset your password</a></p>",
            "Hi |${name}|, reset here:\n\n|${resetUrl}|");

    @Test
    void rendersResetUrlInsideHtmlAttribute() {
        RenderedEmail rendered = EmailDeliveryService.render(RESET, "buyer@example.com", Map.of(
                "name", "Dara",
                "resetUrl", "http://localhost:4200/reset-password?token=tok-1",
                "expiresInMinutes", 30L));

        assertThat(rendered.html()).contains("href=\"http://localhost:4200/reset-password?token=tok-1\"");
        assertThat(rendered.html()).doesNotContain("${");
        assertThat(rendered.html()).doesNotContain("th:href");
        assertThat(rendered.text()).contains("token=tok-1").doesNotContain("${");
    }

    @Test
    void missingRequiredVariableFailsRenderingLoudly() {
        assertThatThrownBy(() -> EmailDeliveryService.render(VERIFY, "buyer@example.com", Map.of("name", "Sophea")))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void normalisedVariablesDefaultsBlankOrMissingName() {
        assertThat(EmailDeliveryService.normalisedVariables(Map.of("code", "1")).get("name")).isEqualTo("there");
        assertThat(EmailDeliveryService.normalisedVariables(Map.of("name", "  ")).get("name")).isEqualTo("there");
        assertThat(EmailDeliveryService.normalisedVariables(null).get("name")).isEqualTo("there");
        assertThat(EmailDeliveryService.normalisedVariables(Map.of("name", "Dara")).get("name")).isEqualTo("Dara");
    }

    @Test
    void normalisedVariablesKeepsOtherValuesUntouched() {
        Map<String, Object> normalised = EmailDeliveryService.normalisedVariables(Map.of(
                "resetUrl", "https://example.com/reset-password?token=abc",
                "expiresInMinutes", 30L));

        assertThat(normalised.get("resetUrl")).isEqualTo("https://example.com/reset-password?token=abc");
        assertThat(normalised.get("expiresInMinutes")).isEqualTo(30L);
    }
}
