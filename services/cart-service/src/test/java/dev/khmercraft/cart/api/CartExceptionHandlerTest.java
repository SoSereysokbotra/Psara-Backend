package dev.khmercraft.cart.api;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.common.domain.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.bind.MethodArgumentNotValidException;

class CartExceptionHandlerTest {

    private final CartExceptionHandler handler = new CartExceptionHandler();

    @Test
    void beanValidationProducesAStable422Envelope() {
        BeanPropertyBindingResult binding = new BeanPropertyBindingResult(
                new UpdateCartItemRequest(0), "request");
        binding.rejectValue("quantity", "Min", "must be greater than or equal to 1");
        MethodArgumentNotValidException exception = new MethodArgumentNotValidException(null, binding);

        var response = handler.handleInvalidBody(exception, request("/api/cart/items/1"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody()).containsEntry("error",
                Map.of("code", ErrorCode.VALIDATION_ERROR.code(),
                        "message", "Validation failed",
                        "details", Map.of("quantity", "must be greater than or equal to 1")));
    }

    @Test
    void unknownJsonFieldsProduceAStable422Envelope() {
        var response = handler.handleUnreadableBody(request("/api/cart/items"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(response.getBody()).containsEntry("error",
                Map.of("code", ErrorCode.VALIDATION_ERROR.code(), "message", "Malformed request body"));
    }

    private static HttpServletRequest request(String path) {
        return new MockHttpServletRequest("POST", path);
    }
}
