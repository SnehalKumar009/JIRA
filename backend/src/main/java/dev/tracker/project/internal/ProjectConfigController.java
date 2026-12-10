package dev.tracker.project.internal;

import dev.tracker.config.ProjectConfiguration;
import dev.tracker.identity.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Which issue types and workflows apply to a project. Anyone who can see the project can read it. */
@RestController
@RequestMapping("/api/v1/projects/{key}/configuration")
@Tag(name = "Projects")
class ProjectConfigController {

    private final ProjectService projects;
    private final ProjectConfiguration configuration;

    ProjectConfigController(ProjectService projects, ProjectConfiguration configuration) {
        this.projects = projects;
        this.configuration = configuration;
    }

    record AssignRequest(@NotNull UUID issueTypeSchemeId, @NotNull UUID workflowSchemeId) {}

    @GetMapping
    @Operation(summary = "The project's issue types and, per type, the live workflow")
    ProjectConfiguration.View get(CurrentUser user, @PathVariable String key) {
        return configuration.of(projects.visible(user, key).project().getId());
    }

    @PutMapping
    @Operation(summary = "Switch the project's issue type and workflow schemes (tracker administrators)")
    ProjectConfiguration.View assign(CurrentUser user, @PathVariable String key, @Valid @RequestBody AssignRequest r) {
        ProjectService.Visible project = projects.administrable(user, key);
        ProjectService.requireActive(project.project());
        return configuration.assign(user, project.project().getId(), r.issueTypeSchemeId(), r.workflowSchemeId());
    }
}
