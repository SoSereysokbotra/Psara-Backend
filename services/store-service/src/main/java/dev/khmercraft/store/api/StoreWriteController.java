package dev.khmercraft.store.api;

import dev.khmercraft.security.CurrentUser;
import dev.khmercraft.security.web.RequestOrigins;
import dev.khmercraft.store.service.StoreWriteService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Store creation and profile mutations (spec §20.7, P7-T11). */
@Tag(name = "Stores")
@SecurityRequirement(name = "bearerAuth")
@RestController
public class StoreWriteController {

    private final StoreWriteService writer;

    public StoreWriteController(StoreWriteService writer) {
        this.writer = writer;
    }

    public record CreateStoreResponse(OwnerStoreResponse store, boolean roleChanged, String pendingPlan) {
    }

    @Operation(summary = "Create the caller's store")
    @PostMapping({"/api/sellers/my-stores", "/api/v1/sellers/my-stores"})
    @ResponseStatus(HttpStatus.CREATED)
    public CreateStoreResponse create(
            @Parameter(hidden = true) CurrentUser caller,
            @RequestBody StoreWriteService.CreateStoreCommand request,
            HttpServletRequest httpRequest,
            HttpServletResponse response) {
        StoreWriteService.CreateStoreResult result = writer.createStore(caller.id(), request,
                RequestOrigins.of(httpRequest));
        if (result.roleChanged()) {
            for (String cookie : result.setCookies()) {
                response.addHeader(HttpHeaders.SET_COOKIE, cookie);
            }
        }
        return new CreateStoreResponse(
                OwnerStoreResponse.from(result.store()), result.roleChanged(), result.pendingPlan());
    }

    @Operation(summary = "Update the caller's store profile")
    @PutMapping({"/api/sellers/my-stores/{storeId}/profile", "/api/v1/sellers/my-stores/{storeId}/profile"})
    public OwnerStoreResponse updateProfile(
            @Parameter(hidden = true) CurrentUser caller,
            @PathVariable String storeId,
            @RequestBody StoreWriteService.UpdateProfileCommand request) {
        return OwnerStoreResponse.from(writer.updateProfile(storeId, caller.id(), request));
    }
}
