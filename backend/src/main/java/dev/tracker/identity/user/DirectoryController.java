package dev.tracker.identity.user;

import dev.tracker.identity.GroupRef;
import dev.tracker.identity.UserDirectory;
import dev.tracker.identity.UserRef;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lookups for pickers ("add person to role", later assignee). Any signed-in user may search — the
 * equivalent of Jira's default "Browse users" — and results carry no email address.
 */
@RestController
@Tag(name = "Directory")
@Validated
class DirectoryController {

    private final UserDirectory directory;

    DirectoryController(UserDirectory directory) {
        this.directory = directory;
    }

    @GetMapping("/api/v1/users")
    @Operation(summary = "Search active users by username or display name")
    List<UserRef> users(
            @RequestParam(defaultValue = "") @Size(max = 100) String q,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit) {
        return directory.searchUsers(q, limit);
    }

    @GetMapping("/api/v1/groups")
    @Operation(summary = "Search groups known to the app")
    List<GroupRef> groups(
            @RequestParam(defaultValue = "") @Size(max = 100) String q,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit) {
        return directory.searchGroups(q, limit);
    }
}
