package dev.khmercraft.notification.api;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.notification.api.SellerNotificationController.Category;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FeedCategoryTest {

    @ParameterizedTest
    @CsvSource({
        "order.placed.v1, ORDER", "payment.refunded.v1, ORDER", "slide.approved.v1, ADVERTISEMENT",
        "payout.paid.v1, FINANCE", "subscription.paid.v1, FINANCE", "support.case.opened.v1, SUPPORT",
        "review.replied.v1, REVIEW", "store.created.v1, STORE", "user.registered.v1, SYSTEM", "nodots, SYSTEM",
    })
    void eventFamiliesMapToTheLegacyCards(String type, Category expected) {
        assertThat(Category.of(type)).isEqualTo(expected);
    }

    @org.junit.jupiter.api.Test
    void noTypeIsASystemCard() {
        assertThat(Category.of(null)).isEqualTo(Category.SYSTEM);
    }
}
