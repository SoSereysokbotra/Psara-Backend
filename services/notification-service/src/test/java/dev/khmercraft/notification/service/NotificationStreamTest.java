package dev.khmercraft.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class NotificationStreamTest {

    @Test
    @SuppressWarnings("unchecked")
    void aFullInstanceRefusesNewStreamsSoClientsPoll() {
        ObjectProvider<Inbox> inbox = mock(ObjectProvider.class);
        NotificationStream stream = new NotificationStream(inbox, Duration.ofMinutes(30), 5, 0);

        assertThatThrownBy(() -> stream.open(UUID.randomUUID(), null))
                .isInstanceOfSatisfying(PlatformException.class,
                        refused -> assertThat(refused.errorCode()).isEqualTo(ErrorCode.RATE_LIMITED));
        verifyNoInteractions(inbox);
    }
}
