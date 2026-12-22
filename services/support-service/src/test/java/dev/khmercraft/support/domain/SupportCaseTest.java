package dev.khmercraft.support.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SupportCaseTest {

    private static final UUID ADMIN = UUID.fromString("018f0000-0000-7000-8000-0000000000a1");
    private static final UUID OTHER_ADMIN = UUID.fromString("018f0000-0000-7000-8000-0000000000a2");
    private static final Instant OPENED = Instant.parse("2026-12-25T03:00:00Z");

    private static SupportCase opened() {
        return SupportCase.open(UUID.randomUUID(), "CASE-2026-0001", new SupportCase.Opening(UUID.randomUUID(),
                UUID.randomUUID(), null, null, "Payout late", SupportCategory.BILLING, "Where is my payout?",
                SupportPriority.HIGH), OPENED);
    }

    @Test
    void aNewCaseIsOpen() {
        SupportCase supportCase = opened();
        assertThat(supportCase.getStatus()).isEqualTo(SupportStatus.OPEN);
        assertThat(supportCase.getCreatedAt()).isEqualTo(OPENED);
        assertThat(supportCase.getUpdatedAt()).isEqualTo(OPENED);
        assertThat(supportCase.getResolvedAt()).isNull();
    }

    @Test
    void settlingRecordsTheFirstSettlerAndClosingKeepsTheResolution() {
        SupportCase supportCase = opened();
        Instant resolved = OPENED.plusSeconds(60);
        supportCase.moveTo(SupportStatus.RESOLVED, "Paid on Monday", ADMIN, resolved);
        assertThat(supportCase.getResolution()).isEqualTo("Paid on Monday");
        assertThat(supportCase.getResolvedAt()).isEqualTo(resolved);
        assertThat(supportCase.getResolvedBy()).isEqualTo(ADMIN);

        supportCase.moveTo(SupportStatus.CLOSED, null, OTHER_ADMIN, resolved.plusSeconds(60));
        assertThat(supportCase.getStatus()).isEqualTo(SupportStatus.CLOSED);
        assertThat(supportCase.getResolution()).isEqualTo("Paid on Monday");
        assertThat(supportCase.getResolvedAt()).as("still the first settling").isEqualTo(resolved);
        assertThat(supportCase.getResolvedBy()).isEqualTo(ADMIN);
        assertThat(supportCase.getUpdatedAt()).isEqualTo(resolved.plusSeconds(60));
    }

    @Test
    void reopeningClearsTheResolution() {
        SupportCase supportCase = opened();
        supportCase.moveTo(SupportStatus.RESOLVED, "Done", ADMIN, OPENED.plusSeconds(1));
        supportCase.moveTo(SupportStatus.IN_PROGRESS, null, ADMIN, OPENED.plusSeconds(2));
        assertThat(supportCase.getResolution()).isNull();
        assertThat(supportCase.getResolvedAt()).isNull();
        assertThat(supportCase.getResolvedBy()).isNull();
    }

    @Test
    void aReplyToAResolvedCaseReopensIt() {
        SupportCase supportCase = opened();
        supportCase.moveTo(SupportStatus.RESOLVED, "Done", ADMIN, OPENED.plusSeconds(1));
        supportCase.replied(SenderRole.SELLER, OPENED.plusSeconds(2));
        assertThat(supportCase.getStatus()).isEqualTo(SupportStatus.IN_PROGRESS);
        assertThat(supportCase.getResolution()).isNull();
        assertThat(supportCase.getResolvedAt()).isNull();
        assertThat(supportCase.getUpdatedAt()).isEqualTo(OPENED.plusSeconds(2));

        supportCase.replied(SenderRole.ADMIN, OPENED.plusSeconds(3));
        assertThat(supportCase.getStatus()).isEqualTo(SupportStatus.WAITING_FOR_SELLER);
    }
}
