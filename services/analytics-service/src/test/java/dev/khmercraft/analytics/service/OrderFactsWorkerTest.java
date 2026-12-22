package dev.khmercraft.analytics.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class OrderFactsWorkerTest {

    @Test
    void retriesBackOffFromThirtySecondsToThirtyMinutes() {
        assertThat(OrderFactsWorker.backoff(0)).isEqualTo(Duration.ofSeconds(30));
        assertThat(OrderFactsWorker.backoff(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(OrderFactsWorker.backoff(2)).isEqualTo(Duration.ofSeconds(60));
        assertThat(OrderFactsWorker.backoff(6)).isEqualTo(Duration.ofMinutes(16));
        assertThat(OrderFactsWorker.backoff(7)).isEqualTo(Duration.ofMinutes(30));
        assertThat(OrderFactsWorker.backoff(500)).isEqualTo(Duration.ofMinutes(30));
    }
}
