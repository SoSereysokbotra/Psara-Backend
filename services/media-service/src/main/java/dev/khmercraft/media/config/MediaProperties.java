package dev.khmercraft.media.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "khmercraft.media")
public record MediaProperties(
        String s3Endpoint,
        String s3Bucket,
        String s3Region,
        String s3AccessKey,
        String s3SecretKey,
        String cdnBaseUrl) {
}
