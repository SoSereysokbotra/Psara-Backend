package dev.khmercraft.media.service;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.common.domain.IdGenerator;
import dev.khmercraft.messaging.outbox.Outbox;
import dev.khmercraft.messaging.outbox.OutboxMessage;
import dev.khmercraft.media.domain.MediaAsset;
import dev.khmercraft.media.domain.MediaKind;
import dev.khmercraft.media.domain.MediaStatus;
import dev.khmercraft.media.domain.MediaVariant;
import dev.khmercraft.media.domain.UploadSession;
import dev.khmercraft.media.repo.MediaAssetRepository;
import dev.khmercraft.media.repo.MediaVariantRepository;
import dev.khmercraft.media.repo.UploadSessionRepository;
import dev.khmercraft.media.service.ImageProcessor.ProcessedImage;
import dev.khmercraft.media.service.ImageProcessor.ProcessedVariant;
import dev.khmercraft.security.CurrentUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Media upload presign, validation/variant processing, delete guard, and legacy data-URI import. */
@Service
public class MediaService {

    private static final int PRESIGN_TTL_SECONDS = 900;

    private final MediaAssetRepository assets;
    private final MediaVariantRepository variants;
    private final UploadSessionRepository sessions;
    private final S3StorageClient storage;
    private final ImageProcessor imageProcessor;
    private final IdGenerator ids;
    private final Clock clock;
    private final Outbox outbox;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readTransaction;

    public MediaService(
            MediaAssetRepository assets,
            MediaVariantRepository variants,
            UploadSessionRepository sessions,
            S3StorageClient storage,
            ImageProcessor imageProcessor,
            IdGenerator ids,
            Clock clock,
            Outbox outbox,
            PlatformTransactionManager transactionManager) {
        this.assets = assets;
        this.variants = variants;
        this.sessions = sessions;
        this.storage = storage;
        this.imageProcessor = imageProcessor;
        this.ids = ids;
        this.clock = clock;
        this.outbox = outbox;
        this.transaction = new TransactionTemplate(transactionManager);
        this.readTransaction = new TransactionTemplate(transactionManager);
        this.readTransaction.setReadOnly(true);
    }

    public record PresignResult(UUID mediaId, String uploadUrl, Map<String, String> headers, Instant expiresAt) {
    }

    public record MediaView(MediaAsset asset, Map<String, String> variants) {
    }

    public PresignResult presign(
            CurrentUser caller, String filename, String contentType, long byteSize, MediaKind kind) {
        MediaKind resolvedKind = kind != null ? kind : MediaKind.IMAGE;
        imageProcessor.validatePresign(filename, contentType, byteSize, resolvedKind);

        UUID mediaId = ids.nextId();
        String storageKey = "uploads/" + caller.id() + "/" + mediaId + extensionFor(contentType);
        String uploadUrl = storage.presignPut(storageKey, contentType, PRESIGN_TTL_SECONDS);
        Instant now = clock.instant();
        Instant expiresAt = now.plus(Duration.ofSeconds(PRESIGN_TTL_SECONDS));

        transaction.executeWithoutResult(tx -> {
            MediaAsset asset = new MediaAsset();
            asset.setId(mediaId);
            asset.setOwnerUserId(caller.id());
            asset.setKind(resolvedKind);
            asset.setStatus(MediaStatus.PENDING);
            asset.setOriginalFilename(filename);
            asset.setContentType(contentType);
            asset.setByteSize(byteSize);
            asset.setChecksumSha256(S3StorageClient.sha256Hex(new byte[0]));
            asset.setStorageKey(storageKey);
            asset.setCreatedAt(now);
            assets.save(asset);

            UploadSession session = new UploadSession();
            session.setId(ids.nextId());
            session.setMediaId(mediaId);
            session.setPresignedUrl(uploadUrl);
            session.setExpiresAt(expiresAt);
            sessions.save(session);
        });

        return new PresignResult(mediaId, uploadUrl, Map.of("Content-Type", contentType), expiresAt);
    }

    public MediaView complete(CurrentUser caller, UUID mediaId) {
        MediaAsset asset = readTransaction.execute(tx -> assets.findById(mediaId)
                .filter(a -> a.getStatus() != MediaStatus.DELETED)
                .orElseThrow(() -> new PlatformException(ErrorCode.IMAGE_NOT_FOUND, "Media not found")));
        if (!caller.hasRole("ADMIN") && !caller.id().equals(asset.getOwnerUserId())) {
            throw new PlatformException(ErrorCode.IMAGE_NOT_FOUND, "Media not found");
        }
        if (asset.getStatus() == MediaStatus.READY) {
            return loadView(asset);
        }

        byte[] raw = storage.getObject(asset.getStorageKey())
                .orElseThrow(() -> new PlatformException(ErrorCode.UPLOAD_NOT_FOUND, "Uploaded object not found"));
        ProcessedImage processed = imageProcessor.process(raw, asset.getContentType(), asset.getKind());
        String checksum = S3StorageClient.sha256Hex(raw);

        for (ProcessedVariant pv : processed.variants().values()) {
            String variantKey = "media/" + mediaId + "/" + pv.name() + extensionFor(pv.contentType());
            storage.putObject(variantKey, pv.bytes(), pv.contentType());
        }

        return Objects.requireNonNull(transaction.execute(tx -> {
            MediaAsset locked = assets.findByIdForUpdate(mediaId)
                    .orElseThrow(() -> new PlatformException(ErrorCode.IMAGE_NOT_FOUND, "Media not found"));
            Instant now = clock.instant();
            locked.setByteSize(raw.length);
            locked.setChecksumSha256(checksum);
            locked.setWidth(processed.width() > 0 ? processed.width() : null);
            locked.setHeight(processed.height() > 0 ? processed.height() : null);
            locked.setStatus(MediaStatus.READY);

            String primaryUrl = storage.cdnUrl(locked.getStorageKey());
            Map<String, String> variantUrls = new LinkedHashMap<>();
            for (ProcessedVariant pv : processed.variants().values()) {
                String variantKey = "media/" + mediaId + "/" + pv.name() + extensionFor(pv.contentType());
                String cdnUrl = storage.cdnUrl(variantKey);
                MediaVariant mv = new MediaVariant();
                mv.setId(ids.nextId());
                mv.setMediaId(mediaId);
                mv.setName(pv.name());
                mv.setStorageKey(variantKey);
                mv.setCdnUrl(cdnUrl);
                mv.setWidth(pv.width());
                mv.setHeight(pv.height());
                mv.setByteSize((long) pv.bytes().length);
                variants.save(mv);
                variantUrls.put(pv.name(), cdnUrl);
                if ("full".equals(pv.name())) {
                    primaryUrl = cdnUrl;
                }
            }
            locked.setCdnUrl(primaryUrl);
            sessions.findByMediaId(mediaId).ifPresent(s -> s.setCompletedAt(now));

            outbox.append(new OutboxMessage(
                    "media",
                    mediaId,
                    "media.ready.v1",
                    Map.of(
                            "mediaId", mediaId,
                            "ownerId", locked.getOwnerUserId(),
                            "url", primaryUrl,
                            "variants", variantUrls),
                    "media:" + mediaId + ":ready"));

            return new MediaView(locked, variantUrls);
        }));
    }

    /** Stores a legacy data URI as {@code kind}; PDF is accepted only for {@code DOCUMENT} (BUG-042). */
    public MediaView importFromDataUri(UUID ownerUserId, String dataUri, MediaKind kind) {
        if (dataUri == null || !dataUri.startsWith("data:")) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid data URI");
        }
        int comma = dataUri.indexOf(',');
        if (comma < 0) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid data URI");
        }
        String header = dataUri.substring(5, comma);
        if (!header.endsWith(";base64")) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Only base64 data URIs are supported");
        }
        String contentType = header.substring(0, header.length() - ";base64".length());
        byte[] raw = Base64.getDecoder().decode(dataUri.substring(comma + 1));
        ProcessedImage processed = imageProcessor.process(raw, contentType, kind);

        UUID mediaId = ids.nextId();
        String storageKey = "media/" + mediaId + "/original" + extensionFor(contentType);
        storage.putObject(storageKey, raw, contentType);
        for (ProcessedVariant pv : processed.variants().values()) {
            String variantKey = "media/" + mediaId + "/" + pv.name() + extensionFor(pv.contentType());
            storage.putObject(variantKey, pv.bytes(), pv.contentType());
        }

        return Objects.requireNonNull(transaction.execute(tx -> {
            Instant now = clock.instant();
            MediaAsset asset = new MediaAsset();
            asset.setId(mediaId);
            asset.setOwnerUserId(ownerUserId);
            asset.setKind(kind);
            asset.setStatus(MediaStatus.READY);
            asset.setContentType(contentType);
            asset.setByteSize(raw.length);
            asset.setChecksumSha256(S3StorageClient.sha256Hex(raw));
            asset.setStorageKey(storageKey);
            asset.setWidth(processed.width());
            asset.setHeight(processed.height());
            asset.setCreatedAt(now);
            assets.saveAndFlush(asset);

            String primaryUrl = storage.cdnUrl(storageKey);
            Map<String, String> variantUrls = new LinkedHashMap<>();
            for (ProcessedVariant pv : processed.variants().values()) {
                String variantKey = "media/" + mediaId + "/" + pv.name() + extensionFor(pv.contentType());
                String cdnUrl = storage.cdnUrl(variantKey);
                MediaVariant mv = new MediaVariant();
                mv.setId(ids.nextId());
                mv.setMediaId(mediaId);
                mv.setName(pv.name());
                mv.setStorageKey(variantKey);
                mv.setCdnUrl(cdnUrl);
                mv.setWidth(pv.width());
                mv.setHeight(pv.height());
                mv.setByteSize((long) pv.bytes().length);
                variants.save(mv);
                variantUrls.put(pv.name(), cdnUrl);
                if ("full".equals(pv.name())) {
                    primaryUrl = cdnUrl;
                }
            }
            asset.setCdnUrl(primaryUrl);

            outbox.append(new OutboxMessage(
                    "media",
                    mediaId,
                    "media.ready.v1",
                    Map.of(
                            "mediaId", mediaId,
                            "ownerId", ownerUserId,
                            "url", primaryUrl,
                            "variants", variantUrls),
                    "media:" + mediaId + ":ready"));
            return new MediaView(asset, variantUrls);
        }));
    }

    public MediaView get(UUID mediaId) {
        return Objects.requireNonNull(readTransaction.execute(tx -> {
            MediaAsset asset = assets.findById(mediaId)
                    .filter(a -> a.getStatus() != MediaStatus.DELETED)
                    .orElseThrow(() -> new PlatformException(ErrorCode.IMAGE_NOT_FOUND, "Media not found"));
            return loadView(asset);
        }));
    }

    public void delete(CurrentUser caller, UUID mediaId) {
        List<String> keysToDelete = Objects.requireNonNull(transaction.execute(tx -> {
            MediaAsset asset = assets.findByIdForUpdate(mediaId)
                    .filter(a -> a.getStatus() != MediaStatus.DELETED)
                    .orElseThrow(() -> new PlatformException(ErrorCode.IMAGE_NOT_FOUND, "Media not found"));
            if (!caller.hasRole("ADMIN") && !caller.id().equals(asset.getOwnerUserId())) {
                throw new PlatformException(ErrorCode.IMAGE_NOT_FOUND, "Media not found");
            }
            if (asset.isInUse()) {
                throw new PlatformException(ErrorCode.MEDIA_IN_USE, "Media is currently referenced");
            }
            asset.setStatus(MediaStatus.DELETED);
            asset.setDeletedAt(clock.instant());
            List<String> keys = new java.util.ArrayList<>();
            keys.add(asset.getStorageKey());
            variants.findByMediaId(mediaId).forEach(v -> keys.add(v.getStorageKey()));
            return keys;
        }));
        for (String key : keysToDelete) {
            storage.deleteObject(key);
        }
    }

    private MediaView loadView(MediaAsset asset) {
        Map<String, String> variantMap = new LinkedHashMap<>();
        for (MediaVariant v : variants.findByMediaId(asset.getId())) {
            variantMap.put(v.getName(), v.getCdnUrl());
        }
        return new MediaView(asset, variantMap);
    }

    private static String extensionFor(String contentType) {
        if (contentType == null) {
            return ".bin";
        }
        return switch (contentType.toLowerCase(java.util.Locale.ROOT)) {
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            case "application/pdf" -> ".pdf";
            default -> ".bin";
        };
    }
}
