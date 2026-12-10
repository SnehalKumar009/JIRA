package dev.tracker.project.internal;

import dev.tracker.identity.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Projects. Paths take the project key; a former key works too, and responses always carry the
 * current one. A project you can't see is reported as not found.
 */
@RestController
@RequestMapping("/api/v1/projects")
@Tag(name = "Projects")
class ProjectController {

    private final ProjectService projects;

    ProjectController(ProjectService projects) {
        this.projects = projects;
    }

    record CreateRequest(
            @NotBlank @Size(max = 10) String key,
            @NotBlank @Size(max = 80) String name,
            @Nullable @Size(max = 2000) String description,
            @NotBlank String type,
            @Nullable UUID leadUserId) {}

    /** Full replacement of the editable fields, guarded by the version the client last read. */
    record UpdateRequest(
            @NotBlank @Size(max = 10) String key,
            @NotBlank @Size(max = 80) String name,
            @Nullable @Size(max = 2000) String description,
            @NotNull UUID leadUserId,
            @NotNull Integer version) {}

    @GetMapping
    @Operation(summary = "Projects you can see or administer")
    List<ProjectService.ProjectView> list(CurrentUser user, @RequestParam(defaultValue = "false") boolean includeArchived) {
        return projects.list(user, includeArchived);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a project (tracker administrators); you become its Administrator")
    ProjectService.ProjectView create(CurrentUser user, @Valid @RequestBody CreateRequest request) {
        return projects.create(user, request.key(), request.name(), request.description(), request.type(),
                request.leadUserId());
    }

    @GetMapping("/{key}")
    @Operation(summary = "A project, by current or former key")
    ProjectService.ProjectView get(CurrentUser user, @PathVariable String key) {
        return projects.get(user, key);
    }

    @PutMapping("/{key}")
    @Operation(summary = "Update details; changing the key keeps the old key working")
    ProjectService.ProjectView update(CurrentUser user, @PathVariable String key, @Valid @RequestBody UpdateRequest request) {
        return projects.update(user, key, request.version(), request.name(), request.description(),
                request.leadUserId(), request.key());
    }

    @PostMapping("/{key}/archive")
    @Operation(summary = "Archive: hidden from lists and read-only until unarchived")
    ProjectService.ProjectView archive(CurrentUser user, @PathVariable String key) {
        return projects.setArchived(user, key, true);
    }

    @PostMapping("/{key}/unarchive")
    @Operation(summary = "Unarchive")
    ProjectService.ProjectView unarchive(CurrentUser user, @PathVariable String key) {
        return projects.setArchived(user, key, false);
    }
}
