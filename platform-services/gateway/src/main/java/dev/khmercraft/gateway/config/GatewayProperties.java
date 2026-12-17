package dev.khmercraft.gateway.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "khmercraft.gateway")
public class GatewayProperties {

    private List<String> allowedOrigins = new ArrayList<>(List.of("http://localhost:4200", "http://localhost:3000"));
    private boolean trustProxy;
    private int globalRateLimit = 300;
    private Duration globalRateWindow = Duration.ofMinutes(15);
    private int fallbackRateLimit = 20;
    private Duration fallbackRateWindow = Duration.ofMinutes(1);

    public List<String> getAllowedOrigins() {
        return allowedOrigins;
    }

    public void setAllowedOrigins(List<String> allowedOrigins) {
        this.allowedOrigins = List.copyOf(allowedOrigins);
    }

    public boolean isTrustProxy() {
        return trustProxy;
    }

    public void setTrustProxy(boolean trustProxy) {
        this.trustProxy = trustProxy;
    }

    public int getGlobalRateLimit() {
        return globalRateLimit;
    }

    public void setGlobalRateLimit(int globalRateLimit) {
        this.globalRateLimit = globalRateLimit;
    }

    public Duration getGlobalRateWindow() {
        return globalRateWindow;
    }

    public void setGlobalRateWindow(Duration globalRateWindow) {
        this.globalRateWindow = globalRateWindow;
    }

    public int getFallbackRateLimit() {
        return fallbackRateLimit;
    }

    public void setFallbackRateLimit(int fallbackRateLimit) {
        this.fallbackRateLimit = fallbackRateLimit;
    }

    public Duration getFallbackRateWindow() {
        return fallbackRateWindow;
    }

    public void setFallbackRateWindow(Duration fallbackRateWindow) {
        this.fallbackRateWindow = fallbackRateWindow;
    }
}
