package dev.khmercraft.common.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ErrorCodeTest {

    @Test
    void codesAreStableUpperSnakeCaseAndUnique() {
        Map<String, Long> counts = Arrays.stream(ErrorCode.values())
                .collect(Collectors.groupingBy(ErrorCode::code, Collectors.counting()));

        assertThat(counts).allSatisfy((code, count) -> {
            assertThat(code).matches("[A-Z][A-Z0-9_]*");
            assertThat(count).isEqualTo(1L);
        });
    }

    @Test
    void mapsDocumentedCodesToTheirCanonicalStatuses() {
        assertThat(ErrorCode.INVALID_CODE.httpStatus()).isEqualTo(400);
        assertThat(ErrorCode.WRONG_PASSWORD.httpStatus()).isEqualTo(400);
        assertThat(ErrorCode.INVALID_CREDENTIALS.httpStatus()).isEqualTo(401);
        assertThat(ErrorCode.ACCOUNT_INACTIVE.httpStatus()).isEqualTo(403);
        assertThat(ErrorCode.FORBIDDEN.httpStatus()).isEqualTo(403);
        assertThat(ErrorCode.ORDER_NOT_FOUND.httpStatus()).isEqualTo(404);
        assertThat(ErrorCode.INSUFFICIENT_STOCK.httpStatus()).isEqualTo(409);
        assertThat(ErrorCode.FILE_TOO_LARGE.httpStatus()).isEqualTo(413);
        assertThat(ErrorCode.UNSUPPORTED_MEDIA_TYPE.httpStatus()).isEqualTo(415);
        assertThat(ErrorCode.VALIDATION_ERROR.httpStatus()).isEqualTo(422);
        assertThat(ErrorCode.ACCOUNT_LOCKED.httpStatus()).isEqualTo(423);
        assertThat(ErrorCode.RATE_LIMITED.httpStatus()).isEqualTo(429);
        assertThat(ErrorCode.INTERNAL_ERROR.httpStatus()).isEqualTo(500);
        assertThat(ErrorCode.PAYWAY_REQUEST_FAILED.httpStatus()).isEqualTo(502);
        assertThat(ErrorCode.PAYMENT_UNAVAILABLE.httpStatus()).isEqualTo(503);
    }
}
