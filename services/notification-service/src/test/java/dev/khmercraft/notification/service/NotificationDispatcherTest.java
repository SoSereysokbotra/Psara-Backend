package dev.khmercraft.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class NotificationDispatcherTest {

    @Test
    void retriesBackOffExponentiallyUpToHalfAnHour() {
        assertThat(NotificationDispatcher.backoff(0)).isEqualTo(Duration.ofSeconds(30));
        assertThat(NotificationDispatcher.backoff(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(NotificationDispatcher.backoff(2)).isEqualTo(Duration.ofMinutes(1));
        assertThat(NotificationDispatcher.backoff(4)).isEqualTo(Duration.ofMinutes(4));
        assertThat(NotificationDispatcher.backoff(7)).isEqualTo(Duration.ofMinutes(30));
        assertThat(NotificationDispatcher.backoff(60)).isEqualTo(Duration.ofMinutes(30));
    }
}
