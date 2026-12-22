package dev.khmercraft.common.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdminActionTest {

    private static final UUID ADMIN = UUID.fromString("018f0000-0000-7000-8000-0000000ad001");

    @Test
    void textIsTrimmedAndCutToTheAuditColumns() {
        AdminAction action = AdminAction.of(ADMIN, "  USER_SUSPENDED ", "user", "x".repeat(70),
                Map.of("status", "ACTIVE"), Map.of("status", "SUSPENDED"), "r".repeat(600),
                new RequestOrigin("203.0.113.7", "u".repeat(600)));

        assertThat(action.action()).isEqualTo("USER_SUSPENDED");
        assertThat(action.entityId()).hasSize(AdminAction.ENTITY_ID_MAX);
        assertThat(action.reason()).hasSize(AdminAction.REASON_MAX);
        assertThat(action.userAgent()).hasSize(AdminAction.USER_AGENT_MAX);
        assertThat(action.ip()).isEqualTo("203.0.113.7");
    }

    @Test
    void blankOptionalTextAndAMissingOriginBecomeNull() {
        AdminAction action = AdminAction.of(ADMIN, "PLAN_PRICES_UPDATED", "plan-prices", null, null, Map.of(), "  ", null);

        assertThat(action.entityId()).isNull();
        assertThat(action.reason()).isNull();
        assertThat(action.ip()).isNull();
        assertThat(action.userAgent()).isNull();
    }

    @Test
    void theActorActionAndEntityTypeAreRequired() {
        assertThatThrownBy(() -> AdminAction.of(null, "A", "user", null, null, null, null, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> AdminAction.of(ADMIN, " ", "user", null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AdminAction.of(ADMIN, "A", null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
