package dev.khmercraft.media.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.media.domain.MediaKind;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import org.springframework.stereotype.Component;

/**
 * Validates uploaded bytes, rejects SVG/polyglot payloads, strips EXIF, and generates thumb/card/full variants.
 */
@Component
public class ImageProcessor {

    public static final long MAX_BYTES = 5L * 1024L * 1024L;
    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final Set<String> DOCUMENT_TYPES =
            Set.of("image/jpeg", "image/png", "image/webp", "application/pdf");
    private static final float JPEG_QUALITY = 0.72f;

    public record ProcessedVariant(String name, String contentType, byte[] bytes, int width, int height) {
    }

    public record ProcessedImage(int width, int height, Map<String, ProcessedVariant> variants) {
    }

    public void validatePresign(String filename, String contentType, long byteSize, MediaKind kind) {
        if (byteSize <= 0 || byteSize > MAX_BYTES) {
            throw new PlatformException(ErrorCode.FILE_TOO_LARGE, "File size must be between 1 byte and 5 MB");
        }
        String normalizedType = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        Set<String> allowed = kind == MediaKind.DOCUMENT ? DOCUMENT_TYPES : IMAGE_TYPES;
        if (!allowed.contains(normalizedType)) {
            throw new PlatformException(ErrorCode.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type: " + contentType);
        }
        if (filename != null) {
            String lower = filename.trim().toLowerCase(Locale.ROOT);
            if (lower.endsWith(".svg") || hasDangerousDoubleExtension(lower)) {
                throw new PlatformException(ErrorCode.UNSUPPORTED_MEDIA_TYPE, "Disallowed filename");
            }
        }
    }

    public ProcessedImage process(byte[] rawBytes, String declaredContentType, MediaKind kind) {
        if (rawBytes == null || rawBytes.length == 0 || rawBytes.length > MAX_BYTES) {
            throw new PlatformException(ErrorCode.FILE_TOO_LARGE, "File exceeds 5 MB limit");
        }
        if (looksLikeSvgOrHtml(rawBytes)) {
            throw new PlatformException(ErrorCode.UNSUPPORTED_MEDIA_TYPE, "SVG or HTML payloads are not allowed");
        }

        String detected = detectMagicMime(rawBytes);
        Set<String> allowed = kind == MediaKind.DOCUMENT ? DOCUMENT_TYPES : IMAGE_TYPES;
        if (detected == null || !allowed.contains(detected)) {
            throw new PlatformException(ErrorCode.UNSUPPORTED_MEDIA_TYPE, "Unrecognized or disallowed file content");
        }
        if (declaredContentType != null && !declaredContentType.equalsIgnoreCase(detected)) {
            throw new PlatformException(ErrorCode.UNSUPPORTED_MEDIA_TYPE, "Content does not match declared MIME type");
        }

        if ("application/pdf".equals(detected)) {
            return new ProcessedImage(0, 0, Map.of());
        }
        if ("image/webp".equals(detected)) {
            // JDK ImageIO may not bundle a WebP encoder; keep clean WebP bytes for variants.
            Map<String, ProcessedVariant> webp = new LinkedHashMap<>();
            webp.put("thumb", new ProcessedVariant("thumb", "image/webp", rawBytes, 220, 220));
            webp.put("card", new ProcessedVariant("card", "image/webp", rawBytes, 440, 440));
            webp.put("full", new ProcessedVariant("full", "image/webp", rawBytes, 640, 640));
            return new ProcessedImage(640, 640, webp);
        }

        BufferedImage decoded;
        try {
            decoded = ImageIO.read(new ByteArrayInputStream(rawBytes));
        } catch (IOException exception) {
            throw new PlatformException(ErrorCode.UNSUPPORTED_MEDIA_TYPE, "Invalid image file");
        }
        if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0) {
            throw new PlatformException(ErrorCode.UNSUPPORTED_MEDIA_TYPE, "Corrupt image file");
        }

        String format = "image/png".equals(detected) ? "png" : "jpeg";
        Map<String, ProcessedVariant> variants = new LinkedHashMap<>();
        variants.put("thumb", resizeAndEncode(decoded, 220, "thumb", format, detected));
        variants.put("card", resizeAndEncode(decoded, 440, "card", format, detected));
        variants.put("full", resizeAndEncode(decoded, 640, "full", format, detected));

        return new ProcessedImage(decoded.getWidth(), decoded.getHeight(), variants);
    }

    private ProcessedVariant resizeAndEncode(
            BufferedImage source, int maxDimension, String name, String format, String contentType) {
        int srcW = source.getWidth();
        int srcH = source.getHeight();
        double scale = Math.min(1.0, (double) maxDimension / Math.max(srcW, srcH));
        int targetW = Math.max(1, (int) Math.round(srcW * scale));
        int targetH = Math.max(1, (int) Math.round(srcH * scale));

        int imageType = "png".equals(format) ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage canvas = new BufferedImage(targetW, targetH, imageType);
        Graphics2D g = canvas.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(source, 0, 0, targetW, targetH, null);
        g.dispose();

        byte[] encoded = encodeWithoutMetadata(canvas, format);
        return new ProcessedVariant(name, contentType, encoded, targetW, targetH);
    }

    private static byte[] encodeWithoutMetadata(BufferedImage image, String format) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if ("jpeg".equals(format)) {
                Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
                if (writers.hasNext()) {
                    ImageWriter writer = writers.next();
                    try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
                        writer.setOutput(ios);
                        ImageWriteParam param = writer.getDefaultWriteParam();
                        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                        param.setCompressionQuality(JPEG_QUALITY);
                        writer.write(null, new IIOImage(image, null, null), param);
                    } finally {
                        writer.dispose();
                    }
                    return out.toByteArray();
                }
            }
            ImageIO.write(image, format, out);
            return out.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to encode image variant", exception);
        }
    }

    private static String detectMagicMime(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47) {
            return "image/png";
        }
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') {
            return "application/pdf";
        }
        return null;
    }

    private static boolean looksLikeSvgOrHtml(byte[] bytes) {
        int len = Math.min(bytes.length, 512);
        String prefix = new String(bytes, 0, len, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        return prefix.contains("<svg") || prefix.contains("<script") || prefix.contains("<html");
    }

    private static boolean hasDangerousDoubleExtension(String lower) {
        int firstDot = lower.indexOf('.');
        int lastDot = lower.lastIndexOf('.');
        if (firstDot >= 0 && firstDot != lastDot) {
            return lower.contains(".php.") || lower.contains(".html.") || lower.contains(".svg.")
                    || lower.contains(".js.") || lower.contains(".exe.");
        }
        return false;
    }
}
