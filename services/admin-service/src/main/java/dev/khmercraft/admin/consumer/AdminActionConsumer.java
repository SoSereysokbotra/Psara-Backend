package dev.khmercraft.admin.consumer;

import dev.khmercraft.admin.service.ActorEmails;
import dev.khmercraft.admin.service.AuditTrail;
import dev.khmercraft.common.audit.AdminAction;
import dev.khmercraft.messaging.EventEnvelope;
import dev.khmercraft.messaging.EventJson;
import dev.khmercraft.messaging.MalformedEventException;
import dev.khmercraft.messaging.consumer.IdempotentEventConsumer;
import dev.khmercraft.messaging.consumer.ProcessedEvents;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * {@code admin.action.performed.v1} from auth, catalog, store, payout, promotion and payment becomes one
 * {@code admin_audit_log} row (§21.5).
 *
 * <p>TODO(decision): Q-124. The owner appends the event in its command's own transaction, so the change and its
 * audit record commit together; this row follows at least once and exactly once by event id. The actor's email is
 * read from auth-service before the insert transaction (A-6); the row's time is the event's time.
 */
@Component
public class AdminActionConsumer extends IdempotentEventConsumer {

    public static final String CONSUMER_GROUP = "admin.audit";
    public static final String ADMIN_ACTION_PERFORMED = "admin.action.performed.v1";

    private final ActorEmails emails;
    private final AuditTrail trail;

    public AdminActionConsumer(ProcessedEvents processedEvents, PlatformTransactionManager transactionManager,
            ActorEmails emails, AuditTrail trail) {
        super(CONSUMER_GROUP, processedEvents, transactionManager);
        this.emails = emails;
        this.trail = trail;
    }

    @RabbitListener(queues = "${khmercraft.admin.audit-queue:admin.audit}")
    public void onMessage(Message message) {
        EventEnvelope event = EventJson.readEnvelope(message.getBody());
        if (supports(event.type())) {
            emails.resolve(action(event).actorUserId());
        }
        consume(message);
    }

    @Override
    protected boolean supports(String type) {
        return ADMIN_ACTION_PERFORMED.equals(type);
    }

    @Override
    protected void handle(EventEnvelope event) {
        AdminAction action = action(event);
        String email = emails.known(action.actorUserId())
                .orElseThrow(() -> new IllegalStateException("actor email was not read before the transaction"));
        trail.record(event.id(), event.time(), email, action, EventJson::write);
    }

    private static AdminAction action(EventEnvelope event) {
        try {
            AdminAction action = EventJson.convert(event.data(), AdminAction.class);
            if (action == null) {
                throw new IllegalArgumentException("no data");
            }
            return action;
        } catch (RuntimeException unreadable) {
            throw new MalformedEventException(event.type() + " " + event.id() + " has no usable admin action",
                    unreadable);
        }
    }
}
