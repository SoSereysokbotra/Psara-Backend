package dev.khmercraft.auth.api;

import dev.khmercraft.auth.domain.UserAddress;
import dev.khmercraft.auth.service.AddressService;
import dev.khmercraft.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Address book (spec §20.16): {@code /api/addresses} and the {@code /api/v1} alias. Defaults sort
 * first; a foreign or missing address is {@code 404} (A-7).
 */
@RestController
@Tag(name = "Address book", description = "The caller's own addresses (spec §20.16). Every lookup "
        + "is scoped to the caller, so a foreign address is 404 (A-7).")
@SecurityRequirement(name = "bearerAuth")
@RequestMapping({"/api/addresses", "/api/v1/addresses"})
public class AddressController {

    private final AddressService addressService;

    public AddressController(AddressService addressService) {
        this.addressService = addressService;
    }

    @Operation(
            summary = "List the caller's addresses",
            description = "200 {addresses:[...]}, default first then oldest.")
    @GetMapping
    public ResponseEntity<AddressesResponse> list(CurrentUser caller) {
        List<AddressResponse> addresses = addressService.list(caller).stream()
                .map(AddressResponse::of)
                .toList();
        return ResponseEntity.ok(new AddressesResponse(addresses));
    }

    @Operation(
            summary = "Create an address",
            description = "201 address. The first address becomes the default automatically; "
                    + "creating one clears the previous default. Errors: 409 ADDRESS_LIMIT (max 20 "
                    + "active), 422 VALIDATION_ERROR.")
    @ApiResponse(responseCode = "201", description = "Created", useReturnTypeSchema = true)
    @PostMapping
    public ResponseEntity<AddressResponse> create(
            CurrentUser caller, @Valid @RequestBody AddressRequest request) {
        UserAddress created = addressService.create(caller, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(AddressResponse.of(created));
    }

    @Operation(
            summary = "Update an address",
            description = "200 address. Errors: 404 ADDRESS_NOT_FOUND (missing or another user's), "
                    + "422 VALIDATION_ERROR.")
    @PatchMapping("/{id}")
    public ResponseEntity<AddressResponse> update(
            CurrentUser caller,
            @PathVariable UUID id,
            @Valid @RequestBody AddressUpdateRequest request) {
        return ResponseEntity.ok(AddressResponse.of(addressService.update(caller, id, request)));
    }

    @Operation(
            summary = "Delete an address",
            description = "204 with no body (soft delete). Deleting the default promotes the "
                    + "oldest remaining address. Errors: 404 ADDRESS_NOT_FOUND.")
    @ApiResponse(responseCode = "204", description = "No content")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(CurrentUser caller, @PathVariable UUID id) {
        addressService.delete(caller, id);
        return ResponseEntity.noContent().build();
    }

    @Operation(
            summary = "Make an address the default",
            description = "200 address, exactly one default at a time. Errors: 404 "
                    + "ADDRESS_NOT_FOUND.")
    @PostMapping("/{id}/default")
    public ResponseEntity<AddressResponse> setDefault(CurrentUser caller, @PathVariable UUID id) {
        return ResponseEntity.ok(AddressResponse.of(addressService.setDefault(caller, id)));
    }

    /** {@code 200 {addresses:[...]}} (spec §20.16), default first. */
    public record AddressesResponse(List<AddressResponse> addresses) {
    }
}
