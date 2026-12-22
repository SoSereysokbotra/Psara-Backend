package dev.khmercraft.media.api;

import dev.khmercraft.common.api.error.PlatformException;
import dev.khmercraft.common.domain.ErrorCode;
import dev.khmercraft.media.api.MediaController.MediaResponse;
import dev.khmercraft.media.domain.MediaKind;
import dev.khmercraft.media.service.MediaService;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Internal media endpoints for catalog/store write checks and legacy base64 migration (§20.17, P7-T4). */
@Hidden
@RestController
public class InternalMediaController {

    private final MediaService mediaService;

    public InternalMediaController(MediaService mediaService) {
        this.mediaService = mediaService;
    }

    /**
     * {@code kind} says what the caller expects: {@code IMAGE} (the default) takes JPEG, PNG and WebP only;
     * {@code DOCUMENT} also takes PDF, for payout receipts (BUG-042).
     */
    public record FromDataUriRequest(@NotNull UUID ownerUserId, @NotBlank String dataUri, String kind) {
    }

    @GetMapping("/internal/media/{id}")
    public MediaResponse get(@PathVariable UUID id) {
        return MediaResponse.from(mediaService.get(id));
    }

    @PostMapping("/internal/media/from-data-uri")
    public MediaResponse fromDataUri(@Valid @RequestBody FromDataUriRequest request) {
        return MediaResponse.from(mediaService.importFromDataUri(request.ownerUserId(), request.dataUri(),
                kindOf(request.kind())));
    }

    private static MediaKind kindOf(String kind) {
        if (kind == null || kind.isBlank()) {
            return MediaKind.IMAGE;
        }
        try {
            return MediaKind.valueOf(kind.trim());
        } catch (IllegalArgumentException unknown) {
            throw new PlatformException(ErrorCode.VALIDATION_ERROR, "Invalid media kind",
                    Map.of("kind", "must be IMAGE or DOCUMENT"));
        }
    }
}
