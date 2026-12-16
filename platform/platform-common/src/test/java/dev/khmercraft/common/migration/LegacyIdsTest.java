package dev.khmercraft.common.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LegacyIdsTest {

    private static final String ID = "6b216f3f9c33a149b1c42d68";

    /** Fixed on purpose: store-service and auth-service must compute these same values (Q-64). */
    @Test
    void theMappingIsStable() {
        assertThat(LegacyIds.toUuid(ID, LegacyIds.PRODUCT))
                .hasToString("01a27a9a-8e18-7002-9c33-a149b1c42d68");
        assertThat(LegacyIds.toUuid(ID, LegacyIds.STORE))
                .hasToString("01a27a9a-8e18-7006-9c33-a149b1c42d68");
    }

    @ParameterizedTest
    @ValueSource(strings = {ID, "000000000000000000000000", "ffffffffffffffffffffffff", "65a1b2c34000000000000001"})
    void everyIdIsAUuidV7AndCanBeReversed(String objectId) {
        for (int kind = LegacyIds.PRODUCT; kind <= LegacyIds.SELLER_APPLICATION; kind++) {
            UUID id = LegacyIds.toUuid(objectId, kind);
            assertThat(id.version()).isEqualTo(7);
            assertThat(id.variant()).isEqualTo(2);
            assertThat(LegacyIds.toObjectId(id)).isEqualTo(objectId);
        }
    }

    @Test
    void theSameObjectIdGivesAnotherUuidForEachKindImageAndVariant() {
        Set<UUID> ids = new HashSet<>();
        for (int kind = LegacyIds.PRODUCT; kind <= LegacyIds.SELLER_APPLICATION; kind++) {
            ids.add(LegacyIds.toUuid(ID, kind));
        }
        for (int i = 0; i < 256; i++) {
            ids.add(LegacyIds.imageId(ID, i));
            ids.add(LegacyIds.variantId(ID, i));
        }
        assertThat(ids).hasSize(8 + 512);
        assertThatThrownBy(() -> LegacyIds.imageId(ID, 256)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "p1", "6b216f3f9c33a149b1c42d6", "6b216f3f9c33a149b1c42d6z"})
    void anythingElseIsRejected(String value) {
        assertThatThrownBy(() -> LegacyIds.toUuid(value, LegacyIds.PRODUCT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LegacyIds.toUuid(null, LegacyIds.PRODUCT)).isInstanceOf(IllegalArgumentException.class);
    }
}
