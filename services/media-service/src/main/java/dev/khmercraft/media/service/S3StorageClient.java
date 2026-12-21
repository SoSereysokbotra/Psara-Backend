package dev.khmercraft.media.service;

import dev.khmercraft.media.config.MediaProperties;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** Lightweight S3/MinIO HTTP + AWS SigV4 client using JDK HttpClient. */
@Component
public class S3StorageClient {

    private static final DateTimeFormatter AMZ_DATE =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final MediaProperties properties;
    private final Clock clock;
    private final HttpClient httpClient;

    public S3StorageClient(MediaProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
    }

    public String presignPut(String key, String contentType, int expiresSeconds) {
        Instant now = clock.instant();
        String amzDate = AMZ_DATE.format(now);
        String dateStamp = DATE_STAMP.format(now);
        String credentialScope = dateStamp + "/" + properties.s3Region() + "/s3/aws4_request";
        String credential = properties.s3AccessKey() + "/" + credentialScope;

        URI endpoint = URI.create(stripTrailingSlash(properties.s3Endpoint()));
        String host = hostHeader(endpoint);
        String path = "/" + properties.s3Bucket() + "/" + encodePath(key);

        String query = "X-Amz-Algorithm=AWS4-HMAC-SHA256"
                + "&X-Amz-Credential=" + urlEncode(credential)
                + "&X-Amz-Date=" + amzDate
                + "&X-Amz-Expires=" + expiresSeconds
                + "&X-Amz-SignedHeaders=content-type%3Bhost";

        String canonicalHeaders = "content-type:" + contentType + "\nhost:" + host + "\n";
        String canonicalRequest = "PUT\n" + path + "\n" + query + "\n" + canonicalHeaders
                + "\ncontent-type;host\nUNSIGNED-PAYLOAD";
        String stringToSign = "AWS4-HMAC-SHA256\n" + amzDate + "\n" + credentialScope
                + "\n" + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
        byte[] signingKey = getSignatureKey(properties.s3SecretKey(), dateStamp, properties.s3Region(), "s3");
        String signature = HexFormat.of().formatHex(hmacSha256(signingKey, stringToSign));

        return stripTrailingSlash(properties.s3Endpoint()) + path + "?" + query + "&X-Amz-Signature=" + signature;
    }

    public void putObject(String key, byte[] bytes, String contentType) {
        URI uri = objectUri(key);
        Instant now = clock.instant();
        String payloadHash = sha256Hex(bytes);
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(TIMEOUT)
                .header("Content-Type", contentType)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes));
        signHeaders(builder, "PUT", uri, payloadHash, now);
        try {
            HttpResponse<byte[]> resp = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("S3 PUT failed with status " + resp.statusCode());
            }
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("S3 PUT failed for key " + key, exception);
        }
    }

    public Optional<byte[]> getObject(String key) {
        URI uri = objectUri(key);
        Instant now = clock.instant();
        String payloadHash = sha256Hex(new byte[0]);
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET();
        signHeaders(builder, "GET", uri, payloadHash, now);
        try {
            HttpResponse<byte[]> resp = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() == 404) {
                return Optional.empty();
            }
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("S3 GET failed with status " + resp.statusCode());
            }
            return Optional.of(resp.body());
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("S3 GET failed for key " + key, exception);
        }
    }

    public void deleteObject(String key) {
        URI uri = objectUri(key);
        Instant now = clock.instant();
        String payloadHash = sha256Hex(new byte[0]);
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(TIMEOUT).DELETE();
        signHeaders(builder, "DELETE", uri, payloadHash, now);
        try {
            HttpResponse<Void> resp = httpClient.send(builder.build(), HttpResponse.BodyHandlers.discarding());
            if (resp.statusCode() >= 400 && resp.statusCode() != 404) {
                throw new IllegalStateException("S3 DELETE failed with status " + resp.statusCode());
            }
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("S3 DELETE failed for key " + key, exception);
        }
    }

    public String cdnUrl(String key) {
        return stripTrailingSlash(properties.cdnBaseUrl()) + "/" + key;
    }

    private URI objectUri(String key) {
        return URI.create(stripTrailingSlash(properties.s3Endpoint()) + "/" + properties.s3Bucket()
                + "/" + encodePath(key));
    }

    private void signHeaders(
            HttpRequest.Builder builder, String method, URI uri, String payloadHash, Instant now) {
        String amzDate = AMZ_DATE.format(now);
        String dateStamp = DATE_STAMP.format(now);
        String host = hostHeader(uri);
        String credentialScope = dateStamp + "/" + properties.s3Region() + "/s3/aws4_request";

        String canonicalHeaders = "host:" + host + "\n"
                + "x-amz-content-sha256:" + payloadHash + "\n"
                + "x-amz-date:" + amzDate + "\n";
        String signedHeaders = "host;x-amz-content-sha256;x-amz-date";
        String canonicalRequest = method + "\n" + uri.getRawPath() + "\n\n"
                + canonicalHeaders + "\n" + signedHeaders + "\n" + payloadHash;
        String stringToSign = "AWS4-HMAC-SHA256\n" + amzDate + "\n" + credentialScope
                + "\n" + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
        byte[] signingKey = getSignatureKey(properties.s3SecretKey(), dateStamp, properties.s3Region(), "s3");
        String signature = HexFormat.of().formatHex(hmacSha256(signingKey, stringToSign));
        String authorization = "AWS4-HMAC-SHA256 Credential=" + properties.s3AccessKey() + "/" + credentialScope
                + ", SignedHeaders=" + signedHeaders + ", Signature=" + signature;

        builder.header("x-amz-date", amzDate);
        builder.header("x-amz-content-sha256", payloadHash);
        builder.header("Authorization", authorization);
    }

    public static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("SHA-256 not available", exception);
        }
    }

    private static byte[] getSignatureKey(String secretKey, String dateStamp, String region, String service) {
        byte[] kSecret = ("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8);
        byte[] kDate = hmacSha256(kSecret, dateStamp);
        byte[] kRegion = hmacSha256(kDate, region);
        byte[] kService = hmacSha256(kRegion, service);
        return hmacSha256(kService, "aws4_request");
    }

    private static byte[] hmacSha256(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HmacSHA256 failed", exception);
        }
    }

    private static String hostHeader(URI uri) {
        return uri.getPort() > 0 ? uri.getHost() + ":" + uri.getPort() : uri.getHost();
    }

    private static String stripTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private static String encodePath(String key) {
        String[] parts = key.split("/");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                out.append('/');
            }
            out.append(urlEncode(parts[i]));
        }
        return out.toString();
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
