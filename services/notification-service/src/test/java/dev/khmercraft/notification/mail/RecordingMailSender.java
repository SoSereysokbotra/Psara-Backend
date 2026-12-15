package dev.khmercraft.notification.mail;

import dev.khmercraft.notification.service.RenderedEmail;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Test fake: captures rendered emails instead of sending them. Selected via @Primary in tests. */
public final class RecordingMailSender implements MailSender {

    private final List<RenderedEmail> sent = new CopyOnWriteArrayList<>();

    @Override
    public String send(RenderedEmail email) {
        sent.add(email);
        return "test-message-id";
    }

    public List<RenderedEmail> sent() {
        return List.copyOf(sent);
    }
}
