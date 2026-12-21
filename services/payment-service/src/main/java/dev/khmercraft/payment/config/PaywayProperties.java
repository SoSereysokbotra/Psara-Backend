package dev.khmercraft.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "khmercraft.payment.payway")
public record PaywayProperties(
        boolean enabled,
        String baseUrl,
        String merchantId,
        String apiKey,
        String callbackUrl,
        String webSuccessUrl,
        String webCancelUrl) {

    public PaywayProperties {
        if (enabled && (merchantId == null || merchantId.isBlank() || apiKey == null || apiKey.isBlank())) {
            throw new IllegalStateException(
                    "PAYWAY_MERCHANT_ID and PAYWAY_API_KEY must be configured when PAYWAY_ENABLED=true");
        }
    }
}
