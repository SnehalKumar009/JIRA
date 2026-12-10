package dev.tracker.project.internal;

import dev.tracker.access.ProjectMembers;
import dev.tracker.identity.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Who fills each project role. Anyone who can see the project can see its people; Administrators change them. */
@RestController
@RequestMapping("/api/v1/projects/{key}")
@Tag(name = "Projects")
class ProjectPeopleController {

    private final ProjectService projects;
    private final ProjectMembers members;

    ProjectPeopleController(ProjectService projects, ProjectMembers members) {
        this.projects = projects;
        this.members = members;
    }

    /** Exactly one of userId and groupName. A group is granted by its IdP name, even before any member has signed in. */
    record AddActorRequest(@Nullable UUID userId, @Nullable @Size(max = 200) String groupName) {}

    @GetMapping("/roles")
    @Operation(summary = "Roles and the users and groups in each")
    List<ProjectMembers.RoleMembers> roles(CurrentUser user, @PathVariable String key) {
        return members.members(projects.visible(user, key).project().getId());
    }

    @PostMapping("/roles/{roleId}/actors")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add a user or a group to a role (project Administrators)")
    ProjectMembers.Actor add(CurrentUser user, @PathVariable String key, @PathVariable UUID roleId,
            @RequestBody AddActorRequest request) {
        UUID projectId = editableProject(user, key);
        boolean byUser = request.userId() != null;
        boolean byGroup = request.groupName() != null && !request.groupName().isBlank();
        if (byUser == byGroup) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Give exactly one of userId and groupName");
        }
        return byUser
                ? members.addUser(user, projectId, roleId, request.userId())
                : members.addGroup(user, projectId, roleId, request.groupName());
    }

    @DeleteMapping("/actors/{actorId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove a user or group from a role (project Administrators); the last Administrator stays")
    void remove(CurrentUser user, @PathVariable String key, @PathVariable UUID actorId) {
        members.removeActor(user, editableProject(user, key), actorId);
    }

    private UUID editableProject(CurrentUser user, String key) {
        ProjectService.Visible project = projects.administrable(user, key);
        ProjectService.requireActive(project.project());
        return project.project().getId();
    }
}
