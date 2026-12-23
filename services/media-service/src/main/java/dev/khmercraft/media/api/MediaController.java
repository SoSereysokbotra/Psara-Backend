package dev.khmercraft.media.api;

import dev.khmercraft.media.domain.MediaAsset;
import dev.khmercraft.media.domain.MediaKind;
import dev.khmercraft.media.domain.MediaStatus;
import dev.khmercraft.media.service.MediaService;
import dev.khmercraft.media.service.MediaService.MediaView;
import dev.khmercraft.media.service.MediaService.PresignResult;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Media")
@RestController
public class MediaController {

    private final MediaService mediaService;

    public MediaController(MediaService mediaService) {
        this.mediaService = mediaService;
    }

    public record PresignRequest(
            @NotBlank @Size(max = 255) String filename,
            @NotBlank @Size(max = 100) String contentType,
            @Min(1) long byteSize,
            MediaKind kind) {
    }

    public record MediaResponse(
            UUID id,
            MediaKind kind,
            MediaStatus status,
            String contentType,
            long byteSize,
            Integer width,
            Integer height,
            String url,
            Map<String, String> variants) {

        public MediaResponse {
            variants = Map.copyOf(variants);
        }

        static MediaResponse from(MediaView view) {
            MediaAsset asset = view.asset();
            return new MediaResponse(
                    asset.getId(),
                    asset.getKind(),
                    asset.getStatus(),
                    asset.getContentType(),
                    asset.getByteSize(),
                    asset.getWidth(),
                    asset.getHeight(),
                    asset.getCdnUrl(),
                    view.variants());
        }
    }

    public record MediaEnvelope(MediaResponse media) {
    }

    @Operation(summary = "Create a presigned S3/MinIO upload URL", operationId = "presign")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping("/api/media/presign")
    public PresignResult presign(
            @Parameter(hidden = true) CurrentUser caller,
            @Valid @RequestBody PresignRequest request) {
        return mediaService.presign(
                caller, request.filename(), request.contentType(), request.byteSize(), request.kind());
    }

    @Operation(summary = "Create a presigned S3/MinIO upload URL", operationId = "presignV1")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping("/api/v1/media/presign")
    public PresignResult presignV1(
            @Parameter(hidden = true) CurrentUser caller,
            @Valid @RequestBody PresignRequest request) {
        return presign(caller, request);
    }

    @Operation(summary = "Validate uploaded object, strip EXIF, generate variants, and mark READY")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping({"/api/media/{id}/complete", "/api/v1/media/{id}/complete"})
    public MediaEnvelope complete(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID id) {
        return new MediaEnvelope(MediaResponse.from(mediaService.complete(caller, id)));
    }

    @Operation(summary = "Get media metadata and variant URLs", security = {})
    @GetMapping({"/api/media/{id}", "/api/v1/media/{id}"})
    public MediaEnvelope get(@PathVariable UUID id) {
        return new MediaEnvelope(MediaResponse.from(mediaService.get(id)));
    }

    @Operation(summary = "Delete media asset (409 MEDIA_IN_USE if referenced)")
    @SecurityRequirement(name = "bearerAuth")
    @DeleteMapping({"/api/media/{id}", "/api/v1/media/{id}"})
    public ResponseEntity<Void> delete(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable UUID id) {
        mediaService.delete(caller, id);
        return ResponseEntity.noContent().build();
    }
}
