package dev.khmercraft.auth.api;

import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.service.UserDirectory;
import io.swagger.v3.oas.annotations.Hidden;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * User lookups for other services (§20.17): notification-service needs a recipient's address and name. The
 * platform admits only callers with a service token (ADR-0025). Not in the exported OpenAPI document, which
 * describes the public API; the contract is {@code contracts/fixtures/internal/user-response.json}.
 */
@Hidden
@RestController
public class InternalUserController {

    private final UserDirectory directory;

    public InternalUserController(UserDirectory directory) {
        this.directory = directory;
    }

    /** §20.17 {@code {id,name,email,phone,role,status}}; never the password hash or token version (A-16). */
    public record UserSummary(UUID id, String name, String email, String phone, String role, String status) {

        static UserSummary from(User user) {
            return new UserSummary(user.getId(), user.getName(), user.getEmail(), user.getPhone(), user.getRole().name(),
                    user.getStatus().name());
        }
    }

    @GetMapping("/internal/users/{id}")
    public UserSummary byId(@PathVariable UUID id) {
        return UserSummary.from(directory.find(id));
    }
}
