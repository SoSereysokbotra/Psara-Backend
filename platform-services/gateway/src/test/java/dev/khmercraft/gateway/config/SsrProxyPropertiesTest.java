package dev.khmercraft.gateway.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class SsrProxyPropertiesTest {

    @Test
    void disabledSsrForwardingAllowsEmptyConfig() {
        assertThatCode(() -> new SsrProxyProperties(
                false, List.of(), "", "X-Psara-Client-IP", "X-Psara-Proxy-Secret"))
                .doesNotThrowAnyException();
    }

    @Test
    void enabledSsrForwardingFailsStartupWithoutTrustedIpsOrSecret() {
        assertThatThrownBy(() -> new SsrProxyProperties(
                true, List.of(), "secret", "X-Psara-Client-IP", "X-Psara-Proxy-Secret"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("trusted-ips");

        assertThatThrownBy(() -> new SsrProxyProperties(
                true, List.of("nextjs.internal"), "secret", "X-Psara-Client-IP", "X-Psara-Proxy-Secret"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("literal IP");

        assertThatThrownBy(() -> new SsrProxyProperties(
                true, List.of("127.0.0.1"), "  ", "X-Psara-Client-IP", "X-Psara-Proxy-Secret"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("secret");
    }

    @Test
    void enabledSsrForwardingAcceptsLiteralIpAndSecret() {
        SsrProxyProperties props = new SsrProxyProperties(
                true, List.of(" 127.0.0.1 "), "my-secret", "X-Psara-Client-IP", "X-Psara-Proxy-Secret");
        assertThatCode(() -> props.trustedIps().contains("127.0.0.1")).doesNotThrowAnyException();
    }
}
