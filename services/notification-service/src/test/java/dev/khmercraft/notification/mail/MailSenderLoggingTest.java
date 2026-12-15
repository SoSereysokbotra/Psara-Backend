package dev.khmercraft.notification.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.khmercraft.notification.service.RenderedEmail;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.MimeMessage;
import java.io.PrintWriter;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** BUG-013 / A-16: the recipient never reaches the logs, whether the send succeeds or fails. */
@ExtendWith(OutputCaptureExtension.class)
class MailSenderLoggingTest {

    private static final String RECIPIENT = "sokha.private@example.com";
    private static final RenderedEmail EMAIL =
            new RenderedEmail(RECIPIENT, "Verify your email", "<p>code 123456</p>", "code 123456");

    @Test
    void successfulSendIsLoggedWithoutTheRecipient(CapturedOutput output) {
        new SmtpMailSender(transport(null), "no-reply@khmercraft.dev").send(EMAIL);

        assertThat(output).contains("email sent").contains("Verify your email");
        assertThat(output).doesNotContain(RECIPIENT).doesNotContain("123456");
    }

    @Test
    void droppedEmailIsLoggedWithoutTheRecipient(CapturedOutput output) {
        new InertMailSender().send(EMAIL);

        assertThat(output).contains("email dropped").contains("Verify your email");
        assertThat(output).doesNotContain(RECIPIENT).doesNotContain("123456");
    }

    @Test
    void failureKeepsTheServerReplyButNotTheRecipient(CapturedOutput output) {
        // Relays quote the address in their reply, so the exception text carries it too.
        SendFailedException reply =
                new SendFailedException("550 5.1.1 <" + RECIPIENT + ">: Recipient address rejected");
        SmtpMailSender sender = new SmtpMailSender(
                transport(new MailSendException("Failed messages", reply)), "no-reply@khmercraft.dev");

        assertThatThrownBy(() -> sender.send(EMAIL))
                .isInstanceOf(MailSendFailedException.class)
                .hasMessageContaining("550 5.1.1")
                .satisfies(failure -> assertThat(stackTrace(failure)).doesNotContain(RECIPIENT));
        assertThat(output).doesNotContain(RECIPIENT).doesNotContain("123456");
    }

    private static JavaMailSenderImpl transport(MailSendException failure) {
        return new JavaMailSenderImpl() {
            @Override
            public void send(MimeMessage message) {
                if (failure != null) {
                    throw failure;
                }
            }
        };
    }

    private static String stackTrace(Throwable failure) {
        StringWriter text = new StringWriter();
        failure.printStackTrace(new PrintWriter(text));
        return text.toString();
    }
}
