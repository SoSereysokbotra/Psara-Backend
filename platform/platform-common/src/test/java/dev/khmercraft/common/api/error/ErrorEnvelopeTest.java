package dev.khmercraft.common.api.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ErrorEnvelopeTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String LEGACY_PATH = "/api/orders";
    private static final String V1_PATH = "/api/v1/orders";

    private final ErrorResponseRenderer renderer = new ErrorResponseRenderer();

    @Test
    void everyErrorCodeRendersItsCanonicalStatusAndSameCodeInBothModes() {
        Map<ErrorCode, Integer> expectedStatuses = documentedStatuses();
        assertThat(expectedStatuses.keySet()).containsExactlyInAnyOrder(ErrorCode.values());

        for (ErrorCode code : ErrorCode.values()) {
            RenderedError legacy = renderer.render(LEGACY_PATH, code, "safe message");
            RenderedError versioned = renderer.render(V1_PATH, code, "safe message");
            int expectedStatus = expectedStatuses.get(code);

            assertThat(code.httpStatus()).as("declared status for %s", code).isEqualTo(expectedStatus);
            assertThat(legacy.status()).as("legacy status for %s", code).isEqualTo(expectedStatus);
            assertThat(versioned.status()).as("v1 status for %s", code).isEqualTo(expectedStatus);
            assertThat(legacyCode(legacy)).as("legacy code for %s", code).isEqualTo(code.code());
            assertThat(versioned.body().get("code")).as("v1 code for %s", code).isEqualTo(code.code());
        }
    }

    @ParameterizedTest
    @MethodSource("goldenScenarios")
    void matchesGoldenResponsesForBothPathFamilies(GoldenScenario scenario) throws IOException {
        JsonNode expected = readFixture(scenario.fixture());
        RenderedError legacy = renderer.render(
                scenario.legacyPath(), scenario.code(), scenario.message(), scenario.details());
        RenderedError versioned = renderer.render(
                scenario.v1Path(), scenario.code(), scenario.message(), scenario.details());

        assertThat(legacy.contentType()).isEqualTo("application/json");
        assertThat(versioned.contentType()).isEqualTo("application/problem+json");
        JsonNode actualLegacy = OBJECT_MAPPER.valueToTree(legacy.body());
        JsonNode actualVersioned = OBJECT_MAPPER.valueToTree(versioned.body());
        assertThat(actualLegacy.equals(expected.get("legacy"))).isTrue();
        assertThat(actualVersioned.equals(expected.get("apiV1"))).isTrue();
    }

    @Test
    void selectsVersionedShapeOnlyForTheExactApiV1PathPrefix() {
        assertThat(renderer.render("/api/v1", ErrorCode.INTERNAL_ERROR, "ignored").contentType())
                .isEqualTo("application/problem+json");
        assertThat(renderer.render("/api/v1/orders", ErrorCode.ORDER_NOT_FOUND, "missing").contentType())
                .isEqualTo("application/problem+json");
        assertThat(renderer.render("/api/v10/orders", ErrorCode.ORDER_NOT_FOUND, "missing").contentType())
                .isEqualTo("application/json");
        assertThat(renderer.render("/api/v1ish/orders", ErrorCode.ORDER_NOT_FOUND, "missing").contentType())
                .isEqualTo("application/json");
    }

    @Test
    void omitsEmptyDetailsAndErrorsInsteadOfRenderingNullOrEmptyObjects() {
        RenderedError legacy = renderer.render("/api/orders", ErrorCode.ORDER_NOT_FOUND, "Order not found");
        RenderedError v1Validation = renderer.render("/api/v1/orders", ErrorCode.VALIDATION_ERROR, "Invalid");
        RenderedError v1NotFound = renderer.render("/api/v1/orders", ErrorCode.ORDER_NOT_FOUND, "Order not found");

        assertThat(legacyError(legacy)).doesNotContainKey("details");
        assertThat(v1Validation.body()).doesNotContainKey("errors");
        assertThat(v1NotFound.body()).doesNotContainKey("details");
    }

    @Test
    void internalErrorsDiscardUnsafeDetailsAndProvideARequestId() throws Exception {
        ErrorResponseRenderer fixedIdRenderer = new ErrorResponseRenderer(new IdGenerator(
                Clock.fixed(Instant.parse("2026-12-07T10:15:30Z"), ZoneOffset.UTC)));
        RenderedError legacy = fixedIdRenderer.render(
                "/api/orders", ErrorCode.INTERNAL_ERROR, "SQL password=secret", Map.of("stack", "leak"));
        RenderedError versioned = fixedIdRenderer.render(
                "/api/v1/orders", ErrorCode.INTERNAL_ERROR, "SQL password=secret", Map.of("stack", "leak"));

        assertThat(legacyError(legacy)).containsEntry("message", "Internal server error");
        assertThat(legacyError(legacy)).doesNotContainKey("stack");
        assertThat((String) ((Map<?, ?>) legacyError(legacy).get("details")).get("requestId"))
                .matches("[0-9a-f-]{36}");
        assertThat(versioned.body()).containsEntry("detail", "Internal server error");
        assertThat(versioned.body()).doesNotContainKey("stack");
        assertThat(versioned.body().get("requestId")).isInstanceOf(String.class);
        assertThat(OBJECT_MAPPER.writeValueAsString(legacy.body()))
                .doesNotContain("SQL", "password", "secret", "stack");
        assertThat(OBJECT_MAPPER.writeValueAsString(versioned.body()))
                .doesNotContain("SQL", "password", "secret", "stack");
    }

    @Test
    void validatesInputsAndReturnedBodyAreImmutable() {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("available", 3);
        RenderedError response = renderer.render(LEGACY_PATH, ErrorCode.INSUFFICIENT_STOCK, "Only 3", details);
        details.put("requested", 5);

        assertThat(legacyError(response).get("details")).isEqualTo(Map.of("available", 3));
        assertThatExceptionOfType(UnsupportedOperationException.class)
                .isThrownBy(() -> response.body().put("extra", true));
    }

    private static Stream<GoldenScenario> goldenScenarios() {
        return Stream.of(
                new GoldenScenario(
                        "validation.json",
                        ErrorCode.VALIDATION_ERROR,
                        "Request validation failed",
                        Map.of("name", "must not be blank", "email", "must be a valid email"),
                        "/auth/register",
                        "/api/v1/auth/register"),
                new GoldenScenario(
                        "conflict.json",
                        ErrorCode.INSUFFICIENT_STOCK,
                        "Only 3 left in stock",
                        Map.of("available", 3, "requested", 5),
                        "/api/orders",
                        "/api/v1/orders"),
                new GoldenScenario(
                        "not-owned.json",
                        ErrorCode.ORDER_NOT_FOUND,
                        "Order not found",
                        Map.of(),
                        "/api/orders/019a",
                        "/api/v1/orders/019a"),
                new GoldenScenario(
                        "unauthorized.json",
                        ErrorCode.INVALID_CREDENTIALS,
                        "Email or password is incorrect",
                        Map.of(),
                        "/auth/login",
                        "/api/v1/auth/login"),
                new GoldenScenario(
                        "rate-limited.json",
                        ErrorCode.RATE_LIMITED,
                        "Too many requests",
                        Map.of(),
                        "/auth/login",
                        "/api/v1/auth/login"));
    }

    private static Map<ErrorCode, Integer> documentedStatuses() {
        EnumMap<ErrorCode, Integer> statuses = new EnumMap<>(ErrorCode.class);
        addStatuses(statuses, 400, ErrorCode.INVALID_CODE, ErrorCode.INVALID_RESET_TOKEN,
                ErrorCode.CART_EMPTY, ErrorCode.CANNOT_EDIT, ErrorCode.SHIFT_ALREADY_OPEN,
                ErrorCode.PAYMENT_REQUIRED, ErrorCode.ALREADY_PAID, ErrorCode.SIGNATURE_INVALID,
                ErrorCode.WRONG_PASSWORD, ErrorCode.INVALID_SORT_FIELD, ErrorCode.MISSING_TITLE,
                ErrorCode.INVALID_AMOUNT, ErrorCode.ORDER_VOIDED, ErrorCode.ORDER_REFUNDED,
                ErrorCode.REFUND_LIMIT_EXCEEDED);
        addStatuses(statuses, 401, ErrorCode.INVALID_CREDENTIALS, ErrorCode.INVALID_REFRESH_TOKEN,
                ErrorCode.TOKEN_STALE);
        addStatuses(statuses, 403, ErrorCode.ACCOUNT_INACTIVE, ErrorCode.EMAIL_NOT_VERIFIED,
                ErrorCode.FORBIDDEN);
        addStatuses(statuses, 404, ErrorCode.ORDER_NOT_FOUND, ErrorCode.STORE_NOT_FOUND,
                ErrorCode.PRODUCT_NOT_FOUND, ErrorCode.IMAGE_NOT_FOUND, ErrorCode.CART_ITEM_NOT_FOUND, ErrorCode.ORDER_ITEM_NOT_FOUND,
                ErrorCode.ADDRESS_NOT_FOUND, ErrorCode.USER_NOT_FOUND, ErrorCode.COLLECTION_NOT_FOUND,
                ErrorCode.APPLICATION_NOT_FOUND, ErrorCode.CATEGORY_NOT_FOUND, ErrorCode.WAREHOUSE_NOT_FOUND,
                ErrorCode.REVIEW_NOT_FOUND, ErrorCode.PAYOUT_NOT_FOUND, ErrorCode.NOT_FOUND);
        addStatuses(statuses, 409, ErrorCode.INSUFFICIENT_STOCK, ErrorCode.OUT_OF_STOCK,
                ErrorCode.ILLEGAL_TRANSITION, ErrorCode.ALREADY_IN_STATUS, ErrorCode.ALREADY_APPLIED,
                ErrorCode.ALREADY_REVIEWED,
                ErrorCode.ORDER_NOT_DELIVERED, ErrorCode.PRODUCT_IN_OPEN_ORDERS, ErrorCode.SLUG_TAKEN,
                ErrorCode.EMAIL_IN_USE, ErrorCode.ALREADY_REPLIED, ErrorCode.ORDER_NOT_PAYABLE,
                ErrorCode.CASE_CLOSED, ErrorCode.MEDIA_IN_USE, ErrorCode.UPLOAD_NOT_FOUND, ErrorCode.ADDRESS_LIMIT,
                ErrorCode.NO_PAYOUT_ACCOUNT, ErrorCode.PAYOUT_ACCOUNT_UNVERIFIED, ErrorCode.PAYOUT_IN_PROGRESS,
                ErrorCode.NOTHING_TO_PAY, ErrorCode.PAYOUT_NOT_PENDING, ErrorCode.SLIDE_NOT_SUBMITTED,
                ErrorCode.INVALID_SLIDE_TRANSITION, ErrorCode.SLIDE_NOT_PAYABLE, ErrorCode.DISCOUNT_CODE_TAKEN,
                ErrorCode.ALREADY_REFUNDED, ErrorCode.VOID_NOT_ALLOWED, ErrorCode.REGISTER_NUMBER_TAKEN,
                ErrorCode.PRODUCT_UNAVAILABLE, ErrorCode.KHQR_EXPIRED, ErrorCode.KHQR_NOT_SET_UP);
        addStatuses(statuses, 413, ErrorCode.FILE_TOO_LARGE);
        addStatuses(statuses, 415, ErrorCode.UNSUPPORTED_MEDIA_TYPE);
        addStatuses(statuses, 422, ErrorCode.VALIDATION_ERROR);
        addStatuses(statuses, 423, ErrorCode.ACCOUNT_LOCKED);
        addStatuses(statuses, 429, ErrorCode.RATE_LIMITED);
        addStatuses(statuses, 500, ErrorCode.INTERNAL_ERROR);
        addStatuses(statuses, 502, ErrorCode.PAYWAY_REQUEST_FAILED);
        addStatuses(statuses, 503, ErrorCode.PAYMENT_UNAVAILABLE, ErrorCode.EMAIL_NOT_CONFIGURED,
                ErrorCode.OAUTH_NOT_CONFIGURED, ErrorCode.UPSTREAM_UNAVAILABLE);
        return Map.copyOf(statuses);
    }

    private static void addStatuses(
            Map<ErrorCode, Integer> statuses, int status, ErrorCode... errorCodes) {
        for (ErrorCode errorCode : errorCodes) {
            statuses.put(errorCode, status);
        }
    }

    private static JsonNode readFixture(String fixture) throws IOException {
        String resource = "/golden-errors/" + fixture;
        try (InputStream input = ErrorEnvelopeTest.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IOException("Missing golden error fixture: " + resource);
            }
            return OBJECT_MAPPER.readTree(input);
        }
    }

    private static String legacyCode(RenderedError response) {
        return (String) legacyError(response).get("code");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> legacyError(RenderedError response) {
        return (Map<String, Object>) response.body().get("error");
    }

    private record GoldenScenario(
            String fixture,
            ErrorCode code,
            String message,
            Map<String, ?> details,
            String legacyPath,
            String v1Path) {}
}
