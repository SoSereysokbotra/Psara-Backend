package dev.khmercraft.security.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.khmercraft.common.audit.RequestOrigin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class RequestOriginsTest {

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void theFirstForwardedAddressAndTheUserAgentAreUsed() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.5");
        request.addHeader("X-Forwarded-For", " 203.0.113.7 , 10.0.0.9");
        request.addHeader("User-Agent", "Mozilla/5.0");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        assertThat(RequestOrigins.current()).isEqualTo(new RequestOrigin("203.0.113.7", "Mozilla/5.0"));
    }

    @Test
    void anImplausibleHeaderFallsBackToTheSocketPeer() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.5");
        request.addHeader("X-Forwarded-For", "x".repeat(65));

        assertThat(RequestOrigins.of(request).ip()).isEqualTo("10.0.0.5");
        assertThat(RequestOrigins.of(request).userAgent()).isNull();
    }

    @Test
    void outsideARequestTheOriginIsUnknown() {
        assertThat(RequestOrigins.current()).isEqualTo(RequestOrigin.NONE);
    }
}
