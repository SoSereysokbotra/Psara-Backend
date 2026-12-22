package dev.khmercraft.auth.api;

import dev.khmercraft.auth.domain.User;
import dev.khmercraft.auth.service.UserDirectory;
import dev.khmercraft.auth.service.UserDirectory.UserStats;
import io.swagger.v3.oas.annotations.Hidden;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * User lookups for other services (§20.17): notification-service needs a recipient's address and name, and
 * admin-service composes its overview and sellers list (P12-T12). The platform admits only callers with a service
 * token (ADR-0025). Not in the exported OpenAPI document, which describes the public API; the contract is
 * {@code contracts/fixtures/internal/user-response.json}.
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

    /** A batch entry: the summary plus when the account was created (the admin sellers list shows "joined"). */
    public record UserListing(UUID id, String name, String email, String phone, String role, String status,
            Instant createdAt) {

        static UserListing from(User user) {
            return new UserListing(user.getId(), user.getName(), user.getEmail(), user.getPhone(), user.getRole().name(),
                    user.getStatus().name(), user.getCreatedAt());
        }
    }

    public record UserIds(List<UUID> ids) {
    }

    public record UserListings(List<UserListing> users) {
    }

    @GetMapping("/internal/users/{id}")
    public UserSummary byId(@PathVariable UUID id) {
        return UserSummary.from(directory.find(id));
    }

    /** §20.17 {@code POST /internal/users/batch}: at most 100 ids; unknown ids are left out. */
    @PostMapping("/internal/users/batch")
    public UserListings batch(@RequestBody UserIds request) {
        return new UserListings(directory.findAll(request.ids()).stream().map(UserListing::from).toList());
    }

    /** Ids of at most 200 accounts whose name or email contains {@code q}, newest first. */
    @GetMapping("/internal/users/ids")
    public UserIds matching(@RequestParam(defaultValue = "") String q) {
        return new UserIds(directory.matching(q));
    }

    /** Account counts for the admin overview (P12-T12); {@code since} is the start of the current month. */
    @GetMapping("/internal/admin/user-stats")
    public UserStats stats(@RequestParam Instant since) {
        return directory.stats(since);
    }
}
