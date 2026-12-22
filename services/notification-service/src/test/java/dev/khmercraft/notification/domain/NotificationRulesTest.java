package dev.khmercraft.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NotificationRulesTest {

    private static final UUID BUYER = UUID.fromString("018f0000-0000-7000-8000-000000000b01");
    private static final UUID OWNER = UUID.fromString("018f0000-0000-7000-8000-000000000c11");
    private static final UUID STORE = UUID.fromString("018f0000-0000-7000-8000-000000000ca1");
    private static final UUID ORDER = UUID.fromString("018f0000-0000-7000-8000-000000000e01");
    private static final UUID CASE = UUID.fromString("018f0000-0000-7000-8000-0000000000c1");
    private static final EventFacts ORDER_FACTS = new EventFacts(BUYER, "ORD-2026-0001", null, null);
    private static final EventFacts BUYER_CASE = new EventFacts(null, null, STORE, BUYER);
    private static final EventFacts SELLER_CASE = new EventFacts(null, null, STORE, null);

    private static Map<String, Object> data(Object... pairs) {
        Map<String, Object> data = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            data.put((String) pairs[i], pairs[i + 1]);
        }
        return data;
    }

    private static Intent only(String type, Map<String, Object> data, EventFacts facts) {
        List<Intent> intents = NotificationRules.intents(type, data, facts);
        assertThat(intents).hasSize(1);
        return intents.getFirst();
    }

    @Test
    @DisplayName("order.placed notifies the buyer with the total in USD (A-9 HALF_UP) and the order-placed email")
    void orderPlaced() {
        Intent intent = only("order.placed.v1", data("orderId", ORDER.toString(), "orderNumber", "ORD-2026-0001",
                "buyerId", BUYER.toString(), "totalAmount", "12.345", "paymentMethod", "COD"), null);
        assertThat(intent.recipient()).isEqualTo(Recipient.user(BUYER));
        assertThat(intent.title()).isEqualTo("Order placed");
        assertThat(intent.body()).isEqualTo("Your order ORD-2026-0001 for $12.35 has been placed.");
        assertThat(intent.emailTemplate()).isEqualTo("order-placed");
        assertThat(intent.emailVariables()).containsEntry("totalAmount", "$12.35").containsEntry("orderNumber", "ORD-2026-0001");
        assertThat(intent.data()).containsEntry("orderId", ORDER.toString());
        assertThat(intent.sendsEmail()).isTrue();
        assertThat(intent.type()).isEqualTo("order.placed.v1");
    }

    @Test
    void orderStatusChangedAnnouncesOnlyConfirmedAndShipped() {
        Intent confirmed = only("order.status.changed.v1",
                data("orderId", ORDER.toString(), "toStatus", "CONFIRMED"), ORDER_FACTS);
        assertThat(confirmed.recipient()).isEqualTo(Recipient.user(BUYER));
        assertThat(confirmed.body()).contains("ORD-2026-0001");
        assertThat(confirmed.emailTemplate()).isEqualTo("order-confirmed");
        assertThat(confirmed.data()).as("the order number from the facts").containsEntry("orderNumber", "ORD-2026-0001");

        Intent shipped = only("order.status.changed.v1",
                data("orderId", ORDER.toString(), "orderNumber", "ORD-9", "toStatus", "SHIPPED"), ORDER_FACTS);
        assertThat(shipped.emailTemplate()).isEqualTo("order-shipped");
        assertThat(shipped.body()).as("the event's own number wins").contains("ORD-9");

        assertThat(NotificationRules.intents("order.status.changed.v1",
                data("orderId", ORDER.toString(), "toStatus", "PROCESSING"), ORDER_FACTS)).isEmpty();
        assertThat(NotificationRules.intents("order.status.changed.v1", data("orderId", ORDER.toString()), ORDER_FACTS))
                .isEmpty();
    }

    @Test
    void anOrderNeverSeenNotifiesNobody() {
        assertThat(NotificationRules.intents("order.status.changed.v1",
                data("orderId", ORDER.toString(), "toStatus", "SHIPPED"), EventFacts.NONE)).isEmpty();
        assertThat(NotificationRules.intents("payment.failed.v1", data("orderId", ORDER.toString()), null)).isEmpty();
    }

    @Test
    void orderDeliveredAndCancelled() {
        Intent delivered = only("order.delivered.v1",
                data("orderId", ORDER.toString(), "orderNumber", "ORD-2026-0001", "buyerId", BUYER.toString()), null);
        assertThat(delivered.emailTemplate()).isEqualTo("order-delivered");
        assertThat(delivered.body()).contains("review");

        Intent cancelled = only("order.cancelled.v1",
                data("orderId", ORDER.toString(), "orderNumber", "ORD-2026-0001", "reason", "Out of stock"), ORDER_FACTS);
        assertThat(cancelled.body()).isEqualTo("Your order ORD-2026-0001 was cancelled. Reason: Out of stock");
        assertThat(cancelled.emailVariables()).containsEntry("reason", "Out of stock");

        Intent noReason = only("order.cancelled.v1", data("orderId", ORDER.toString(), "reason", " "),
                new EventFacts(BUYER, null, null, null));
        assertThat(noReason.body()).isEqualTo("Your order  was cancelled.");
        assertThat(noReason.emailVariables()).containsEntry("reason", "");
    }

    @Test
    void paymentEventsGoToTheOrderBuyerWithoutEmail() {
        Intent succeeded = only("payment.succeeded.v1",
                data("paymentId", "p", "orderId", ORDER.toString(), "amount", 20, "tranId", "t"), ORDER_FACTS);
        assertThat(succeeded.body()).isEqualTo("We received $20.00 for order ORD-2026-0001.");
        assertThat(succeeded.sendsEmail()).isFalse();
        assertThat(NotificationRules.intents("payment.succeeded.v1",
                data("paymentId", "p", "slideId", "s", "amount", 20, "tranId", "t"), ORDER_FACTS))
                .as("a slide payment is not an order's").isEmpty();

        assertThat(only("payment.failed.v1", data("orderId", ORDER.toString()), ORDER_FACTS).title())
                .isEqualTo("Payment failed");
        assertThat(only("payment.refunded.v1", data("orderId", ORDER.toString(), "amount", "5.5"), ORDER_FACTS).body())
                .isEqualTo("$5.50 was refunded for order ORD-2026-0001.");
        assertThat(only("payment.failed.v1", data("orderId", ORDER.toString(), "buyerId", OWNER.toString()), ORDER_FACTS)
                .recipient()).as("an event naming its buyer").isEqualTo(Recipient.user(OWNER));
    }

    @Test
    void reviewReplyAndStoreLifecycle() {
        Intent reply = only("review.replied.v1", data("reviewId", "r", "productId", "p", "storeId", STORE.toString(),
                "buyerId", BUYER.toString()), null);
        assertThat(reply.emailTemplate()).isEqualTo("review-reply");
        assertThat(reply.emailVariables()).isEmpty();

        Intent welcome = only("store.created.v1", data("storeId", STORE.toString(), "ownerId", OWNER.toString(),
                "name", "Angkor Silk", "slug", "angkor-silk"), null);
        assertThat(welcome.recipient()).isEqualTo(Recipient.user(OWNER));
        assertThat(welcome.emailVariables()).containsEntry("storeName", "Angkor Silk");

        assertThat(NotificationRules.intents("store.updated.v1", data("storeId", STORE.toString()), null)).isEmpty();

        Intent approved = only("store.approved.v1", data("applicationId", "a", "userId", OWNER.toString()), null);
        assertThat(approved.emailTemplate()).isEqualTo("seller-approved");
        Intent rejected = only("store.rejected.v1",
                data("applicationId", "a", "userId", OWNER.toString(), "rejectionReason", "Blurry ID"), null);
        assertThat(rejected.body()).endsWith(" Reason: Blurry ID");
        assertThat(rejected.emailVariables()).containsEntry("reason", "Blurry ID");
        assertThat(only("store.rejected.v1", data("applicationId", "a", "userId", OWNER.toString()), null)
                .emailVariables()).containsEntry("reason", "");
    }

    @Test
    void storeOwnerEvents() {
        Intent created = only("payout.created.v1", data("payoutId", "x", "storeId", STORE.toString(), "amount", "10"), null);
        assertThat(created.recipient()).isEqualTo(Recipient.storeOwner(STORE));
        assertThat(created.sendsEmail()).isFalse();

        Intent paid = only("payout.paid.v1",
                data("payoutId", "x", "storeId", STORE.toString(), "amount", "99.999", "reference", "ABA-1"), null);
        assertThat(paid.body()).isEqualTo("$100.00 was paid to your payout account (reference ABA-1).");
        assertThat(paid.emailVariables()).containsEntry("reference", "ABA-1");
        Intent unreferenced = only("payout.paid.v1", data("payoutId", "x", "storeId", STORE.toString(), "amount", "1"), null);
        assertThat(unreferenced.body()).isEqualTo("$1.00 was paid to your payout account.");
        assertThat(unreferenced.emailVariables()).containsEntry("reference", "—");

        Intent plan = only("subscription.paid.v1", data("storeId", STORE.toString(), "plan", "PRO",
                "periodEnd", "2027-01-25T00:00:00Z"), null);
        assertThat(plan.body()).isEqualTo("Your PRO plan is active until 2027-01-25.");
        assertThat(only("subscription.paid.v1", data("storeId", STORE.toString(), "plan", "PRO", "periodEnd", "soon"), null)
                .emailVariables()).containsEntry("periodEnd", "soon");

        assertThat(only("slide.approved.v1", data("storeId", STORE.toString()), null).title()).isEqualTo("Slide approved");
        assertThat(only("slide.rejected.v1", data("storeId", STORE.toString(), "reason", "Too dark"), null).body())
                .endsWith("Reason: Too dark");
    }

    @Test
    void supportCases() {
        Intent opened = only("support.case.opened.v1", data("caseId", CASE.toString(), "storeId", STORE.toString(),
                "buyerId", BUYER.toString(), "subject", "Broken vase"), BUYER_CASE);
        assertThat(opened.recipient()).isEqualTo(Recipient.storeOwner(STORE));
        assertThat(opened.body()).isEqualTo("A customer opened a case: Broken vase");
        assertThat(NotificationRules.intents("support.case.opened.v1",
                data("caseId", CASE.toString(), "storeId", STORE.toString(), "subject", "Payout"), SELLER_CASE))
                .as("a seller's own case").isEmpty();
    }

    @Test
    void supportRepliesReachTheOtherSide() {
        Map<String, Object> admin = data("caseId", CASE.toString(), "senderRole", "ADMIN", "preview", "We refunded you");
        assertThat(NotificationRules.intents("support.message.added.v1", admin, BUYER_CASE))
                .extracting(Intent::recipient)
                .containsExactly(Recipient.storeOwner(STORE), Recipient.user(BUYER));
        assertThat(NotificationRules.intents("support.message.added.v1", admin, BUYER_CASE).getFirst().data())
                .as("the store from the facts").containsEntry("storeId", STORE.toString());
        assertThat(NotificationRules.intents("support.message.added.v1", admin, SELLER_CASE))
                .extracting(Intent::recipient).containsExactly(Recipient.storeOwner(STORE));

        Map<String, Object> seller = data("caseId", CASE.toString(), "senderRole", "SELLER", "preview", "Sorry");
        assertThat(NotificationRules.intents("support.message.added.v1", seller, BUYER_CASE))
                .extracting(Intent::recipient).containsExactly(Recipient.user(BUYER));
        Intent toBuyer = NotificationRules.intents("support.message.added.v1", seller, BUYER_CASE).getFirst();
        assertThat(toBuyer.emailTemplate()).isEqualTo("support-reply");
        assertThat(toBuyer.emailVariables()).containsEntry("preview", "Sorry");

        Map<String, Object> buyer = data("caseId", CASE.toString(), "senderRole", "BUYER", "preview", "Thanks");
        assertThat(NotificationRules.intents("support.message.added.v1", buyer, BUYER_CASE))
                .extracting(Intent::recipient).containsExactly(Recipient.storeOwner(STORE));

        assertThat(NotificationRules.intents("support.message.added.v1", admin, EventFacts.NONE))
                .as("a case never seen").isEmpty();
    }

    @Test
    void supportResolution() {
        assertThat(NotificationRules.intents("support.case.resolved.v1",
                data("caseId", CASE.toString(), "resolution", "Refunded", "resolvedBy", OWNER.toString()), BUYER_CASE))
                .extracting(Intent::recipient, Intent::body)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(Recipient.storeOwner(STORE), "Refunded"),
                        org.assertj.core.groups.Tuple.tuple(Recipient.user(BUYER), "Refunded"));
        assertThat(NotificationRules.intents("support.case.resolved.v1",
                data("caseId", CASE.toString(), "resolvedBy", OWNER.toString()), SELLER_CASE))
                .singleElement().extracting(Intent::body).isEqualTo("Your support case was resolved.");
        assertThat(NotificationRules.intents("support.case.resolved.v1", data("caseId", CASE.toString()), EventFacts.NONE))
                .isEmpty();
    }

    @Test
    void unknownTypesAskForNothing() {
        assertThat(NotificationRules.intents("user.registered.v1", data("userId", BUYER.toString()), null)).isEmpty();
        assertThat(NotificationRules.HANDLED).hasSize(20).doesNotContain("user.registered.v1");
    }

    @Test
    void malformedEventsAreRefused() {
        assertThatThrownBy(() -> NotificationRules.intents("order.placed.v1", data("orderNumber", "X"), null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("requires");
        assertThatThrownBy(() -> NotificationRules.intents("payout.created.v1",
                data("storeId", "not-a-uuid", "amount", "1"), null))
                .hasMessageContaining("malformed storeId");
        assertThatThrownBy(() -> NotificationRules.intents("payout.created.v1",
                data("storeId", STORE.toString(), "amount", "lots"), null))
                .hasMessageContaining("malformed amount");
    }

    @Test
    void nullValuesAreDroppedFromTheShownData() {
        Map<String, Object> event = data("storeId", STORE.toString(), "reason", null);
        assertThat(only("slide.rejected.v1", event, null).data()).containsOnlyKeys("storeId");
    }

    @Test
    void recipientsAndIntentsAreValues() {
        assertThat(Recipient.user(BUYER).kind()).isEqualTo(Recipient.Kind.USER);
        assertThat(Recipient.storeOwner(STORE).kind()).isEqualTo(Recipient.Kind.STORE_OWNER);
        Intent bare = new Intent("t", Recipient.user(BUYER), "T", "B", null, null, null);
        assertThat(bare.data()).isEmpty();
        assertThat(bare.emailVariables()).isEmpty();
        assertThat(bare.sendsEmail()).isFalse();
    }
}
