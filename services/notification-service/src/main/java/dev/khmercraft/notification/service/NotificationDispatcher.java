package dev.khmercraft.notification.service;

import dev.khmercraft.notification.client.AuthClient;
import dev.khmercraft.notification.client.AuthClient.UserContact;
import dev.khmercraft.notification.client.StoreClient;
import dev.khmercraft.notification.domain.Delivery;
import dev.khmercraft.notification.service.Dispatches.Dispatch;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Works off {@code notification_dispatches} (Q-112): looks up an unknown store owner in store-service, writes the
 * pending in-app notification, then mails the §21.7 template to the address auth-service gives. Remote calls and
 * the SMTP send happen outside any transaction (A-6). A failure is logged in {@code email_logs} and retried with
 * exponential backoff (30 s, 1 min, 2 min, …) up to {@code max-attempts}; one failing email never holds up
 * another notification (NOTIF-4). An unknown user, store or template fails at once: retrying would not help.
 * The recipient's preferences are read on every attempt, so an email turned off before a retry is not sent
 * (Q-115).
 */
@Service
public class NotificationDispatcher {

    static final Duration FIRST_RETRY = Duration.ofSeconds(30);
    static final Duration MAX_RETRY = Duration.ofMinutes(30);
    private static final Duration LEASE = Duration.ofMinutes(5);
    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

    private final Dispatches dispatches;
    private final ReadModels readModels;
    private final Inbox inbox;
    private final StoreClient stores;
    private final AuthClient users;
    private final EmailDeliveryService emails;
    private final NotificationPreferences preferences;
    private final TransactionTemplate transactions;
    private final int batchSize;
    private final int maxAttempts;

    public NotificationDispatcher(
            Dispatches dispatches, ReadModels readModels, Inbox inbox, StoreClient stores, AuthClient users,
            EmailDeliveryService emails, NotificationPreferences preferences, PlatformTransactionManager transactionManager,
            @Value("${khmercraft.notification.dispatch.batch-size:20}") int batchSize,
            @Value("${khmercraft.notification.dispatch.max-attempts:5}") int maxAttempts) {
        this.dispatches = dispatches;
        this.readModels = readModels;
        this.inbox = inbox;
        this.stores = stores;
        this.users = users;
        this.emails = emails;
        this.preferences = preferences;
        this.transactions = new TransactionTemplate(transactionManager);
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
    }

    @Scheduled(fixedDelayString = "${khmercraft.notification.dispatch.interval:5s}",
            initialDelayString = "${khmercraft.notification.dispatch.interval:5s}")
    public void run() {
        dispatchDue();
    }

    /** Processes one batch of due rows; returns how many were claimed. */
    public int dispatchDue() {
        List<Dispatch> claimed = dispatches.claim(batchSize, LEASE);
        claimed.forEach(this::process);
        return claimed.size();
    }

    private void process(Dispatch dispatch) {
        try {
            Optional<UUID> user = recipient(dispatch);
            if (user.isEmpty()) {
                dispatches.fail(dispatch.id(), "unknown " + dispatch.recipient().kind() + " " + dispatch.recipient().ref());
                return;
            }
            Delivery delivery = preferences.delivery(user.get(), dispatch.eventType());
            if (dispatch.inAppPending()) {
                transactions.executeWithoutResult(tx -> {
                    if (delivery.inApp()) {
                        inbox.add(dispatch.sourceEventId(), user.get(), dispatch.eventType(), dispatch.title(), dispatch.body(),
                                dispatch.data());
                    }
                    dispatches.inAppDone(dispatch.id(), user.get());
                });
            }
            if (dispatch.emailTemplate() != null && delivery.email() && !mail(dispatch, user.get())) {
                return;
            }
            dispatches.done(dispatch.id());
        } catch (UnknownTemplateException unknown) {
            dispatches.fail(dispatch.id(), unknown.getMessage());
        } catch (RuntimeException failed) {
            if (dispatch.attempts() >= maxAttempts) {
                log.warn("notification dispatch {} failed for good after {} attempts: {}", dispatch.id(), dispatch.attempts(),
                        failed.toString());
                dispatches.fail(dispatch.id(), failed.toString());
            } else {
                dispatches.retry(dispatch.id(), backoff(dispatch.attempts()), failed.toString());
            }
        }
    }

    private Optional<UUID> recipient(Dispatch dispatch) {
        if (dispatch.userId() != null) {
            return Optional.of(dispatch.userId());
        }
        UUID ref = dispatch.recipient().ref();
        return switch (dispatch.recipient().kind()) {
            case USER -> Optional.of(ref);
            case STORE_OWNER -> readModels.storeOwner(ref).or(() -> stores.find(ref).map(store -> {
                readModels.rememberStoreOwner(ref, store.ownerId());
                return store.ownerId();
            }));
        };
    }

    /** False when the dispatch was closed because there is nowhere to send to. */
    private boolean mail(Dispatch dispatch, UUID userId) {
        Optional<UserContact> contact = users.find(userId);
        if (contact.isEmpty() || contact.get().email() == null || contact.get().email().isBlank()) {
            dispatches.fail(dispatch.id(), "no address for user " + userId);
            return false;
        }
        Map<String, Object> variables = new LinkedHashMap<>(dispatch.emailVariables());
        variables.put("name", contact.get().name() == null ? "" : contact.get().name());
        emails.deliverAndLog(dispatch.emailTemplate(), contact.get().email(), dispatch.locale(), variables);
        return true;
    }

    static Duration backoff(int attempts) {
        long factor = 1L << Math.min(Math.max(attempts - 1, 0), 10);
        Duration delay = FIRST_RETRY.multipliedBy(factor);
        return delay.compareTo(MAX_RETRY) > 0 ? MAX_RETRY : delay;
    }
}
